from __future__ import annotations
import json, os, queue, sys, threading, time, ctypes
from pathlib import Path
from datetime import datetime
import tkinter as tk
from tkinter import ttk
import keyboard
import pyautogui
import pyperclip
import pyttsx3
import sounddevice as sd
from rapidfuzz import fuzz, process
from vosk import Model, KaldiRecognizer
from indic_transliteration import sanscript

APP_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
MODEL_DIR = APP_DIR / "models" / "vosk-model-small-hi-0.22"
SAMPLE_RATE = 16000

COMMANDS = {
 "start":["start","स्टार्ट","शुरू","shuru","chalu"],
 "commands":["commands","command","कमांड","कमांड्स","कमांड लिस्ट"],
 "stop":["stop","स्टॉप","रुको","ruko"],
 "type":["type","टाइप","टाइपिंग","likho"],
 "tab":["tab","टैब"], "shift tab":["shift tab","shift-tab","शिफ्ट टैब","shift टेब"],
 "enter":["enter","इंटर","एंटर","click","क्लिक"],
 "escape":["escape","esc","एस्केप"],
 "up arrow":["up","up arrow","upar","ऊपर","अप एरो","ऊपर एरो"],
 "down arrow":["down","down arrow","neeche","नीचे","डाउन एरो"],
 "left arrow":["left","left arrow","लेफ्ट","बायां","बायाँ","लेफ्ट एरो"],
 "right arrow":["right","right arrow","राइट","दायां","दायाँ","राइट एरो"],
 "next":["next","नेक्स्ट"], "previous":["previous","prev","प्रीवियस","प्रीवस"],
 "desktop":["desktop","डेस्कटॉप"],
 "close window":["close","close window","क्लोज","बंद करो","विंडो बंद"],
 "time":["time","टाइम","समय","वक्त"],
 "screen":["screen","स्क्रीन"], "battery":["battery","बैटरी"],
 "control c":["control c","ctrl c","copy","कॉपी","कंट्रोल सी"],
 "control v":["control v","ctrl v","paste","पेस्ट","कंट्रोल वी"],
 "control x":["control x","ctrl x","cut","कट","कंट्रोल एक्स"],
 "control a":["control a","ctrl a","कंट्रोल ए"],
 "control z":["control z","ctrl z","कंट्रोल जेड"],
 "control s":["control s","ctrl s","कंट्रोल एस"],
 "alt f4":["alt f4","alt f 4","alt four","alt for","alt एफ फोर","ऑल्ट एफ फोर","ऑल्ट एफ 4","ऑल्ट फोर"],
 "control insert":["control insert","ctrl insert","control insart","ctrl insart","कंट्रोल इन्सर्ट"],
 "shift insert":["shift insert","शिफ्ट इन्सर्ट"],
 "control home":["control home","ctrl home"], "control end":["control end","ctrl end"],
 "control tab":["control tab","ctrl tab"],
 "windows":["windows","window","विंडो","विंडोज"],
 "windows d":["windows d","window d","विंडोज डी"],
 "windows e":["windows e","window e","विंडोज ई"],
 "windows r":["windows r","window r","विंडोज आर"],
 "alt tab":["alt tab","ऑल्ट टैब"],
 "change":["change","चेंज"], "return":["return","रिटर्न"],
 "quick":["quick","क्विक"], "plus":["plus","प्लस"], "minus":["minus","माइनस"],
 "play":["play","प्ले"], "pause":["pause","पॉज","पॉज़"],
 "allselect":["allselect","ऑलसेलेक्ट"],
 "heading":["heading","हेडिंग"], "prevhead":["prevhead","प्रीवहेड"],
 "title":["title","टाइटल"], "cursor":["cursor","कर्सर"],
 "focus":["focus","फोकस"], "browse":["browse","ब्राउज","ब्राउज़"],
 "run":["run","रन"], "downloads":["downloads","download","डाउनलोड"],
 "documents":["documents","document","डॉक्यूमेंट"], "pictures":["pictures","पिक्चर"],
 "calculator":["calculator","कैलकुलेटर"], "word":["word","winword","विनवर्ड","वर्ड"],
 "powerpoint":["powerpoint","power point","पावरपॉइंट"],
 "chrome":["chrome","क्रोम"], "notepad":["notepad","नोटपैड"],
 "file explorer":["file explorer","explorer","फाइल एक्सप्लोरर"],
 "minimize window":["minimize window","minimize","मिनिमाइज"],
}
for n, hindi in enumerate(["वन","टू","थ्री","फोर","फाइव","सिक्स","सेवन","एट","नाइन","टेन","इलेवन","ट्वेल्व"],1):
 COMMANDS[f"f{n}"]=[f"f{n}",f"एफ {hindi}",f"एफ{n}"]
LETTERS={"a":["a","ए"],"b":["b","बी"],"c":["c","सी"],"d":["d","डी"],"e":["e","ई"],"f":["f","एफ"],"g":["g","जी"],"h":["h","एच"],"i":["i","आई"],"j":["j","जे"],"k":["k","के"],"l":["l","एल"],"m":["m","एम"],"n":["n","एन"],"o":["o","ओ"],"p":["p","पी"],"q":["q","क्यू"],"r":["r","आर"],"s":["s","एस"],"t":["t","टी"],"u":["u","यू"],"v":["v","वी"],"w":["w","डब्ल्यू"],"x":["x","एक्स"],"y":["y","वाई"],"z":["z","जेड"]}
COMMANDS.update(LETTERS)
COMMANDS.update({"space":["space","स्पेस"],"backspace":["backspace","बैकस्पेस"],"delete":["delete","del","डिलीट"],"home":["home","होम"],"end":["end","एंड"],"pageup":["page up","pageup","पेज अप"],"pagedown":["page down","pagedown","पेज डाउन"],"insert":["insert","इन्सर्ट"],"capslock":["caps lock","कैप्स लॉक"],"printscreen":["print screen","प्रिंट स्क्रीन"]})
ALIASES={a:c for c,vals in COMMANDS.items() for a in vals}
ALIASES.update({"shift tab":"shift tab","next":"next","previous":"previous"})

def clean(s):
 return " ".join(s.lower().strip().replace("-"," ").replace("+"," ").split())

def match_alias(text):
 candidate=clean(text)
 if candidate in ALIASES: return ALIASES[candidate],100
 # Vosk may return Hindi transliteration / split function-key names.
 replacements={"ऑल्ट":"alt","एफ":"f","फोर":"4","फॉर":"4","फोर":"4","कंट्रोल":"control","कंट्रोल":"control","शिफ्ट":"shift","इन्सर्ट":"insert","टैब":"tab"}
 normalized=candidate
 for old,new in replacements.items(): normalized=normalized.replace(old,new)
 normalized=" ".join(normalized.split())
 if normalized in ALIASES: return ALIASES[normalized],96
 choices=[a for a in ALIASES if len(a)>2]
 found=process.extractOne(candidate,choices,scorer=fuzz.WRatio)
 if found and found[1]>=76: return ALIASES[found[0]],found[1]
 return None,0

class AabhasAssistant:
 def __init__(self,root):
  self.root=root
  root.title("Aabhas Assistant")
  root.geometry("650x560")
  root.minsize(520,420)
  root.configure(padx=16,pady=16)
  self.enabled=False; self.active=False; self.typing_mode=False
  self.audio_queue=queue.Queue(); self.stream=None; self.model=None; self.recognizer=None
  self.tts_lock=threading.Lock(); self.tts=pyttsx3.init(); self.tts.setProperty("rate",165)
  ttk.Label(root,text="AABHAS ASSISTANT",font=("Segoe UI",18,"bold")).pack(anchor="w")
  ttk.Label(root,text="Offline Voice Keyboard",font=("Segoe UI",11)).pack(anchor="w",pady=(0,10))
  self.status=tk.StringVar(value="Status: OFF — F9 dabakar shuru karein")
  ttk.Label(root,textvariable=self.status,wraplength=590,font=("Segoe UI",12)).pack(anchor="w",pady=8)
  ttk.Label(root,text="F9: ON/OFF | Start: commands shuru | Stop: pause | Type: dictation",wraplength=590).pack(anchor="w",pady=4)
  ttk.Label(root,text="COMMAND HELP — NVDA se padhne ke liye is list par Tab karein",font=("Segoe UI",11,"bold")).pack(anchor="w",pady=(10,3))
  help_text=("KEYBOARD COMMANDS\n"
  "CLICK = Enter | TAB = Tab | SHIFT TAB = Shift+Tab | ESCAPE = Escape\n"
  "UPAR = Up Arrow | NEECHE = Down Arrow | LEFT = Left Arrow | RIGHT = Right Arrow\n"
  "NEXT = Tab | PREVIOUS = Shift+Tab\n"
  "F1 se F12 = Function keys\n"
  "ALT F4 ya CLOSE = Alt+F4 | COPY = Ctrl+C | PASTE = Ctrl+V | CUT = Ctrl+X | ALLSELECT = Ctrl+A\n"
  "CTRL INSERT = Ctrl+Insert | SHIFT INSERT = Shift+Insert | WINDOWS D = Desktop\n"
  "SCREEN = Insert+B | BATTERY = Insert+Shift+B | TITLE = Insert+T | CURSOR = Insert+Tab\n"
  "FOCUS / BROWSE = Insert+Space (NVDA mode toggle) | HEADING = H | PREVHEAD = Shift+H\n"
  "QUICK = Windows+A | PLUS/MINUS = speaker volume | PLAY/PAUSE = media control\n"
  "CHANGE = Alt+Tab | RETURN = Alt+Shift+Tab | TIME = current time\n"
  "SPACE | BACKSPACE | DELETE | HOME | END | PAGE UP | PAGE DOWN | INSERT | CAPS LOCK | PRINT SCREEN\n"
  "A-Z = Letter keys\n\nACTIONS\n"
  "START = commands shuru | STOP = pause | TYPE = dictation mode\n"
  "DOWNLOADS | DOCUMENTS | DESKTOP | PICTURES | WORD | POWERPOINT | CHROME | NOTEPAD | CALCULATOR | RUN | FILE EXPLORER\n"
  "WINDOWS D = Desktop | CLOSE = current window band")
  self.help=tk.Text(root,height=15,wrap="word",takefocus=True,font=("Segoe UI",11))
  self.help.insert("1.0",help_text); self.help.pack(fill="both",expand=True,pady=3)
  self.log=tk.Text(root,height=6,wrap="word",takefocus=True,font=("Segoe UI",10))
  self.log.pack(fill="both",expand=True,pady=(6,0))
  root.protocol("WM_DELETE_WINDOW",self.close)
  root.after(350,self.bring_to_front)
  root.after(500,self.install_hotkey)
  self.say("Aabhas Assistant taiyar hai. F9 dabakar shuru karein.")

 def bring_to_front(self):
  try:
   self.root.deiconify(); self.root.state("normal"); self.root.update_idletasks()
   self.root.lift(); self.root.focus_force(); self.help.focus_set()
   if os.name == "nt":
    hwnd = self.root.winfo_id()
    ctypes.windll.user32.ShowWindow(hwnd, 9)
    ctypes.windll.user32.SetForegroundWindow(hwnd)
  except Exception: pass

 def log_line(self,msg):
  def update():
   try:
    self.log.insert("end",msg+"\n"); self.log.see("end")
   except Exception: pass
  self.root.after(0,update)
 def set_status(self,msg): self.root.after(0,lambda:self.status.set("Status: "+msg))
 def say(self,msg):
  self.log_line(msg)
  def speak():
   try:
    with self.tts_lock: self.tts.say(msg); self.tts.runAndWait()
   except Exception: pass
  threading.Thread(target=speak,daemon=True).start()
 def install_hotkey(self):
  try: keyboard.add_hotkey("F9",lambda:self.root.after(0,self.toggle_enabled),suppress=True)
  except Exception as e: self.say("F9 hotkey set nahi hua: "+str(e))
 def toggle_enabled(self):
  if self.enabled:
   self.active=False; self.typing_mode=False; self.set_status("OFF — microphone band")
   self.say("Aabhas Assistant close ho gaya."); self.root.after(1500,self.finish_disable)
  else:
   if not MODEL_DIR.exists(): self.say("Offline Hindi voice model nahi mila."); return
   try:
    if self.model is None: self.model=Model(str(MODEL_DIR))
    self.recognizer=KaldiRecognizer(self.model,SAMPLE_RATE)
    self.enabled=True; self.active=False; self.typing_mode=False
    self.start_audio(); self.set_status("ON — Start bolne ka intezar")
    self.say("Start Aabhas Assistant. Start boliye.")
   except Exception as e: self.say("Voice system shuru nahi hua: "+str(e))
 def finish_disable(self):
  self.enabled=False; self.stop_audio(); self.set_status("OFF — microphone band")
 def start_audio(self):
  self.audio_queue=queue.Queue()
  self.stream=sd.RawInputStream(samplerate=SAMPLE_RATE,blocksize=8000,dtype="int16",channels=1,callback=self.audio_callback)
  self.stream.start(); threading.Thread(target=self.recognition_loop,daemon=True).start()
 def stop_audio(self):
  if self.stream:
   try: self.stream.stop(); self.stream.close()
   except Exception: pass
   self.stream=None
 def audio_callback(self,indata,frames,timing,status):
  if self.enabled: self.audio_queue.put(bytes(indata))
 def recognition_loop(self):
  while self.enabled:
   try: data=self.audio_queue.get(timeout=.25)
   except queue.Empty: continue
   if self.recognizer.AcceptWaveform(data):
    try: heard=json.loads(self.recognizer.Result()).get("text","").strip()
    except Exception: heard=""
    if heard: self.root.after(0,self.handle_speech,heard)
 def handle_speech(self,text):
  if not self.enabled:return
  heard=clean(text); self.log_line("Suna: "+text)
  if not self.active:
   if match_alias(heard)[0]=="start":
    self.active=True; self.typing_mode=False; self.set_status("ACTIVE — command suni ja rahi hain"); self.say("Aabhas Assistant started.")
   return
  if self.typing_mode:
   if match_alias(heard)[0]=="stop" or fuzz.ratio(heard,"stop")>=80:
    self.active=False; self.typing_mode=False; self.set_status("PAUSED — dobara Start boliye"); self.say("Typing band. Start bolne par phir sununga."); return
   self.type_text(text); return
  cmd,score=match_alias(heard)
  if cmd=="stop":
   self.active=False; self.typing_mode=False; self.set_status("PAUSED — dobara Start boliye"); self.say("Stopped. Start bolne par phir sununga."); return
  if cmd=="type":
   self.typing_mode=True; self.set_status("TYPING — Stop bolkar band karein"); self.say("Typing shuru. Stop bolkar band karein."); return
  if cmd=="commands":
   self.show_commands(); return
  if cmd:self.execute_command(cmd)
  else:self.log_line("Command match nahi hua; koi key press nahi ki.")
 def type_text(self,text):
  try:
   roman=sanscript.transliterate(text,sanscript.DEVANAGARI,sanscript.ITRANS)
   for old,new in [("A","aa"),("I","ee"),("U","oo"),("RRi","ri"),("R^i","ri"),("M","n"),(".n","n"),(".N","n"),("~N","n"),("~n","n")]:
    roman=roman.replace(old,new)
   roman=roman.replace(" ."," ").strip()
   pyperclip.copy(roman+" "); pyautogui.hotkey("ctrl","v")
   self.log_line("Roman typing: "+roman)
  except Exception as e:self.say("Text type nahi ho saka: "+str(e))
 def show_commands(self):
  try:
   if getattr(self,"command_window",None) is not None and self.command_window.winfo_exists():
    self.command_window.deiconify(); self.command_window.lift(); self.command_text.focus_set(); return
   win=tk.Toplevel(self.root)
   self.command_window=win
   win.title("Aabhas Assistant — Command List")
   win.geometry("620x520")
   win.transient(self.root)
   frame=ttk.Frame(win,padding=10); frame.pack(fill="both",expand=True)
   ttk.Label(frame,text="AABHAS ASSISTANT — VOICE COMMANDS",font=("Segoe UI",14,"bold")).pack(anchor="w",pady=(0,8))
   content=("START = command sunna shuru\nSTOP = command pause\nTYPE = Roman Hindi dictation shuru\nCOMMANDS = yeh command list kholna\n\n"
    "CLICK = Enter\nTAB = Tab\nSHIFT TAB = Shift+Tab\nESCAPE = Escape\n"
    "UPAR = Up Arrow\nNEECHE = Down Arrow\nLEFT = Left Arrow\nRIGHT = Right Arrow\n"
    "NEXT = Tab\nPREVIOUS = Shift+Tab\nF1 se F12 = Function keys\n"
    "CLOSE = Alt+F4\nCOPY = Ctrl+C\nPASTE = Ctrl+V\nCUT = Ctrl+X\nALLSELECT = Ctrl+A\n"
    "SCREEN = NVDA Insert+B\nBATTERY = NVDA Insert+Shift+B\nTITLE = NVDA Insert+T\nCURSOR = NVDA Insert+Tab\n"
    "FOCUS / BROWSE = NVDA Insert+Space\nHEADING = H\nPREVHEAD = Shift+H\n"
    "CHANGE = Alt+Tab\nRETURN = Alt+Shift+Tab\nQUICK = Windows+A\nPLUS = Volume Up\nMINUS = Volume Down\n"
    "PLAY / PAUSE = Media Play/Pause\nTIME = current time\n"
    "DOWNLOADS = open Downloads\nDOCUMENTS = open Documents\nDESKTOP = open Desktop\nPICTURES = open Pictures\n"
    "WORD = Microsoft Word\nPOWERPOINT = PowerPoint\nCHROME = Chrome\nNOTEPAD = Notepad\nCALCULATOR = Calculator\n"
    "RUN = Windows Run\nFILE EXPLORER = File Explorer\nA-Z = letter keys\nSPACE / BACKSPACE / DELETE / HOME / END / PAGE UP / PAGE DOWN")
   area=ttk.Frame(frame); area.pack(fill="both",expand=True)
   scroll=ttk.Scrollbar(area,orient="vertical"); scroll.pack(side="right",fill="y")
   self.command_text=tk.Text(area,wrap="word",font=("Segoe UI",11),yscrollcommand=scroll.set,takefocus=True)
   self.command_text.pack(side="left",fill="both",expand=True)
   scroll.config(command=self.command_text.yview)
   self.command_text.insert("1.0",content); self.command_text.configure(state="disabled")
   ttk.Button(frame,text="Close",command=win.destroy).pack(anchor="e",pady=(8,0))
   win.bind("<Escape>",lambda event:win.destroy())
   win.after(150,self.command_text.focus_set)
  except Exception as e:self.say("Command list nahi khul saki: "+str(e))
 def execute_command(self,cmd):
  try:
   keys={"tab":["tab"],"shift tab":["shift","tab"],"next":["tab"],"previous":["shift","tab"],
    "enter":["enter"],"escape":["esc"],"control insert":["ctrl","insert"],"shift insert":["shift","insert"],
    "control home":["ctrl","home"],"control end":["ctrl","end"],"control tab":["ctrl","tab"],
    "up arrow":["up"],"down arrow":["down"],"left arrow":["left"],"right arrow":["right"],
    "control c":["ctrl","c"],"control v":["ctrl","v"],"control x":["ctrl","x"],"control a":["ctrl","a"],
    "alt f4":["alt","f4"],"windows":["win"],"windows d":["win","d"],"windows e":["win","e"],
    "windows r":["win","r"],"alt tab":["alt","tab"],"control z":["ctrl","z"],"control s":["ctrl","s"],
    "screen":["insert","b"],"battery":["insert","shift","b"],"title":["insert","t"],"cursor":["insert","tab"],
    "focus":["insert","space"],"browse":["insert","space"],"heading":["h"],"prevhead":["shift","h"],
    "change":["alt","tab"],"return":["alt","shift","tab"],"quick":["win","a"],"allselect":["ctrl","a"],
    "desktop":["win","d"],"close window":["alt","f4"]}
   if cmd in keys:
    pyautogui.hotkey(*keys[cmd]) if len(keys[cmd])>1 else pyautogui.press(keys[cmd][0])
   elif cmd=="plus": pyautogui.press("volumeup")
   elif cmd=="minus": pyautogui.press("volumedown")
   elif cmd in ("play","pause"): pyautogui.press("playpause")
   elif cmd=="time":
    now=datetime.now().strftime("%I:%M %p"); self.say("Abhi samay hai "+now)
   elif cmd=="run":pyautogui.hotkey("win","r")
   elif cmd in ("downloads","documents","desktop","pictures","file explorer"):
    folders={"downloads":"Downloads","documents":"Documents","desktop":"Desktop","pictures":"Pictures"}
    os.startfile(str(Path.home()/folders[cmd])) if cmd in folders else os.startfile(str(Path.home()))
   elif cmd in ("word","powerpoint","chrome","notepad","calculator"):
    app={"word":"winword","powerpoint":"powerpnt","chrome":"chrome","notepad":"notepad","calculator":"calc"}[cmd]
    pyautogui.hotkey("win","r"); time.sleep(.35); pyautogui.write(app,interval=.04); pyautogui.press("enter")
   elif cmd=="minimize window":pyautogui.hotkey("win","down")
   elif cmd.startswith("f") and cmd[1:].isdigit():pyautogui.press(cmd)
   elif len(cmd)==1 and cmd.isalpha():pyautogui.press(cmd)
   elif cmd in ("space","backspace","delete","home","end","pageup","pagedown","insert","capslock","printscreen"):
    pyautogui.press(cmd)
   self.log_line("Command: "+cmd)
  except Exception as e:self.say("Command chalane mein dikkat: "+str(e))
 def close(self):
  self.enabled=False; self.active=False; self.typing_mode=False; self.stop_audio()
  try:keyboard.unhook_all_hotkeys()
  except Exception:pass
  try:self.tts.stop()
  except Exception:pass
  self.root.destroy()

def main():
 pyautogui.FAILSAFE=True
 root=tk.Tk()
 app=AabhasAssistant(root)
 root.mainloop()
if __name__=="__main__":main()
