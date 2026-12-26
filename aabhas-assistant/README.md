# Aabhas Assistant

Windows offline voice keyboard assistant for blind users and people with limited hand mobility.

## Operation
- F9 enables the assistant; say Start to begin voice commands.
- Stop pauses command mode; say Start to resume.
- Type enters dictation mode; say Stop to finish dictation and pause.
- F9 disables the assistant and announces that it has closed.
- Closing the main window with X stops microphone capture and exits the background process.

## Keyboard commands
- CLICK or ENTER: Enter key
- TAB; SHIFT TAB; ESCAPE
- UP, DOWN, LEFT, RIGHT
- F1 through F12
- CTRL C, CTRL V, CTRL X, CTRL A, CTRL Z, CTRL S
- ALT F4; ALT TAB
- CTRL INSERT; SHIFT INSERT; CTRL HOME; CTRL END; CTRL TAB
- WINDOWS; WINDOWS D; WINDOWS E; WINDOWS R
- SPACE, BACKSPACE, DELETE, HOME, END, PAGE UP, PAGE DOWN, INSERT, CAPS LOCK, PRINT SCREEN
- A-Z letter keys

## Actions
START, STOP, TYPE, RUN, DOWNLOADS, DOCUMENTS, DESKTOP, PICTURES, WORD, POWERPOINT, CHROME, NOTEPAD, CALCULATOR, FILE EXPLORER, CLOSE WINDOW, MINIMIZE WINDOW.

The app displays an accessible command-help list in its main window. Speech matching uses exact aliases first and a stricter fuzzy threshold for likely recognition errors. Unmatched speech is logged quietly rather than repeatedly announcing an error. Always test shortcuts in a harmless text editor first: a mistaken shortcut can affect the active app.

## Privacy and limitations
Hindi speech recognition uses the bundled Vosk Hindi model and processes microphone audio locally. Dictation pastes recognized text through the clipboard, replacing its previous contents. A Hindi Windows speech voice may be needed for Hindi spoken feedback. This is a prototype; voice recognition is not perfect. Word and PowerPoint must already be installed.

## Build
GitHub Actions builds a single-file Windows executable using PyInstaller and uploads it as the **Aabhas-Assistant-EXE** artifact.
