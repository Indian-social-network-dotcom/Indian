from __future__ import annotations

import json
import os
import queue
import sys
import threading
import time
from pathlib import Path
import tkinter as tk
from tkinter import ttk

import keyboard
import pyautogui
import pyperclip
import pyttsx3
import sounddevice as sd
from rapidfuzz import fuzz, process
from vosk import Model, KaldiRecognizer

APP_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
MODEL_DIR = APP_DIR / "models" / "vosk-model-small-hi-0.22"
SAMPLE_RATE = 16000

COMMANDS = {
    "start": ["start", "स्टार्ट", "शुरू", "shuru", "chalu"],
    "stop": ["stop", "स्टॉप", "रुको", "ruko"],
    "type": ["type", "टाइप", "टाइपिंग", "likho"],
    "tab": ["tab", "टैब"],
    "shift tab": ["shift tab", "शिफ्ट टैब", "shift टेब"],
    "enter": ["enter", "इंटर", "एंटर", "click", "क्लिक"],
    "escape": ["escape", "esc", "एस्केप"],
    "up arrow": ["up arrow", "ऊपर", "अप एरो", "ऊपर एरो"],
    "down arrow": ["down arrow", "नीचे", "डाउन एरो"],
    "left arrow": ["left arrow", "बायां", "लेफ्ट एरो"],
    "right arrow": ["right arrow", "दायां", "राइट एरो"],
    "control c": ["control c", "ctrl c", "कंट्रोल सी"],
    "control v": ["control v", "ctrl v", "कंट्रोल वी"],
    "control x": ["control x", "ctrl x", "कंट्रोल एक्स"],
    "control a": ["control a", "ctrl a", "कंट्रोल ए"],
    "alt f4": ["alt f4", "alt एफ फोर"],
    "control insert": ["control insert", "ctrl insert", "control insart", "ctrl insart", "कंट्रोल इन्सर्ट"],
    "shift insert": ["shift insert", "शिफ्ट इन्सर्ट"],
    "control home": ["control home", "ctrl home"],
    "control end": ["control end", "ctrl end"],
    "control tab": ["control tab", "ctrl tab"],
    "windows": ["windows", "window", "विंडो", "विंडोज"],
    "windows d": ["windows d", "window d", "विंडोज डी"],
    "windows e": ["windows e", "window e", "विंडोज ई"],
    "windows r": ["windows r", "window r", "विंडोज आर"],
    "alt tab": ["alt tab", "ऑल्ट टैब"],
    "control z": ["control z", "ctrl z", "कंट्रोल जेड"],
    "control s": ["control s", "ctrl s", "कंट्रोल एस"],
    "run": ["run", "रन", "रन डायलॉग"],
    "desktop": ["desktop", "डेस्कटॉप"],
    "pictures": ["pictures", "पिक्चर"],
    "calculator": ["calculator", "कैलकुलेटर"],
    "close window": ["close window", "क्लोज विंडो", "विंडो बंद"],
    "minimize window": ["minimize window", "मिनिमाइज विंडो"],
    "downloads": ["downloads", "download", "डाउनलोड"],
    "documents": ["documents", "document", "डॉक्यूमेंट"],
    "powerpoint": ["powerpoint", "power point", "पावरपॉइंट"],
    "word": ["word", "winword", "विनवर्ड", "वर्ड"],
    "chrome": ["chrome", "क्रोम"],
    "notepad": ["notepad", "नोटपैड"],
    "file explorer": ["file explorer", "explorer", "फाइल एक्सप्लोरर"],
    "f1": ["f1", "एफ वन"], "f2": ["f2", "एफ टू"],
    "f3": ["f3", "एफ थ्री"], "f4": ["f4", "एफ फोर"],
    "f5": ["f5", "एफ फाइव"], "f6": ["f6", "एफ सिक्स"],
    "f7": ["f7", "एफ सेवन"], "f8": ["f8", "एफ एट"],
    "f9": ["f9", "एफ नाइन"], "f10": ["f10", "एफ टेन"], "f11": ["f11", "एफ इलेवन"],
    "f12": ["f12", "एफ ट्वेल्व"],
}
ALIASES = {alias: command for command, values in COMMANDS.items() for alias in values}
# Direct spoken names for the full keyboard, not only navigation keys.
LETTER_NAMES = {
    "a": ["a", "ए", "एय"], "b": ["b", "बी"], "c": ["c", "सी"],
    "d": ["d", "डी"], "e": ["e", "ई"], "f": ["f", "एफ"],
    "g": ["g", "जी"], "h": ["h", "एच"], "i": ["i", "आई"],
    "j": ["j", "जे"], "k": ["k", "के"], "l": ["l", "एल"],
    "m": ["m", "एम"], "n": ["n", "एन"], "o": ["o", "ओ"],
    "p": ["p", "पी"], "q": ["q", "क्यू"], "r": ["r", "आर"],
    "s": ["s", "एस"], "t": ["t", "टी"], "u": ["u", "यू"],
    "v": ["v", "वी"], "w": ["w", "डब्ल्यू"], "x": ["x", "एक्स"],
    "y": ["y", "वाई"], "z": ["z", "जेड"],
}
for key, aliases in LETTER_NAMES.items():
    COMMANDS[key] = aliases
for key, aliases in {
    "space": ["space", "स्पेस"], "backspace": ["backspace", "बैकस्पेस"],
    "delete": ["delete", "del", "डिलीट"], "home": ["home", "होम"],
    "end": ["end", "एंड"], "pageup": ["page up", "पेज अप"],
    "pagedown": ["page down", "पेज डाउन"], "insert": ["insert", "इन्सर्ट"],
    "capslock": ["caps lock", "कैप्स लॉक"], "printscreen": ["print screen", "प्रिंट स्क्रीन"],
    "control": ["control", "ctrl", "कंट्रोल"], "shift": ["shift", "शिफ्ट"],
    "alt": ["alt", "ऑल्ट"], "f9": ["f9", "एफ नाइन"],
}.items():
    COMMANDS[key] = aliases
ALIASES = {alias: command for command, values in COMMANDS.items() for alias in values}
ALL_ALIASES = list(ALIASES.keys())

def clean(text: str) -> str:
    return " ".join(text.lower().strip().replace("-", " ").split())

def match_alias(text: str):
    candidate = clean(text)
    if candidate in ALIASES:
        return ALIASES[candidate], 100
    # Never fuzzy-match a long phrase to a one-letter key alias (for example, "hello" to "l").
    choices = [alias for alias in ALL_ALIASES if len(clean(alias)) > 2]
    found = process.extractOne(candidate, choices, scorer=fuzz.WRatio)
    if found and found[1] >= 88:
        return ALIASES[found[0]], found[1]
    return None, 0

class AabhasAssistant:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Aabhas Assistant")
        self.root.geometry("520x360")
        self.root.minsize(420, 300)
        self.root.configure(padx=18, pady=18)
        self.enabled = False
        self.active = False
        self.typing_mode = False
        self.audio_queue: queue.Queue[bytes] = queue.Queue()
        self.stream = None
        self.model = None
        self.recognizer = None
        self.tts_lock = threading.Lock()
        self.tts = pyttsx3.init()
        self.tts.setProperty("rate", 165)

        ttk.Label(root, text="AABHAS ASSISTANT", font=("Segoe UI", 18, "bold")).pack(anchor="w")
        ttk.Label(root, text="Offline Voice Keyboard", font=("Segoe UI", 11)).pack(anchor="w", pady=(0, 18))
        self.status = tk.StringVar(value="Status: OFF — F9 dabakar shuru karein")
        ttk.Label(root, textvariable=self.status, wraplength=470, font=("Segoe UI", 12)).pack(anchor="w", pady=8)
        ttk.Label(root, text="F9: poora ON/OFF | Start: commands shuru | Stop: pause\nType: dictation | Stop: dictation band\nCommands ki poori list neeche hai. Audio offline process hota hai.", wraplength=470).pack(anchor="w", pady=8)
        help_text = ("KEYBOARD COMMANDS\\nCLICK = Enter | TAB = Tab | SHIFT TAB = Shift+Tab | ESCAPE = Esc\\n"
                     "UP / DOWN / LEFT / RIGHT = Arrow keys\\nF1 se F12 = Function keys\\n"
                     "CTRL C/V/X/A/Z/S = Control shortcuts\\nALT F4 = Alt+F4 | CTRL INSERT = Ctrl+Insert | SHIFT INSERT = Shift+Insert\\n"
                     "WINDOWS = Windows key | WINDOWS D/E/R = Windows shortcuts\\n"
                     "SPACE | BACKSPACE | DELETE | HOME | END | PAGE UP | PAGE DOWN | INSERT | CAPS LOCK | PRINT SCREEN\\n"
                     "A-Z = Letter keys\\nACTIONS\\nSTART = commands shuru | STOP = pause | TYPE = dictation | CLICK = Enter\\n"
                     "DOWNLOADS | DOCUMENTS | DESKTOP | PICTURES | WORD | POWERPOINT | CHROME | NOTEPAD | CALCULATOR | RUN | FILE EXPLORER\\n"
                     "CLOSE WINDOW = Alt+F4 | MINIMIZE WINDOW = minimize")
        ttk.Label(root, text="COMMAND HELP (NVDA se padh sakte hain)", font=("Segoe UI", 11, "bold")).pack(anchor="w", pady=(8, 2))
        self.help = tk.Text(root, height=11, wrap="word")
        self.help.insert("1.0", help_text)
        self.help.configure(state="disabled")
        self.help.pack(fill="both", expand=True, pady=(2, 0))
        self.log = tk.Text(root, height=7, wrap="word", state="disabled")
        self.log.pack(fill="both", expand=True, pady=(8, 0))
        self.root.protocol("WM_DELETE_WINDOW", self.close)
        self.root.after(400, self.install_hotkey)
        self.say("Aabhas Assistant taiyar hai. F9 dabakar shuru karein.")

    def log_line(self, message: str):
        def update():
            self.log.configure(state="normal")
            self.log.insert("end", message + "\n")
            self.log.see("end")
            self.log.configure(state="disabled")
        self.root.after(0, update)

    def set_status(self, message: str):
        self.root.after(0, lambda: self.status.set("Status: " + message))

    def say(self, message: str):
        self.log_line(message)
        def speak():
            try:
                with self.tts_lock:
                    self.tts.say(message)
                    self.tts.runAndWait()
            except Exception:
                pass
        threading.Thread(target=speak, daemon=True).start()

    def install_hotkey(self):
        try:
            keyboard.add_hotkey("F9", lambda: self.root.after(0, self.toggle_enabled), suppress=True)
            self.log_line("F9 hotkey ready.")
        except Exception as exc:
            self.say("F9 hotkey set nahi ho saka: " + str(exc))

    def toggle_enabled(self):
        if self.enabled:
            self.enabled = False
            self.active = False
            self.typing_mode = False
            self.stop_audio()
            self.set_status("OFF — microphone aur voice responses band")
            self.log_line("Assistant completely OFF.")
        else:
            if not MODEL_DIR.exists():
                self.say("Offline Hindi voice model nahi mila.")
                return
            try:
                if self.model is None:
                    self.model = Model(str(MODEL_DIR))
                self.recognizer = KaldiRecognizer(self.model, SAMPLE_RATE)
                self.enabled = True
                self.active = False
                self.typing_mode = False
                self.start_audio()
                self.set_status("ON — Start bolne ka intezar")
                self.say("Start Aabhas Assistant. Start boliye.")
            except Exception as exc:
                self.say("Voice system shuru nahi hua: " + str(exc))

    def finish_disable(self):
        self.enabled = False
        self.stop_audio()
        self.set_status("OFF — microphone band")

    def start_audio(self):
        self.audio_queue = queue.Queue()
        self.stream = sd.RawInputStream(samplerate=SAMPLE_RATE, blocksize=8000, dtype="int16", channels=1, callback=self.audio_callback)
        self.stream.start()
        threading.Thread(target=self.recognition_loop, daemon=True).start()

    def stop_audio(self):
        if self.stream:
            try:
                self.stream.stop()
                self.stream.close()
            except Exception:
                pass
            self.stream = None

    def audio_callback(self, indata, frames, timing, status):
        if self.enabled:
            self.audio_queue.put(bytes(indata))

    def recognition_loop(self):
        while self.enabled:
            try:
                data = self.audio_queue.get(timeout=0.25)
            except queue.Empty:
                continue
            if self.recognizer.AcceptWaveform(data):
                try:
                    text = json.loads(self.recognizer.Result()).get("text", "").strip()
                except Exception:
                    text = ""
                if text:
                    self.root.after(0, self.handle_speech, text)

    def handle_speech(self, text: str):
        if not self.enabled:
            return
        heard = clean(text)
        self.log_line("Suna: " + text)

        if not self.active:
            if match_alias(heard)[0] == "start" or heard in ("start", "स्टार्ट", "शुरू"):
                self.active = True
                self.typing_mode = False
                self.set_status("ACTIVE — command suni ja rahi hain")
                self.say("Aabhas Assistant started.")
            return

        if self.typing_mode:
            if match_alias(heard)[0] == "stop" or heard in ("typing stop", "स्टॉप टाइपिंग") or fuzz.ratio(heard, "stop") >= 82:
                self.active = False
                self.end_typing()
                self.set_status("PAUSED — dobara Start boliye")
                self.say("Stopped. Start bolne par phir sununga.")
                return
            self.type_text(text)
            return

        if match_alias(heard)[0] == "stop" or fuzz.ratio(heard, "stop") >= 88:
            self.active = False
            self.typing_mode = False
            self.set_status("PAUSED — dobara Start boliye")
            self.say("Stopped. Start bolne par phir sununga.")
            return
        if match_alias(heard)[0] == "type" or heard in ("type", "टाइप", "टाइपिंग"):
            self.typing_mode = True
            self.set_status("TYPING — bolna shuru karein; Stop se band")
            self.say("Typing shuru. Bolte jaiye. Stop bolkar typing band karein.")
            return

        command, score = match_alias(heard)
        if command:
            self.execute_command(command)
        # Low-confidence speech is ignored quietly to avoid repeated, distracting errors.
        else:
            self.log_line("Command match nahi hua; koi key press nahi ki.")

    def end_typing(self):
        self.typing_mode = False
        self.set_status("PAUSED — dobara Start boliye")

    def type_text(self, text: str):
        try:
            pyperclip.copy(text + " ")
            pyautogui.hotkey("ctrl", "v")
            self.log_line("Type kiya: " + text)
        except Exception as exc:
            self.say("Text type nahi ho saka: " + str(exc))

    def execute_command(self, command: str):
        try:
            keys = {
                "tab": ["tab"], "shift tab": ["shift", "tab"],
                "enter": ["enter"], "escape": ["esc"],
                "control insert": ["ctrl", "insert"], "shift insert": ["shift", "insert"],
                "control home": ["ctrl", "home"], "control end": ["ctrl", "end"],
                "control tab": ["ctrl", "tab"],
                "up arrow": ["up"], "down arrow": ["down"],
                "left arrow": ["left"], "right arrow": ["right"],
                "control c": ["ctrl", "c"], "control v": ["ctrl", "v"],
                "control x": ["ctrl", "x"], "control a": ["ctrl", "a"],
                "alt f4": ["alt", "f4"], "windows": ["win"],
                "windows d": ["win", "d"], "windows e": ["win", "e"],
                "windows r": ["win", "r"], "alt tab": ["alt", "tab"],
                "control z": ["ctrl", "z"], "control s": ["ctrl", "s"],
            }
            if command in keys:
                pyautogui.hotkey(*keys[command]) if len(keys[command]) > 1 else pyautogui.press(keys[command][0])
            elif command == "run":
                pyautogui.hotkey("win", "r")
            elif command in ("downloads", "documents", "desktop", "pictures", "file explorer"):
                folder_names = {"downloads": "Downloads", "documents": "Documents", "desktop": "Desktop", "pictures": "Pictures"}
                target = Path.home() / folder_names[command] if command in folder_names else Path.home()
                os.startfile(str(target))
            elif command in ("word", "powerpoint", "chrome", "notepad", "calculator"):
                app = {"word": "winword", "powerpoint": "powerpnt", "chrome": "chrome", "notepad": "notepad", "calculator": "calc"}[command]
                pyautogui.hotkey("win", "r")
                time.sleep(0.25)
                pyautogui.write(app, interval=0.03)
                pyautogui.press("enter")
            elif command == "close window":
                pyautogui.hotkey("alt", "f4")
            elif command == "minimize window":
                pyautogui.hotkey("win", "down")
            elif command.startswith("f") and command[1:].isdigit():
                pyautogui.press(command)
            elif len(command) == 1 and command.isalpha():
                pyautogui.press(command)
            elif command in ("space", "backspace", "delete", "home", "end", "pageup", "pagedown", "insert", "capslock", "printscreen", "control", "shift", "alt"):
                pyautogui.press({"control": "ctrl"}.get(command, command))
            self.log_line("Command: " + command)
        except Exception as exc:
            self.say("Command chalane mein dikkat: " + str(exc))

    def close(self):
        self.enabled = False
        self.active = False
        self.typing_mode = False
        self.stop_audio()
        try:
            keyboard.unhook_all_hotkeys()
        except Exception:
            pass
        try:
            self.tts.stop()
        except Exception:
            pass
        self.root.destroy()

def main():
    pyautogui.FAILSAFE = True
    root = tk.Tk()
    AabhasAssistant(root)
    root.mainloop()

if __name__ == "__main__":
    main()
