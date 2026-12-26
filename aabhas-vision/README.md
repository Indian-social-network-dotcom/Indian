# Sadre Video Editor

Android-native video editor project (`com.sadre.videoeditor`).

## Features
- Timeline-based video, photo, music, and voice clips.
- Video preview and per-clip playback speed.
- Voice and camera recording.
- MP4 video export and M4A audio export with Media3 Transformer.
- Per-clip volume gain (0x–2x) and a short echo/delay effect applied to decoded PCM during export.

## Build
Requires JDK 17, Android SDK platform 35, and Gradle 8.7.

```bash
gradle assembleDebug
```

The debug APK is created at `app/build/outputs/apk/debug/app-debug.apk`.

## Audio effect notes
Volume and echo are processed during MP4/M4A export. Echo is a short 180 ms feedback delay; the delay tail is limited to the clip's encoded duration. Audio preview currently previews volume but does not render the echo effect live.
