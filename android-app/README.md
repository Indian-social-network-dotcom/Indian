# Indian Native Android App

This is a separate native Android application project. The existing Indian website and its current production features remain unchanged.

## Application identity

- App display name: Indian
- Android application ID / package name: `indian.socialnetwork.app`
- Firebase project to connect: `indian-84a86`
- Existing OneSignal App ID: `019d756d-8ff5-4c09-bcab-75ace208d8da` (Google Android FCM credentials were configured in the existing OneSignal app on 2026-11-06)

The application ID is now selected for this project. Register this exact, case-sensitive ID in Firebase before downloading `google-services.json`. Firebase does not allow changing the package name of an already registered Android app.

## Current project status

Native OneSignal initialization and Firebase-user identity linking are present in the Android app. The app polls the website's `window.firebaseCurrentUid` value and uses the same `indian_firebase_<UID>` OneSignal external ID as the website. A fresh build and real-device push subscription/delivery test are still required. The production website and Cloudflare Worker are not changed by this Android build.

## Existing website integration facts

- Website: https://indian-social-network-dotcom.github.io/Indian/
- Firebase project: `indian-84a86`
- Firestore region: `asia-south2`
- Existing call documents are stored in the Firestore `calls` collection.
- Existing call fields include `callerId`, `calleeId`, `callerName`, `callerPhotoURL`, `callType`, and `status`.
- The existing Cloudflare Worker sends call push notifications through the existing OneSignal app.
- The current website ringtone file is at repository root: `incoming-ringtone.mp3.mpeg`.

## Android build setup

- Build with JDK 17 and Gradle 8.14.4 using the repository GitHub Actions workflow.
- The starter app uses minSdk 24 and targetSdk 35.
- Firebase config file `app/google-services.json` is already present for package `indian.socialnetwork.app`.
- Native OneSignal SDK version 5.10.2 is included in Gradle dependencies.
- The workflow produces the `Indian-debug-apk` artifact.

## Safety boundaries

- Do not change the production website, Cloudflare Worker, Firebase Security Rules, Messages audio attachments, or Games as part of this Android build.
- Do not commit service-account keys, OneSignal REST API keys, or other private secrets.
- Android notification permission, OneSignal subscription state, channel settings, device manufacturer restrictions, battery settings, and force-stop behavior must be tested on the actual phone. Do not promise that a notification will always arrive in every OS state.


## Indian Assistant foundation

The native Android project now includes an initial assistant foundation:

- A native, TalkBack-friendly Assistant screen with typed commands and microphone control.
- Offline-only speech recognition through Android's on-device SpeechRecognizer API (Android 12 / API 31 or newer, only when the device reports an on-device recognizer available). It deliberately does not fall back to a network speech recognizer.
- A floating overlay button, enabled from the Assistant screen after the user grants Android's "Display over other apps" permission.
- Initial commands for opening installed apps and websites, opening supported Settings screens, torch control, camera/video intents, Home/Back, and opening the dialer for a number or a uniquely matched contact. Calls are not placed automatically.
- A VoiceInteractionService, session entry point, and recognition-service wrapper that delegates only to Android's on-device recognizer, so the user can select Indian Assistant in Android's Default digital assistant settings. Power-button activation is controlled by Android and the phone manufacturer; it is not guaranteed on every device.

This is a foundation, not a completed release. The Android assistant page still needs a safe bridge from the Indian website's Assistant page, and the offline Hindi/English recognition models must be checked on actual devices. The assistant is not always listening: voice capture begins only after the user opens it through the Assistant entry point or taps the floating button. Real-device testing is required for permissions, OEM power-button shortcuts, overlay behavior, and installed offline language support.

### Indian Assistant page integration

The Indian Android WebView identifies itself with the `IndianAndroidApp` user-agent token. The lazy-loaded website Assistant page uses only the narrow `indianassistant://` navigation actions (`sync`, `enable`, `disable`, and `open`). MainActivity handles these only for top-level navigations initiated while the current page is HTTPS on the trusted Indian GitHub Pages host; no general JavaScript interface is exposed.

- `enable` stores the Assistant ON preference and requests the user's Display over other apps permission before starting the floating button. The floating button runs as a user-visible foreground service with an ongoing notification so Android background limits are less likely to stop it.
- `disable` stores OFF and stops the floating button.
- `open` opens the native Assistant screen.
- `sync` reports the saved ON/OFF state back to the page.
- The website controls are being delivered separately in PR #128 and require both changes to be merged before they work together.

The power-button shortcut still requires the user to select Indian as the Android default digital assistant, and device/OEM support varies. Offline recognition still requires Android 12/API 31+, an on-device recognition service, and a locally installed language model.

