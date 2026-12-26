# Aabhas Assistant

A Windows desktop voice-keyboard assistant prototype for blind users and people who have difficulty using their hands.

## First prototype behaviour

- Press **F9** once: enable the microphone and hear "Start Aabhas Assistant. Start boliye."
- Say **Start**: voice commands begin.
- Say **Stop**: command listening pauses. Say **Start** again to resume.
- Say **Type**: enter dictation mode. Spoken words are pasted into the focused app.
- Say **Stop**** during dictation: dictation stops and the assistant pauses until **Start** is spoken again.
- Press **F9** again: microphone listening and voice responses are fully disabled. There is no spoken OFF message.
- Press **Escape**: emergency pause is not currently implemented as a separate mode; use Stop or F9.

## First-version commands

Keyboard: Tab, Shift Tab, Enter, Escape, Up/Down/Left/Right Arrow, Space, Backspace, Delete, Home, End, Page Up, Page Down, F1-F8, F10-F12, A-Z, Control C/V/X/A, Alt F4, Windows key, Windows D.

Actions: Run, Downloads, Documents, Desktop, Pictures, Word/Winword, PowerPoint, Chrome, Notepad, Calculator, File Explorer, Close Window, Minimize Window.

Commands are matched against known phrases using fuzzy text similarity so small recognition mistakes can still be understood. The closest match must pass a confidence threshold.

## Offline and privacy

Hindi speech recognition uses the Vosk small Hindi model bundled with the Windows build. Microphone audio is processed locally; the app does not upload audio to a server. The Windows build downloads the model during GitHub Actions packaging, so the installed portable app can recognize speech without internet.

The app uses the Windows default text-to-speech voice. Hindi spoken feedback depends on a Hindi voice being installed in Windows.

## Important test notes

- This is an early prototype, not yet a fully validated assistive product.
- Test commands in a harmless text editor first. Fuzzy recognition can occasionally choose the wrong key.
- Dictation uses the Windows clipboard and Ctrl+V; it replaces the previous clipboard contents.
- Word and PowerPoint must already be installed.
- Keep important work saved before testing shortcuts such as Alt+F4.
- Windows only. A microphone is required.

## Build

GitHub Actions downloads the offline Hindi Vosk model, installs Python dependencies, builds the Windows desktop app with PyInstaller, and uploads a ZIP artifact named **Aabhas-Assistant-Windows**.
