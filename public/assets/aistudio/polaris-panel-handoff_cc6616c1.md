# Polaris Panel: handoff for another AI / Claude Code session

A proof-of-concept wall/desk panel running on an **old OnePlus 6T**. It shows a clock, weather, a photo slideshow from Immich, a drop-down menu, 4-way rotation, and a placeholder for Tapo smart-home controls. Everything is open source; there are no paid apps.

> **Rules for whoever works on this (the owner is remote for weeks):**
> 1. Ask the owner before changing anything outside the panel files listed below.
> 2. **Back up every file before editing** (`cp -p file file.bak-$(date +%Y%m%d-%H%M%S)`).
> 3. **Never touch** tailscaled, DuckDNS, Nginx Proxy Manager, sshd, Cockpit or firewall rules. These are the owner's only remote access.
> 4. Never type passwords, API keys, tokens or one-time codes. The owner enters those himself.
> 5. After editing `app_new.py`, syntax-check it, restart, verify health, and roll back if it's unhealthy (commands below).

---

## 1. Machines

| What | Details |
|---|---|
| Server | Fedora 44, Dell Precision 3620, user `sutej`. LAN `100.64.90.163` (enp4s0), Tailscale `100.116.47.43`, MagicDNS `ip-100-64-90-163.taild87668.ts.net` |
| Phone (panel) | OnePlus 6T, Android 11 / OxygenOS 11.1.2.2. Tailscale `100.91.39.36` (`oneplus-6t`). **Not wiped**: it's the owner's old personal phone, so don't factory reset it or remove apps. |
| Phone apps | WebView Kiosk (F-Droid `uk.nktnet.webviewkiosk`), Termux, Termux:API, Termux:Boot, Tailscale |

A Claude Code session on the same LAN can use the server paths directly; no Tailscale needed for file work. The **phone is reached over Tailscale** (adb), because it may live in another home.

---

## 2. Which file does what

### Panel UI (the page on the phone): **edit this for look and feel**

`/home/sutej/polaris-hub/master/html/panel.html`

A single self-contained file (HTML, CSS and JS, no build step). It's read on each request; **no server restart needed**. The phone reloads it **within about 5 minutes** (it compares a page signature) and also every 6 h.

| Section in panel.html | Controls |
|---|---|
| `<style>`: `#clock`, `#sec`, `#date`, `#sub`, `#greet`, `#note` | Clock area (left side in landscape) |
| `<style>`: `#card`, `#now`, `#temp`, `#cond`, `#hours`, `.h`, `#sun` | Weather card, 10 h forecast, sunrise/sunset arc |
| `@media (orientation: portrait){…}` | Portrait layout (stacked). Units are vw; landscape uses vh. |
| `body.night …` | Night dimming (23:00–07:00, or by light sensor later) |
| `.sheet`, `.tile`, `.rot`, `.rb`, `#home`, `#handle`, `#scrim`, `#toast` | Drop-down menu, Smart home sheet, USB-side rotate picker |
| JS `icon()`, `condText()`, `glowFor()` | Hand-drawn SVG weather icons, condition text, background glow colour |
| JS `tick()` | Clock, greeting, week number, night mode, idle → slideshow |
| JS `renderWx()`, `drawSun()` | Weather card, forecast and sun arc rendering |
| JS `showSaver()`, `frameSrc()` | Slideshow iframe; adds `&layout=landscape/portrait` |
| JS "drop-down menu" block | Menu open/close, rotate buttons (`POST /api/panel/rotate?to=0..3`) |
| JS `checkUpdate()` | Auto-reload when the file changes |

Backups: `html/panel.html.bak-*`

### Panel backend (inside the Polaris FastAPI app)

`/home/sutej/polaris-hub/master/app_new.py`. Search for `PANEL_` / `_panel_`.

| Function / route | Purpose |
|---|---|
| `_panel_cfg()` | Reads the config file below |
| `_panel_who(request)` | Access control: a Polaris session, or the requester IP is in `devices` |
| `_panel_weather(lat, lon)` | Open-Meteo forecast (no key), cached 10 min |
| `_panel_frame_album()` / `_panel_frame_url()` | Finds the Immich album named **Frame** (read-only key), cached 5 min. Empty album → no slideshow. |
| `_panel_running_ids()` | Health fallback: a container that's running counts as "up" |
| `GET /panel` | Serves panel.html (401 for devices not on the list) |
| `GET /api/panel/summary` | Weather, list of down services, frame_url, frame_album, sensor data |
| `POST /api/panel/rotate?to=0\|1\|2\|3` | Calls `~/tools/rotate-6t.sh` (adb). 0 = USB bottom, 1 = USB right, 2 = USB top, 3 = USB left |
| `POST /api/panel/sensor` | Accepts lux, proximity and battery from the phone (future) |

Service: `systemctl --user restart polaris` (uvicorn, 0.0.0.0:3030).

**Safe edit procedure:**
```bash
cd ~/polaris-hub/master
cp -p app_new.py app_new.py.bak-$(date +%Y%m%d-%H%M%S)
# edit ...
.venv-staging/bin/python -c "import ast;ast.parse(open('app_new.py').read())" && systemctl --user restart polaris
sleep 30; curl -s http://127.0.0.1:3030/api/health    # must contain "ok":true, else restore the .bak and restart
```

### Panel config

`/home/sutej/polaris-hub/master/.panel_config.json`

| Key | Meaning |
|---|---|
| `city`, `lat`, `lon` | Weather location (currently Munich) |
| `devices` | `{"oneplus-6t": "100.91.39.36"}`: device IPs allowed to open the panel |
| `frame_base` | Immich Kiosk URL plus options (`image_fit=contain&image_effect=none&optimize_images=false&background_blur=true`) |
| `frame_album` | Immich album name used for the slideshow (`Frame`) |
| `idle_seconds` | Idle time before the slideshow starts (120) |

### Slideshow engine (Immich Kiosk)

`/home/sutej/server-setup/immich-kiosk/`:
- `docker-compose.yml`
- `config.yaml`: global defaults; the panel overrides them per device through URL parameters
- `secrets/immich_api_key`: read-only key; never print it

The container listens on 127.0.0.1:3006; Tailscale Serve exposes `:3006`. Immich is at `~/server-setup/immich/`.

### Phone control tools (server)

| Path | Purpose |
|---|---|
| `~/tools/platform-tools/adb` | adb (no sudo install) |
| `~/tools/rotate-6t.sh <ip> <0-3>` | Sets rotation, reconnecting if needed |
| `~/tools/pair-6t.sh <port>` | Pairs adb; the **owner types the code** |
| `~/tools/apks/` | F-Droid APKs that were installed |
| `~/Ops/2026-12-claude-changes/portscan.py` | Finds the phone's adb port (it changes whenever Wireless debugging restarts) |
| `~/Ops/2026-12-claude-changes/ui-step.sh` | Runs the adb lines in `ui-actions.txt` (`PUSH src dst` supported), dumps the UI to `ui-out.txt`, takes a screencap to `sc.png` |

### Phone side (inside Termux on the 6T)

| Path | Purpose |
|---|---|
| `~/panel-helper/helper.py` | Local helper on 127.0.0.1:8765 (`/ping`). Tapo and sensors are to be added here. |
| `~/.termux/boot/start-panel-helper.sh` | Starts the helper on boot (the Termux:Boot app must be opened once) |
| Source copies on the server | `~/Ops/2026-12-claude-changes/ph-helper.py`, `ph-setup.sh` |

---

## 3. Phone gotchas

- **Don't force-stop the kiosk while it's pinned.** Unpinning locks the phone, and only the owner can unlock it. To reload the page: `adb -s 100.91.39.36:<port> shell input keyevent KEYCODE_REFRESH`.
- Kiosk settings need the owner's fingerprint:
  - Keep Screen On = on
  - Lock on Launch = on
  - Refresh on error = 60 s
  - Rotation = Auto (the system lock decides)
- To unpin by hand: hold Back + Recents.
- Rotation is locked system-wide (`accelerometer_rotation 0`, `user_rotation 0-3`). An app can't change it (`settings` fails from the Termux uid), which is why it goes through server adb.
- Android turns Wireless debugging off when Wi-Fi changes. The owner re-enables it; then `portscan.py` finds the new port.
- Play Protect blocks F-Droid installs; the owner taps "Install anyway".
- To check the layout, use a screencap (`adb shell screencap -p`). uiautomator bounds for WebView content are wrong.
- Phone screen: 2340×1080, about 755×384 CSS px in landscape (dpr 2.81). Keep fonts in vh/vw/vmin.

---

## 4. Open items / ideas

1. **Owner:** create and fill the Immich album **Frame**. Landscape photos show in landscape, portrait photos in portrait.
2. **Tapo (2× L530, third-party compatibility on):**
   - local control from the phone's Termux helper with python-kasa, once the phone is on the same Wi-Fi as the bulbs (girlfriend's home);
   - the owner writes the credentials file himself;
   - wire it into the `#home` sheet in panel.html (UI placeholder exists).
3. **Sensors (Termux:API):** light-based dimming, proximity, battery 40–80% → `POST /api/panel/sensor` (the backend already stores it and the page already reads `sensor.lux`).
4. Open the **Termux:Boot** app once (while the kiosk is unpinned).
5. Known issue (not fixed): the main Polaris dashboard tiles for n8n, Qdrant, SearxNG and ntfy show as offline. Their URLs use https on ports that Tailscale Serve doesn't serve over HTTPS.

---

## 5. Rollback cheat-sheet

```bash
cd ~/polaris-hub/master
ls -t app_new.py.bak-* html/panel.html.bak-* .panel_config.json.bak-* | head     # newest backups first
cp -p <backup> <original>; systemctl --user restart polaris
# phone rotation back to normal auto-rotate:
~/tools/platform-tools/adb -s 100.91.39.36:<port> shell settings put system accelerometer_rotation 1
```
