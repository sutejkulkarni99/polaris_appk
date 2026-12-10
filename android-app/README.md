# Quiet Panel — Android App (`minSdk 21` / Android 5.0+ to Android 14+)

A clean, modular native Android panel designed for always-on phones and older tablets (including **Samsung Galaxy Tab S2 on Android 7.0** and **OnePlus 6T**). Connects to your **Polaris Hub over Tailscale HTTPS MagicDNS** (with bundled Let's Encrypt ISRG Root X1/X2 certificates for older Android devices) and falls back cleanly to standalone Open-Meteo weather.

## Build the APK via GitHub Actions (No Android Studio Needed)

1. Push the contents of this `android-app/` folder to a new GitHub repository (`main` or `master` branch).
2. Open the **Actions** tab in GitHub → **Build Android APK**.
3. Download **`QuietPanel-debug-apk`** from the workflow run artifacts and sideload `app-debug.apk` on your phone/tablet.

*(You can also open this folder directly in Android Studio and click **Build → Build APK(s)**.)*

## Key Features

- **Alternating Quiet Scenes**: Smooth hardware-accelerated transitions between a clean full-screen Clock and a proportional Weather Glance (`30s / 10s` default, customizable `5s–5m`).
- **Adaptive Layouts**: Scales cleanly across `19.5:9` phones (OnePlus 6T), `4:3` tablets (Galaxy Tab S2), landscape, and portrait.
- **Tailscale MagicDNS HTTPS (`minSdk 21` Safe)**: Bundles `ISRG Root X1` + `ISRG Root X2` alongside system CAs in `PolarisTls.kt` + `network_security_config.xml` so Android 7.0 and older trust `https://*.ts.net` without certificate errors.
- **Hardware Sensor Brightness**: Uses `SensorManager.TYPE_LIGHT` + EMA damping + night hysteresis to drive actual hardware `window.attributes.screenBrightness` (`100%` day → `1%` night) plus pure-black warm-lume Night Clock-Lock.
- **OLED Burn-In Protection**: Imperceptible `±3dp` drift every 15 minutes across the display container.
- **24/7 Battery Guard**: Monitors battery `%` and temperature via `BatteryManager`, can push telemetry (`POST /api/panel/telemetry`) to Polaris for smart-plug cycling, and dims + warns if overheating.
- **Native Orientation & Boot Launch**: Flip Landscape / Portrait / Auto without ADB, plus optional auto-start on boot.

## Modular Structure (Easy to Modify & Extend)

- `app/src/main/java/com/quietpanel/app/data/`
  - `PanelModels.kt` — Summary, Weather, Hourly, SmartDevice models + JSON parsers
  - `PanelPrefs.kt` — `SharedPreferences` config & offline response cache
  - `PolarisTls.kt` — Composite TrustManager (System + ISRG Root X1/X2) + TLS 1.2 helper
  - `PanelRepository.kt` — Polaris MagicDNS fetch, Open-Meteo fallback, telemetry push, smart-home toggles
- `app/src/main/java/com/quietpanel/app/sensor/`
  - `AmbientBrightnessController.kt` — `TYPE_LIGHT` sensor listener, EMA smoothing, night hysteresis, screen brightness
  - `BatterySafetyMonitor.kt` — Battery level, temperature, plug state, and overheat threshold monitor
- `app/src/main/java/com/quietpanel/app/ui/`
  - `WeatherIconView.kt` — Vector Canvas weather icons (auto-scaled, crisp at any DPI)
  - `SceneGestures.kt` — Tap to switch, horizontal swipe, `450ms` long-press & top-pull for Controls
  - `ClockWeatherController.kt` — Proportional layouts, `550ms` cross-slide animations, OLED drift
  - `ControlsDialog.kt`, `SettingsDialog.kt`, `SmartHomeDialog.kt` — Pull-down Controls, Tailscale setup, Smart Home
- `app/src/main/java/com/quietpanel/app/MainActivity.kt` & `BootReceiver.kt`

## v2.0.0 (Dec 2026)
- Voice: mic button, hand wave over the proximity sensor, optional hands-free wake word ("Hey Jarvis", openWakeWord, on-device). Audio goes only to your Polaris (`POST /api/panel/voice`), which runs Whisper → Home Assistant/Ollama → Piper.
- Spoken announcements (`announce` in the summary), scene/action buttons in Smart home, device ID + coarse location (weather/city follow the panel), telemetry with device_id, remote reload (`reload_token`).
- Wake-word models live in `app/src/main/assets/oww/` (melspectrogram, embedding_model, wakeword). Model licence: openWakeWord pre-trained models are CC BY-NC-SA 4.0 (non-commercial use).

## v2.2.0 (Dec 2026)
- **Wake word "Polaris"** (also "hey / hello / ok / okay Polaris"), fully on the phone with Vosk (small English model, fetched by CI into `assets/vosk-model`, not committed). Openwakeword / "Hey Jarvis" removed.
- **Timers, alarms, reminders run on the panel** (`voice/TimeKeeper.kt`): labels, pause/resume, add time, "how long left", repeating alarms (daily / weekdays), saved across restarts, backed by the Android alarm clock. They ring until you **tap, wave or say "stop"** ("snooze" = 9 min). Polaris only parses the sentence (no LLM).
- **Barge-in:** say "Polaris" (or "stop") while a reply is playing.
- **Departures board** (`ui/TransitBoard.kt`): 3rd screen in the rotation during a time window (default 06–10, Settings), live departures for the 3 nearest stops of different kinds within 1.5 km + the main station, with walk time; unreachable ones greyed out. Long-press the mic to show it any time. Data: Transitous (transitous.org/sources).
- **Morning briefing** on the first hand wave after 06:00 (time, weather, next train, server issues).
- Fine location (rounded to ~10 m), sent only to Polaris.

## v2.3.0 (Dec 2026)
- **Setup page** on first start (and Settings → Run setup): Polaris URL + test, device ID, room, voice profile, panel position.
- **Voice profiles:** *Local voice* (speech recognition + spoken reply on the phone, Polaris only gets text → ~1 s for simple commands) or *Thin* (Polaris does speech, for weak devices). Suggested from RAM/CPU. Local falls back to Polaris automatically if the phone has no usable recognizer.
- **Panel position:** *Fixed* (best GPS fix or a typed address, saved once — wall panels) or *Follow device* (only fixes ≤ 60 m are accepted).
- **Departures board:** 🚆 button bottom left (any time), Departures ⇄ Arrivals, preferred stop (★), pins, all stops within 1.5 km in a strip with walk times; real street walking times + platform buffer + your pace; long-press a stop title to set your own walk time.
- **Offline fallback:** timers and the time still work by voice when Polaris is unreachable (Local voice profile).
- Server (Polaris): location-aware place names in speech (nearby stop names, abbreviations like "Techfak", German sound-alikes), shopping-list guard for the AI, voice log (`/api/panel/voice/log`), per-device preferences.
