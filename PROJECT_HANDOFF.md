# Quiet Panel & Polaris Wall/Desk Ecosystem — Technical Handoff

## 1. Project Overview & Design Philosophy

**Quiet Panel** is a 24/7 always-on wall/desk display system engineered for retired or dedicated Android devices, bridging a self-hosted **Polaris** backend (over **Tailscale HTTPS MagicDNS**) with an intentionally calm, anti-clutter user experience.

- **Target Hardware:**
  - **Primary test device:** OnePlus 6T (AMOLED, `19.5:9` aspect ratio, `755×384` CSS px / `2340×1080` physical px, teardrop notch).
  - **Legacy tablet target:** Samsung Galaxy Tab S2 (`4:3` aspect ratio, `2048×1536`, Super AMOLED, Android 7.0 Nougat / API 24 max stock OS, no Google Play Services dependency assumed).
  - **Compatibility target:** Android 5.0 Lollipop (`minSdk 21`) through Android 14 (`targetSdk 34`).
- **Core UX Principles:**
  - **Zero third-party branding** on the clock/weather display (no "Polaris" logo or internal week/day codes).
  - **Quiet alternating two-screen flow:** Defaults to a monumental, distraction-free full-screen **Clock** (`30s` hold) alternating smoothly into a clean **Weather Glance** (`10s` hold), rather than a crowded multi-widget dashboard.
  - **True 24/7 AMOLED protection:** Pure `#000000` background with warm lume typography (`#DCD0AE`) at night, hardware ambient-light dimming, imperceptible `±3dp` pixel drift every 15 minutes, and Night Clock-Lock.
  - **Privacy & Thermal Discipline:** Explicitly **no camera usage** for presence detection.

---

## 2. Repository Layout & Active Deliverables

### A. Native Android Application (`/android-app/`) — Primary Active Track

#### Build & Toolchain Configuration
- **Namespace / Package:** `com.quietpanel.app` (`app_name`: `Quiet Panel`)
- **SDK Targets:** `minSdk = 21`, `compileSdk = 34`, `targetSdk = 34`
- **Build Stack:** Gradle `8.7`, Android Gradle Plugin `8.5.2`, Kotlin `1.9.24`, Java `17`, `viewBinding = true`, `nonTransitiveRClass = true`
- **Dependencies (`app/build.gradle.kts`):**
  - `androidx.core:core-ktx:1.13.1`
  - `androidx.appcompat:appcompat:1.7.0`
  - `androidx.constraintlayout:constraintlayout:2.1.4`
  - `com.squareup.okhttp3:okhttp:4.12.0`
- **CI / Automated APK Compilation:**
  - `/.github/workflows/build-apk.yml` (repo root, targeting `working-directory: android-app`) and `/android-app/.github/workflows/build-apk.yml` (for standalone `android-app` repo pushes).
  - Uses `actions/checkout@v4`, `actions/setup-java@v4` (Temurin JDK 17), `gradle/actions/setup-gradle@v4` (Gradle 8.7), runs `gradle assembleDebug`, and uploads `app/build/outputs/apk/debug/app-debug.apk` as artifact `QuietPanel-debug-apk`.

#### Tailscale HTTPS MagicDNS & Legacy Android TLS (`PolarisTls.kt`)
- **Problem Solved:** Tailscale MagicDNS HTTPS endpoints (`https://<host>.<tailnet>.ts.net`) use Let's Encrypt certificates chained to **ISRG Root X1 / X2**, which Android ≤7.0 (including Galaxy Tab S2) does not trust in its system store.
- **Implementation:**
  - Verified PEM certificates are bundled at `/android-app/app/src/main/res/raw/isrg_root_x1.pem` and `isrg_root_x2.pem`.
  - `/android-app/app/src/main/res/xml/network_security_config.xml` configures Android 7.0+ (`API 24+`) to trust system CAs plus both bundled ISRG roots (and permits cleartext HTTP as a local LAN fallback).
  - `PolarisTls.kt` reads all system trust anchors and merges them with `isrg_root_x1` and `isrg_root_x2` into a unified `KeyStore` / `X509TrustManager` (preserving native `Conscrypt` compatibility without insecure trust-all bypasses), plus wraps `SSLSocketFactory` in `Tls12SocketFactory` on `API < 26` to enforce TLS 1.2/1.3.

#### Data Layer, API Contract & Caching (`PanelModels.kt`, `PanelPrefs.kt`, `PanelRepository.kt`)
- **Primary Polaris Endpoint:** `GET {serverUrl}/api/panel/summary` (`Cache-Control: no-store`).
  - Expected JSON fields: `city`, `idle_seconds`, `frame_url`, `frame_album.count`, `down` (array of offline service names), `sensor.lux`, `sensor.ts`, `weather` (Open-Meteo schema), and optional `home_devices` / `devices` array (`id`, `name`, `subtitle`, `on`, `interactive`).
- **Telemetry Reporting:** `POST {serverUrl}/api/panel/telemetry` every ~60 seconds when enabled (`lux`, `battery_pct`, `battery_temp_c`, `charging`, `ts`). Fails silently if backend route is absent.
- **Smart Home Control Hook:** `POST {serverUrl}/api/panel/home/toggle` with `{ id, on }`.
- **Fallback & Offline Resilience:**
  - Every successful Polaris response is cached in `SharedPreferences` (`cached_polaris_json`, `cached_polaris_ts`).
  - If Polaris is unconfigured or unreachable over Tailscale and fallback is enabled, `PanelRepository` fetches Open-Meteo directly using configured standalone coordinates (defaulting to **Erlangen: `49.5897, 11.0078`**); if offline completely, it restores the cached Polaris payload.
- **Connection Tester:** Settings dialog includes an inline asynchronous `Test` action verifying TLS handshake, HTTP status, JSON parsing, round-trip latency (ms), and synced city.
- **Persisted Preferences (`quiet_panel_prefs`):**
  - `server_url` (default `""`)
  - `clock_dur_sec` (`5..300`, default `30`)
  - `wx_dur_sec` (`5..180`, default `10`)
  - `auto_cycle` (default `true`)
  - `show_seconds` (default `true`)
  - `night_lock_clock` (default `true`)
  - `sensor_dim` (default `true`)
  - `orientation_mode` (`0=Auto, 1=Landscape, 2=Portrait, 3=Reverse Landscape`, default `0`)
  - `fallback_open_meteo` (default `true`)
  - `standalone_city` (default `"Erlangen"`), `standalone_lat` (`"49.5897"`), `standalone_lon` (`"11.0078"`)
  - `telemetry_enabled` (default `true`)
  - `overheat_temp_c` (`32..50`, default `39`)
  - `auto_start_boot` (default `false`)

#### Hardware Sensors & Safety Monitors (`sensor/`)
- **`AmbientBrightnessController.kt`:**
  - Listens to `SensorManager.TYPE_LIGHT` (`SENSOR_DELAY_NORMAL`). Falls back to Polaris `sensor.lux` (if `<120s` old), or time-of-day schedule (`23:00–07:00`) if no sensor exists.
  - Applies exponential moving average (`0.65 * prev + 0.35 * new`) and night hysteresis (`<7.5 lux` enters Night Mode; `>11.0 lux` exits Night Mode) to prevent flickering from passing shadows.
  - Smoothly animates (`950ms` `DecelerateInterpolator`) hardware `window.attributes.screenBrightness` (`0.01f` at `0 lux` up to `1.0f` at `>=220 lux`) and visual container alpha (`0.55f..1.0f`).
- **`BatterySafetyMonitor.kt`:**
  - Tracks `ACTION_BATTERY_CHANGED` (`levelPct`, `tempC`, `voltageMv`, `isPlugged`).
  - When `tempC >= overheatTempC` (default `39°C`), forces panel dimming (`0.08f` hardware brightness) and surfaces a non-intrusive `"Warm XX°C · Dimmed"` top-left badge.

#### UI, Layouts, Gestures & System Integration (`ui/`, `MainActivity.kt`, `BootReceiver.kt`)
- **Proportional Multi-Aspect Layouts (`ClockWeatherController.kt`):**
  - Dynamically computes font sizes, icon sizes, padding, and hourly grid arrangement from viewport `wDp × hDp` and `showSeconds`:
    - **Landscape (Wide `19.5:9` & Tablet `4:3`):** Full-screen `HH:MM` + `ss` (`sans-serif-light` / `monospace` tabular figures), 1–2 line subtitle, and a single `6×1` hourly forecast row (`Now, +2h … +10h`) with precipitation probability bars and `H/L · Feels · Wind` + rain/tomorrow callout + sunrise/sunset countdown.
    - **Portrait:** Two-line clock footer so city/weather never truncates; `3×2` hourly grid; stacked weather footer.
- **Animations & Anti-Burn-In:**
  - Scene transitions use `PathInterpolatorCompat(0.16, 1, 0.3, 1)` (`420ms` out / `550ms` in) backed temporarily by `LAYER_TYPE_HARDWARE` for 60fps smoothness on Tab S2.
  - `1.5–2dp` bottom cycle thread fills linearly and snaps cleanly to zero width on reset (no backward rewind).
  - `performOledNudge()` translates `driftContainer` randomly within `±3dp` X / `±2dp` Y over `40s` every `15 minutes`.
- **Vector Weather Icons (`WeatherIconView.kt`):** Custom `Canvas` renderer for all WMO weather codes (day/night clear, partly cloudy, overcast, fog, rain/showers, snow, thunder), scaling cleanly at any DPI.
- **Night Clock-Lock:** When `isNight` and `nightLockClock` are active, auto-cycling rests on the dim warm-lume Clock (hiding the cycle thread and dimming the top handle); manual tap still switches to Weather for `wxDurSec` before returning to Clock.
- **Gestures (`SceneGestures.kt`):**
  - Tap anywhere or horizontal swipe: switches Clock ↔ Weather.
  - Long-press (`~450ms`) anywhere, swipe down from top `18%` edge, or tap top handle: opens **Controls** sheet (`ControlsDialog.kt`).
- **Modals & Kiosk Features:**
  - `ControlsDialog.kt`: Live readout (`lux · brightness % · battery %/°C · link source`), Slideshow / Smart Home / native Orientation tiles, `Show weather/clock`, `Auto-cycle`, adaptive hold-to-repeat steppers (`±5s / ±15s / ±30s`), and `Seconds` / `Night` / `Sensor` toggles. Auto-dismisses after `14s` of inactivity.
  - `SettingsDialog.kt`: Polaris Tailscale URL + test button, Open-Meteo fallback toggle, City/Lat/Lon, telemetry toggle, overheat limit, boot-launch toggle.
  - `SmartHomeDialog.kt`: Renders Polaris smart devices or standby Tapo L530 cards.
  - `MainActivity.kt`: `FLAG_KEEP_SCREEN_ON`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (`API 28+`), `WindowInsetsControllerCompat` immersive sticky fullscreen, `WebView` Immich slideshow overlay triggered after `idle_seconds`, and `BootReceiver.kt` optional launch on boot.

---

### B. Web Panel (`panel.html`) & Preview Studio (`/src/App.tsx`)

- **`/public/editions/quiet-alternating.html`:** Self-contained single-file HTML/CSS/JS panel matching the Android UX for browser/WebView deployment via Polaris `/panel`:
  - Uses browser `AmbientLightSensor` (if available) + `s.sensor.lux` + time-of-day fallback to drive CSS `--lux-bright` filter + Night Mode.
  - Persists settings in `localStorage` (`panel_clock_dur`, `panel_wx_dur`, `panel_cycle_on`, `panel_show_sec`, `panel_night_lock`, `panel_sensor_dim`, `rot`).
  - Supports USB orientation commands via `POST /api/panel/rotate?to=0|1|2|3` and auto-reload via `/panel` signature polling.
- **`/src/App.tsx`:** Vite/React preview viewer rendering `quiet-alternating.html` inside a toggleable `755×384` / `384×755` OnePlus 6T frame with live Erlangen Open-Meteo data, room-light `lux` simulator presets (`Auto`, `350 lx`, `18 lx`, `2 lx`, `0 lx`), HTML source inspector, clipboard copy, and `panel.html` download.
- *Note:* Six earlier unused prototype editions remain on disk under `/public/editions/` (`horizon-ephemeris.html`, `matte-broadsheet.html`, `skeleton-tourbillon.html`, `solari-split-flap.html`, `swiss-instrument.html`, `terra-chronograph.html`).

---

## 3. Current Build & Verification Status

- Initial GitHub Actions build errors (`PolarisTls.kt` KDoc `/*` nested comment from wildcard URL and `PanelRepository.kt` non-local `return` inside `.use`) have been resolved.
- Default standalone fallback and web preview coordinates are set to **Erlangen (`49.5897, 11.0078`)**.
- **Active checkpoint:** User is testing the compiled v1 Android APK on the **OnePlus 6T** before starting v2 implementation.

---

## 4. Planned & Discussed Roadmap (Not Yet Implemented)

1. **v2 — Device Location → Dynamic City Weather (Confirmed Next):**
   - Add `ACCESS_COARSE_LOCATION` using native Android `LocationManager` (`NETWORK_PROVIDER`, zero Play Services dependency, Settings toggle).
   - Send `?lat=&lon=` on `GET /api/panel/summary` and inside `POST /api/panel/telemetry`.
   - Polaris backend fetches Open-Meteo and reverse-geocodes city (cached by ~2 km grid / 15–30 min), falling back to default city if coordinates are omitted.
2. **German Real-Time Public Transit Board (`VGN` Erlangen / `VVS` Stuttgart / `Transitous`):**
   - Polaris-side stop discovery given `(lat, lon)`: top 5 nearest bus/tram/S-Bahn stops + city `Hbf`, with user-selectable default stop and walking-time filter (`min` lead time to hide uncatchable departures).
   - Recommended data sources: **Transitous** (`api.transitous.org/api/v6/map/stops` & `stoptimes`, nationwide GTFS/GTFS-RT), **VAG/VGN PULS** (`start.vag.de/dm/api/...`, key-free for Erlangen/Nuremberg), and for Stuttgart **VVS/SSB** via **MobiData BW / VVS TRIAS & GTFS-RT** (`opendata@vvs.de`), `realtime.gtfs.de`, or VVS Mentz EFA (`www3.vvs.de/mngvvs/`).
   - Exposed in UI as a swipeable 3rd card or morning-commute cycle option, refreshing every `30–45s` only when active/commuting.
3. **Zero-Friction Light Controls & Non-Camera Presence:**
   - Swipe-up or 2-finger tap for direct Room Lights & one-tap **Bedtime** scene (turns off Tapo bulbs + locks panel to night clock).
   - `Sensor.TYPE_PROXIMITY` hand-wave to wake screen or toggle a primary lamp (no camera usage).
   - Haptic switch feedback (`HapticFeedbackConstants`).
4. **24/7 Hardware & Multi-Device Reliability:**
   - `device_id` registration per room (`op6t`, `tabs2`) so Polaris routes room-specific lights and policies.
   - Smart-plug charge automation on Polaris using `telemetry` battery stats (`35%–75%` cycle + `>38°C` cutoff), paired physically with a certified 5V 1A–1.5A slow charger and air-gapped mounting.
   - Hub heartbeat / dead-man alert + remote reload/sleep/OTA version checks.
5. **Local / Homelab Voice Assistant (Privacy-First):**
   - **Capture:** Android tap-to-talk, proximity wake, or optional on-device `openWakeWord` with VAD sends WAV audio over Tailscale to Polaris (no continuous audio streaming).
   - **STT:** `faster-whisper` (`small` `int8`) on homelab with `initial_prompt` seeded with local German stop/street/device names.
   - **Intent & Tools:** Fast deterministic router + small local LLM via `Ollama` (`qwen2.5:3b` / `llama3.2:3b`) calling Polaris tools (weather, transit departures, shared household `.ics` / CalDAV calendars for user & girlfriend, Tapo lights).
   - **TTS & UI:** `piper-tts` on homelab streams natural speech back while temporarily flashing the relevant response card on screen.

## 4.5.0 (code 21)
- Voice figure: small, lives in the lower right corner (`CornerWalk.kt`, `AvatarView.kt`), 4 sizes (pref `avatar_size`), peeks now and then (`avatar_visits`).
- Recording ends with `EndOfSpeech.kt` (speaker level and noise, pause from pref `listen_pause_ms`). Do not go back to a fixed threshold.
- Settings in groups: `SettingsPages.kt` (frame) and `SettingsDialog.kt` (rows). Changes are saved when the page closes. System needs the PIN in everyday mode.
- Tablet first: `QuickEar.kt` (sherpa-onnx, speech model on the device) and `QuickRules.kt` (the whole sentence must fit a rule, everything else goes to Polaris). `OutBox.kt` reports to `POST /api/panel/sync`.
- Models are no longer in the app: `PackageStore.kt` loads them from `/api/panel/packages`. CI downloads only the speech engine into `app/libs` (not in git).

## 4.6.0 (code 22)
- Lamps directly over Wi-Fi: `TapoLamp.kt` (encrypted talk with one Tapo L530, KLAP version 2, plain socket) and `LampWifi.kt` (state, orders, sleep timer, login).
- Every request to summary, voice, routines and home carries `X-Lamps` (state of the lamps, or "?" when they are not in this Wi-Fi). Polaris answers with orders in `X-Lamp-Do`, the panel carries them out. Do not remove the interceptor in `PanelRepository.kt`.
- The Tapo login is typed on the panel. Only a derived key is kept, encrypted with the Android Keystore. It must never go into the profile backup, a log or a request.
- Settings: new group "Lamps".

## 4.7.0 (code 23)
- Shopping list with shops: buttons All / every shop with at least one item / Any shop (`ShoppingDialog.kt`). Long press on an item puts it on the list of another shop.
- Shop names are not in the app any more. They come from Polaris (`known` and `shops` in `/api/panel/shop`).
- A shop that Polaris does not know: `/api/panel/shop/add` with `can_ask` answers with a question (`ask`), the answer goes to `/api/panel/shop/answer`.
- `QuickRules.kt`: sentences with "from/at/for ..." go to Polaris while it is there, because it knows the shops.
