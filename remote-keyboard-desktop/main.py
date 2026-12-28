import base64
import ctypes
import hashlib
import hmac
import json
import os
import queue
import secrets
import socket
import socketserver
import sys
import threading
import tkinter as tk
try:
    import soundcard as sc
    import numpy as np
except Exception:
    sc = None
    np = None
from pathlib import Path
from tkinter import messagebox

APP_NAME = "Remote Keyboard"
PORT = 45871
AUDIO_PORT = 45872
AUDIO_RATE = 16000
AUDIO_BLOCK = 320
PBKDF2_ROUNDS = 200_000

VK = {
    "BACKSPACE": 0x08, "TAB": 0x09, "ENTER": 0x0D, "SHIFT": 0x10,
    "CTRL": 0x11, "CONTROL": 0x11, "ALT": 0x12, "PAUSE": 0x13,
    "CAPSLOCK": 0x14, "ESC": 0x1B, "ESCAPE": 0x1B, "SPACE": 0x20,
    "PAGEUP": 0x21, "PAGEDOWN": 0x22, "END": 0x23, "HOME": 0x24,
    "LEFT": 0x25, "UP": 0x26, "RIGHT": 0x27, "DOWN": 0x28,
    "PRINTSCREEN": 0x2C, "INSERT": 0x2D, "DELETE": 0x2E,
    "0": 0x30, "1": 0x31, "2": 0x32, "3": 0x33, "4": 0x34,
    "5": 0x35, "6": 0x36, "7": 0x37, "8": 0x38, "9": 0x39,
    "A": 0x41, "B": 0x42, "C": 0x43, "D": 0x44, "E": 0x45,
    "F": 0x46, "G": 0x47, "H": 0x48, "I": 0x49, "J": 0x4A,
    "K": 0x4B, "L": 0x4C, "M": 0x4D, "N": 0x4E, "O": 0x4F,
    "P": 0x50, "Q": 0x51, "R": 0x52, "S": 0x53, "T": 0x54,
    "U": 0x55, "V": 0x56, "W": 0x57, "X": 0x58, "Y": 0x59, "Z": 0x5A,
    "WIN": 0x5B, "WINDOWS": 0x5B, "F1": 0x70, "F2": 0x71,
    "F3": 0x72, "F4": 0x73, "F5": 0x74, "F6": 0x75,
    "F7": 0x76, "F8": 0x77, "F9": 0x78, "F10": 0x79,
    "F11": 0x7A, "F12": 0x7B, "NUMLOCK": 0x90, "SCROLLLOCK": 0x91,
    "NUMPAD0": 0x60, "NUMPAD1": 0x61, "NUMPAD2": 0x62,
    "NUMPAD3": 0x63, "NUMPAD4": 0x64, "NUMPAD5": 0x65,
    "NUMPAD6": 0x66, "NUMPAD7": 0x67, "NUMPAD8": 0x68,
    "NUMPAD9": 0x69, "MULTIPLY": 0x6A, "ADD": 0x6B,
    "SUBTRACT": 0x6D, "DECIMAL": 0x6E, "DIVIDE": 0x6F,
    "SEMICOLON": 0xBA, "EQUAL": 0xBB, "COMMA": 0xBC, "MINUS": 0xBD,
    "PERIOD": 0xBE, "SLASH": 0xBF, "BACKTICK": 0xC0, "LBRACKET": 0xDB,
    "BACKSLASH": 0xDC, "RBRACKET": 0xDD, "QUOTE": 0xDE, "MENU": 0x5D,
    "LWIN": 0x5B, "RWIN": 0x5C, "LSHIFT": 0xA0, "RSHIFT": 0xA1,
    "LCTRL": 0xA2, "RCTRL": 0xA3, "LALT": 0xA4, "RALT": 0xA5,
    "VOLUME_MUTE": 0xAD, "VOLUME_DOWN": 0xAE, "VOLUME_UP": 0xAF,
    "MEDIA_NEXT": 0xB0, "MEDIA_PREVIOUS": 0xB1, "MEDIA_STOP": 0xB2,
    "MEDIA_PLAY_PAUSE": 0xB3, "BROWSER_BACK": 0xA6, "BROWSER_FORWARD": 0xA7,
    "BROWSER_REFRESH": 0xA8, "BROWSER_HOME": 0xAC,
}

def config_path():
    base = Path(os.environ.get("LOCALAPPDATA", str(Path.home())))
    folder = base / "RemoteKeyboard"
    folder.mkdir(parents=True, exist_ok=True)
    return folder / "receiver.json"

def derive_key(password, salt):
    return hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, PBKDF2_ROUNDS)

def get_lan_ip():
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("192.0.2.1", 9))
        return sock.getsockname()[0]
    except OSError:
        return "IP not detected"
    finally:
        sock.close()

def press_key(name, down):
    key = str(name).upper().replace(" ", "")
    if key not in VK:
        raise ValueError("Unsupported key: " + key)
    if sys.platform != "win32":
        raise RuntimeError("Keyboard input is available only on Windows.")
    flags = 0 if down else 0x0002
    ctypes.windll.user32.keybd_event(VK[key], 0, flags, 0)

def tap_key(name):
    press_key(name, True)
    press_key(name, False)

def type_text(value):
    if sys.platform != "win32":
        raise RuntimeError("Text input is available only on Windows.")
    user32 = ctypes.windll.user32
    KEYEVENTF_UNICODE = 0x0004
    KEYEVENTF_KEYUP = 0x0002
    for char in str(value)[:4000]:
        code = ord(char)
        user32.keybd_event(0, code, KEYEVENTF_UNICODE, 0)
        user32.keybd_event(0, code, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, 0)

class RemoteHandler(socketserver.StreamRequestHandler):
    def handle(self):
        self.request.settimeout(45)
        server = self.server
        nonce = secrets.token_bytes(32)
        challenge = {
            "type": "challenge",
            "salt": base64.b64encode(server.salt).decode("ascii"),
            "nonce": base64.b64encode(nonce).decode("ascii"),
            "rounds": PBKDF2_ROUNDS,
            "protocol": 1,
        }
        self.wfile.write((json.dumps(challenge) + "\n").encode("utf-8"))
        self.wfile.flush()
        try:
            auth = json.loads(self.rfile.readline(4096).decode("utf-8"))
            if auth.get("type") != "auth":
                return
            proof = hmac.new(server.derived_key, nonce, hashlib.sha256).hexdigest()
            if not hmac.compare_digest(str(auth.get("proof", "")), proof):
                self.wfile.write(b'{"type":"error","message":"Password incorrect"}\n')
                self.wfile.flush()
                return
            self.wfile.write(b'{"type":"authenticated","message":"Connected"}\n')
            self.wfile.flush()
            server.events.put(("connected", self.client_address[0]))
            audio_stop = threading.Event()
            audio_thread = threading.Thread(target=self.stream_audio, args=(audio_stop,), daemon=True)
            audio_thread.start()
            while True:
                line = self.rfile.readline(8192)
                if not line:
                    break
                try:
                    packet = json.loads(line.decode("utf-8"))
                    self.process_packet(packet)
                except (ValueError, TypeError, KeyError, json.JSONDecodeError) as exc:
                    self.wfile.write((json.dumps({"type":"error","message":str(exc)}) + "\n").encode("utf-8"))
                    self.wfile.flush()
        except (OSError, UnicodeError, json.JSONDecodeError):
            pass
        finally:
            if "audio_stop" in locals():
                audio_stop.set()
            server.events.put(("disconnected", self.client_address[0]))

    def stream_audio(self, stop_event):
        if sc is None or np is None:
            self.server.events.put(("audio_unavailable", self.client_address[0]))
            return
        udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            speaker = sc.default_speaker()
            loopback = sc.get_microphone(id=str(speaker.name), include_loopback=True)
            with loopback.recorder(samplerate=AUDIO_RATE, channels=1, blocksize=AUDIO_BLOCK) as recorder:
                while not stop_event.is_set():
                    samples = recorder.record(numframes=AUDIO_BLOCK)
                    pcm = (np.clip(samples[:, 0], -1.0, 1.0) * 32767).astype(np.int16)
                    udp.sendto(pcm.tobytes(), (self.client_address[0], AUDIO_PORT))
        except Exception as exc:
            self.server.events.put(("audio_error", str(exc)))
        finally:
            udp.close()

    def process_packet(self, packet):
        kind = packet.get("type")
        if kind == "key":
            action = packet.get("action", "tap")
            key = packet.get("key", "")
            if action == "tap":
                tap_key(key)
            elif action == "down":
                press_key(key, True)
            elif action == "up":
                press_key(key, False)
            else:
                raise ValueError("Unknown key action")
        elif kind == "combo":
            keys = packet.get("keys", [])
            if not isinstance(keys, list) or not keys or len(keys) > 5:
                raise ValueError("Invalid key combination")
            normalized = [str(k).upper() for k in keys]
            for key in normalized:
                if key not in VK:
                    raise ValueError("Unsupported key: " + key)
            for key in normalized:
                press_key(key, True)
            for key in reversed(normalized):
                press_key(key, False)
        elif kind == "text":
            type_text(packet.get("text", ""))
        elif kind == "ping":
            self.wfile.write(b'{"type":"pong"}\n')
            self.wfile.flush()
        else:
            raise ValueError("Unknown command")

class RemoteServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, address, salt, derived_key, events):
        self.salt = salt
        self.derived_key = derived_key
        self.events = events
        super().__init__(address, RemoteHandler)

class RemoteKeyboardApp:
    def __init__(self, root):
        self.root = root
        self.server = None
        self.server_thread = None
        self.events = queue.Queue()
        self.connected = False
        self.configured = False
        self.root.title(APP_NAME)
        self.root.configure(bg="#101827")
        # Start as a normal window: forced fullscreen can make focus navigation
        # difficult for screen-reader users.
        self.root.attributes("-fullscreen", False)
        self.root.geometry("900x650")
        self.root.minsize(720, 560)
        self.root.protocol("WM_DELETE_WINDOW", self.exit_app)
        self.root.bind("<F11>", lambda _e: self.toggle_fullscreen())
        self.root.bind_all("<Control-s>", lambda _e: self.apply_password())
        self.root.bind_all("<Control-r>", lambda _e: self.start_receiver())
        self.root.bind_all("<Control-q>", lambda _e: self.exit_app())
        self.build_ui()
        self.focusable_controls = [self.password, self.apply_button, self.start_button, self.stop_button, self.exit_button, self.fullscreen_button]
        # Handle Tab globally, including when NVDA leaves focus on a label
        # or another non-button widget. Widget-only bindings missed that case.
        self.root.bind_all("<Tab>", self.handle_tab, add="+")
        self.root.bind_all("<Shift-Tab>", self.handle_tab, add="+")
        self.root.after(150, self.poll_events)
        self.root.after(250, self.load_existing_config)
    def build_ui(self):
        outer = tk.Frame(self.root, bg="#101827")
        outer.pack(fill="both", expand=True, padx=42, pady=30)
        tk.Label(outer, text="REMOTE KEYBOARD", font=("Segoe UI", 30, "bold"),
                 fg="#ffffff", bg="#101827").pack(pady=(12, 4))
        tk.Label(outer, text="Windows Receiver", font=("Segoe UI", 15),
                 fg="#b9c7d8", bg="#101827").pack(pady=(0, 28))

        panel = tk.Frame(outer, bg="#1c293b", padx=34, pady=28)
        panel.pack(fill="x", padx=60)
        tk.Label(panel, text="Laptop Password", font=("Segoe UI", 19, "bold"),
                 fg="#ffffff", bg="#1c293b").pack(anchor="w")
        tk.Label(panel, text="Set your password once. Enter it on your phone whenever you connect.",
                 font=("Segoe UI", 12), fg="#c4d0df", bg="#1c293b").pack(anchor="w", pady=(7, 14))
        self.password = tk.Entry(panel, show="*", font=("Segoe UI", 17), width=34,
                                 relief="flat", bg="#ffffff", fg="#111827",
                                 insertbackground="#111827")
        self.password.pack(anchor="w", ipady=9, pady=(0, 14))
        self.password.configure(takefocus=True)
        self.password.bind("<Return>", lambda _e: self.apply_password())
        controls = tk.Frame(panel, bg="#1c293b")
        controls.pack(anchor="w")
        self.apply_button = tk.Button(controls, text="Save Password", command=self.apply_password,
                                      font=("Segoe UI", 13, "bold"), bg="#2563eb",
                                      fg="white", activebackground="#1d4ed8",
                                      activeforeground="white", padx=20, pady=10,
                                      relief="flat", takefocus=True)
        self.apply_button.pack(side="left", padx=(0, 10))
        self.start_button = tk.Button(controls, text="Start Remote Keyboard",
                                      command=self.start_receiver,
                                      font=("Segoe UI", 13, "bold"), bg="#059669",
                                      fg="white", activebackground="#047857",
                                      activeforeground="white", padx=20, pady=10,
                                      relief="flat", takefocus=True, state="disabled")
        self.start_button.pack(side="left", padx=(0, 10))
        self.stop_button = tk.Button(controls, text="Stop", command=self.stop_receiver,
                                     font=("Segoe UI", 13, "bold"), bg="#b91c1c",
                                     fg="white", activebackground="#991b1b",
                                     activeforeground="white", padx=20, pady=10,
                                     relief="flat", takefocus=True, state="disabled")
        self.stop_button.pack(side="left")

        self.status = tk.Label(outer, text="Status: Not configured",
                               font=("Segoe UI", 14, "bold"), fg="#fbbf24",
                               bg="#101827")
        self.status.pack(pady=(28, 8))
        self.connection = tk.Label(outer, text="",
                                   font=("Segoe UI", 13), fg="#d7e2ef",
                                   bg="#101827", justify="center")
        self.connection.pack(pady=5)
        self.help_text = tk.Label(outer,
            text="Keyboard: Tab / Shift+Tab moves between controls; Enter activates.\n"
                 "Ctrl+S saves password | Ctrl+R starts | Ctrl+Q exits | F11 fullscreen.\n"
                 "Start Remote Keyboard before connecting from your phone.",
            font=("Segoe UI", 11), fg="#9fb0c4", bg="#101827", justify="center")
        self.help_text.pack(pady=(18, 20))

        bottom = tk.Frame(outer, bg="#101827")
        bottom.pack(side="bottom", fill="x")
        self.exit_button = tk.Button(bottom, text="Exit", command=self.exit_app,
                  font=("Segoe UI", 13, "bold"), bg="#374151", fg="white",
                  activebackground="#4b5563", activeforeground="white",
                  padx=28, pady=9, relief="flat", takefocus=True)
        self.exit_button.pack(side="right", padx=10, pady=8)
        self.fullscreen_button = tk.Button(bottom, text="Toggle Full Screen (F11)", command=self.toggle_fullscreen,
                  font=("Segoe UI", 11), bg="#263548", fg="white",
                  activebackground="#334155", activeforeground="white",
                  padx=18, pady=9, relief="flat", takefocus=True)
        self.fullscreen_button.pack(side="left", padx=10, pady=8)

    def handle_tab(self, event):
        controls = self.focusable_controls
        if not controls:
            return "break"
        try:
            current = self.root.focus_get()
            index = controls.index(current)
        except (ValueError, AttributeError):
            index = -1
        backwards = bool(getattr(event, "state", 0) & 0x0001) or getattr(event, "keysym", "") == "ISO_Left_Tab"
        step = -1 if backwards else 1
        if index < 0 and backwards:
            index = 0
        for offset in range(1, len(controls) + 1):
            candidate = controls[(index + step * offset) % len(controls)]
            try:
                if str(candidate.cget("state")) != "disabled" and candidate.winfo_ismapped():
                    candidate.focus_set()
                    self.root.bell()
                    break
            except tk.TclError:
                continue
        return "break"

    def load_existing_config(self):
        path = config_path()
        if not path.exists():
            self.status.configure(text="Status: Set a password of at least 8 characters.")
            self.root.after(500, self.password.focus_force)
            return
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            salt = base64.b64decode(data["salt"])
            key = base64.b64decode(data["key"])
            self.salt, self.derived_key = salt, key
            self.configured = True
            self.start_button.configure(state="normal")
            self.status.configure(text="Status: Password saved. Press Enter on Start Remote Keyboard or use Tab.", fg="#fbbf24")
            self.root.after(500, self.start_button.focus_force)
        except Exception:
            self.status.configure(text="Saved settings could not be loaded. Set a new password.", fg="#fbbf24")
            self.root.after(500, self.password.focus_force)

    def apply_password(self):
        password = self.password.get()
        if len(password) < 8:
            messagebox.showwarning("Password too short", "Please enter at least 8 characters.")
            self.password.focus_set()
            return
        salt = secrets.token_bytes(16)
        key = derive_key(password, salt)
        data = {
            "version": 1,
            "salt": base64.b64encode(salt).decode("ascii"),
            "key": base64.b64encode(key).decode("ascii"),
        }
        path = config_path()
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(data), encoding="utf-8")
        os.replace(temp, path)
        self.password.delete(0, tk.END)
        self.salt, self.derived_key = salt, key
        self.configured = True
        self.start_button.configure(state="normal")
        self.status.configure(text="Status: Password saved. Press Tab to Start Remote Keyboard.", fg="#34d399")
        self.root.bell()
        self.root.after(150, self.start_button.focus_force)

    def start_receiver(self):
        if not getattr(self, "configured", False):
            self.status.configure(text="Status: Save a password first.", fg="#fbbf24")
            return
        if self.server:
            self.status.configure(text="Status: Receiver is already running.", fg="#34d399")
            return
        self.start_server(self.salt, self.derived_key)
        if self.server:
            self.start_button.configure(state="disabled")
            self.stop_button.configure(state="normal")
            self.status.configure(text="Status: Remote Keyboard started. Waiting for phone.", fg="#34d399")
            self.root.bell()

    def stop_receiver(self):
        if self.server:
            try:
                self.server.shutdown()
                self.server.server_close()
            except Exception:
                pass
            self.server = None
        if hasattr(self, "start_button"):
            self.start_button.configure(state="normal" if getattr(self, "configured", False) else "disabled")
            self.stop_button.configure(state="disabled")
        if hasattr(self, "status"):
            self.status.configure(text="Status: Receiver stopped.", fg="#fbbf24")
        if hasattr(self, "connection"):
            self.connection.configure(text="Click Start Remote Keyboard when you want to connect.")

    def start_server(self, salt, key):
        if self.server:
            try:
                self.server.shutdown()
                self.server.server_close()
            except Exception:
                pass
        try:
            self.server = RemoteServer((get_lan_ip(), PORT), salt, key, self.events)
            self.server_thread = threading.Thread(target=self.server.serve_forever, daemon=True)
            self.server_thread.start()
            ip = get_lan_ip()
            self.connection.configure(
                text=f"Connection details for the phone app:\nLaptop IP: {ip}\nPort: {PORT}\n"
                     "Both devices must be connected to the same mobile hotspot."
            )
        except OSError as exc:
            self.server = None
            self.status.configure(text="Status: Could not start receiver", fg="#f87171")
            self.connection.configure(text=f"Network error: {exc}")

    def poll_events(self):
        try:
            while True:
                event, address = self.events.get_nowait()
                if event == "connected":
                    self.connected = True
                    self.status.configure(text="Status: Phone connected", fg="#34d399")
                    self.root.bell()
                elif event == "disconnected":
                    self.connected = False
                    self.status.configure(text="Status: Receiver started. Phone disconnected.", fg="#34d399")
                elif event == "audio_unavailable":
                    self.status.configure(text="Status: Connected; audio support unavailable.", fg="#fbbf24")
                elif event == "audio_error":
                    self.status.configure(text="Status: Connected; audio capture error.", fg="#fbbf24")
        except queue.Empty:
            pass
        self.root.after(150, self.poll_events)

    def toggle_fullscreen(self):
        current = bool(self.root.attributes("-fullscreen"))
        self.root.attributes("-fullscreen", not current)

    def exit_app(self):
        self.stop_receiver()
        self.root.destroy()

def main():
    if sys.platform != "win32":
        print("Remote Keyboard Receiver is a Windows application.")
        return
    root = tk.Tk()
    RemoteKeyboardApp(root)
    root.mainloop()

if __name__ == "__main__":
    main()
