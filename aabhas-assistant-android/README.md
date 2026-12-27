# Aabhas Assistant for Android

A separate Android app in the Indian repository. It does not modify the Windows Aabhas Assistant or the existing Indian Social Network Android app.

## First milestone
- User-controlled microphone and camera permissions.
- Android Accessibility Service enabled manually by the user in Settings.
- Small floating Aabhas button supplied by the Accessibility Service.
- Voice command engine for TalkBack-friendly screen actions and app launching.

## Setup on phone
1. Install the APK.
2. Open Aabhas Assistant and grant Microphone permission. Camera permission is used only for the flashlight.
3. Open Accessibility settings and enable **Aabhas Assistant Accessibility**.
4. Keep TalkBack enabled as usual. Aabhas is an additional service and does not replace TalkBack.
5. Tap the floating Aabhas button to start or stop voice listening.

## Build
From this directory, run:
`gradle assembleDebug`

The APK is created at:
`app/build/outputs/apk/debug/app-debug.apk`

Speech recognition availability and offline language support depend on the Android speech recognition provider installed on the phone.
