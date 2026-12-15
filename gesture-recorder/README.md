# Gesture Lab · recorder (v0.1.0)

Separate test app (package `com.quietpanel.gesturelab`) for the touch-free swipe experiment. Quiet Panel is not touched.

- **1 · Probe:** sensor list, hover test, 16–21 kHz sweep per audio source, two-mic check; picks the audio source, 5 tones and the chirp band.
- **2 · Session:** 2 baselines (silence, tone without hand), then 4 classes × N repeats (default 20) in shuffled order, 8 s per run, gesture when the cue says NOW (3.5–5.0 s). Break every 40 runs.
- Every run (stereo 48 kHz WAV + all sensors on one clock + meta) is zipped and uploaded to Polaris `/api/gesturelab/upload`; failed uploads are kept and can be retried.
- The server (`~/gesture-lab`) analyses each session and serves the report at `/api/gesturelab/report/<session>`; app logs go to `/api/gesturelab/log`.

Built by `.github/workflows/build-gesture-recorder.yml`, deployed by `gl-deploy.sh` from the server.
