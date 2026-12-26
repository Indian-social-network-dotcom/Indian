# Aabhas Assistant

A Windows desktop voice-keyboard assistant prototype for blind users and people who have difficulty using their hands.

## First prototype behaviour
- F9 toggles the complete assistant ON/OFF.
- When ON, it waits for the spoken word **Start**.
- While active, spoken keyboard commands and shortcuts are executed.
- **Stop** pauses command execution until **Start** is spoken again.
- **Type** enters typing mode. Recognized speech is pasted as text; **Stop** ends typing mode and returns to command mode.
- Hindi speech recognition is local/offline using the Vosk Hindi model.
- Approximate command matching tolerates small recognition mistakes, with a confidence threshold to avoid executing unrelated phrases.

## Safety and current limitations
This is an early test build. It does not yet support every Windows command or arbitrary spoken key combinations. Test only with unsaved work closed. F9 turns off microphone listening and voice feedback. The first version uses the Windows default text-to-speech voice; Hindi voice availability depends on installed Windows voices. The Hindi speech model is bundled in the build artifact.

## Build
The GitHub Actions workflow downloads the offline Hindi Vosk model, installs dependencies, builds the Windows application with PyInstaller, and uploads a ZIP artifact.
