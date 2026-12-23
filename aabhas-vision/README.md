# Aabhas Vision

A standalone native Android app inside the Indian repository. It is not part of the Indian website and does not use a WebView.

## Neckband shortcuts

- Volume Up: single press = next accessible item; double press = Back; long press = media volume up.
- Volume Down: single press = previous accessible item; double press = Home; long press = media volume down.
- Middle Play/Pause: single press = activate focused item; double press = media Play/Pause; long press = select focused item.

## Install and enable

1. Install the APK.
2. Open Android Settings > Accessibility > Aabhas Vision Neckband Shortcuts.
3. Enable the accessibility service.
4. Return to Aabhas Vision and turn the shortcut switch ON.
5. Connect the Bluetooth neckband and test each button.

Android and some neckband firmware versions may reserve volume/media buttons or deliver different key events. Actual behaviour must be tested on the target phone with TalkBack enabled.

## Build

From the repository root:

```bash
gradle -p aabhas-vision assembleDebug
```

APK output:

`aabhas-vision/app/build/outputs/apk/debug/app-debug.apk`

GitHub Actions builds the debug APK automatically when this folder changes, and also supports manual runs.
