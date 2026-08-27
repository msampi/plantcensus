# Sowmetry Android

Native Android MVP for field image capture. Current functionality:

- live rear-camera preview;
- camera and location permission handling;
- GPS status and map shortcut;
- capture and local evidence managed privately by Sowmetry;
- start/stop continuous live-frame analysis;
- gallery shortcut;
- pause/resume UI state;
- explicit `IA pendiente` status until a mobile model is validated.

The live analyzer runs a temporary ONNX LR-ASPP/MobileNetV3 model trained from
14 phone photos of one chard seedling tray. It draws a green pixel mask, estimates
vegetation coverage, and counts connected plant groups. This validates on-device
inference only: it detects similar green seedlings, not botanical identity, and
must not be used for agronomic decisions.

## Build

```bash
cd /home/alexander/Documents/Codex/plantvision/mobile/android
ANDROID_USER_HOME="$PWD/.android-user" ./gradlew assembleDebug
```

The debug APK is produced at `app/build/outputs/apk/debug/app-debug.apk`.
