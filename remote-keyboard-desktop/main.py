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

ULONG_PTR = ctypes.c_ulonglong if ctypes.sizeof(ctypes.c_void_p) == 8 else ctypes.c_ulong
class KEYBDINPUT(ctypes.Structure):
    _fields_ = [("wVk", ctypes.c_ushort), ("wScan", ctypes.c_ushort),
                ("dwFlags", ctypes.c_ulong), ("time", ctypes.c_ulong),
                ("dwExtraInfo", ULONG_PTR)]
class INPUT_UNION(ctypes.Union):
    # INPUT's union is sized by MOUSEINPUT (32 bytes on x64), not KEYBDINPUT.
    # Padding is essential: otherwise SendInput receives cbSize=32 instead of 40
    # on 64-bit Windows and rejects every key with ERROR_INVALID_PARAMETER.
    _fields_ = [
        ("ki", KEYBDINPUT),
        ("_padding", ctypes.c_byte * (32 if ctypes.sizeof(ctypes.c_void_p) == 8 else 24)),
    ]
class INPUT(ctypes.Structure):
    _anonymous_ = ("u",)
    _fields_ = [("type", ctypes.c_ulong), ("u", INPUT_UNION)]

def send_keyboard_input(vk=0, scan=0, flags=0):
    user32 = ctypes.windll.user32
    user32.SendInput.argtypes = (ctypes.c_uint, ctypes.POINTER(INPUT), ctypes.c_int)
    user32.SendInput.restype = ctypes.c_uint
    item = INPUT()
    item.type = 1
    item.ki = KEYBDINPUT(vk, scan, flags, 0, ULONG_PTR(0))
    sent = user32.SendInput(1, ctypes.byref(item), ctypes.sizeof(INPUT))
    if sent != 1:
        error = ctypes.get_last_error()
        raise OSError(error, f"SendInput failed (INPUT size={ctypes.sizeof(INPUT)}): {ctypes.FormatError(error).strip()}")

def press_key(name, down):
    key = str(name).upper().replace(" ", "")
    if key not in VK:
        raise ValueError("Unsupported key: " + key)
    if sys.platform != "win32":
        raise RuntimeError("Keyboard input is available only on Windows.")
    send_keyboard_input(vk=VK[key], flags=0 if down else 0x0002)

def tap_key(name):
    press_key(name, True)
    press_key(name, False)

def type_text(value):
    if sys.platform != "win32":
        raise RuntimeError("Text input is available only on Windows.")
    KEYEVENTF_UNICODE = 0x0004
    KEYEVENTF_KEYUP = 0x0002
    for char in str(value)[:4000]:
        code = ord(char)
        send_keyboard_input(scan=code, flags=KEYEVENTF_UNICODE)
        send_keyboard_input(scan=code, flags=KEYEVENTF_UNICODE | KEYEVENTF_KEYUP)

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
                    if isinstance(packet, dict) and packet.get("type") != "ping":
                        server.events.put(("command_received", str(packet.get("type", "unknown"))))
                        reply = {"type": "ack", "command": str(packet.get("type", "unknown"))}
                        self.wfile.write((json.dumps(reply) + "\n").encode("utf-8"))
                        self.wfile.flush()
                except Exception as exc:
                    # A failed key injection must not tear down the TCP session.
                    # Report the command error and keep listening for later commands.
                    try:
                        server.events.put(("command_error", str(exc)[:180]))
                        reply = {"type": "error", "message": str(exc)[:240]}
                        self.wfile.write((json.dumps(reply) + "\n").encode("utf-8"))
                        self.wfile.flush()
                    except OSError:
                        break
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
    # The user-selected password is intentionally fixed for this personal
    # hotspot-only prototype. Change it here if the user later requests it.
    REMOTE_PASSWORD = "roz"

    def __init__(self, root):
        self.root = root
        self.server = None
        self.server_thread = None
        self.events = queue.Queue()
        self.connected = False
        self.root.title(APP_NAME)
        self.root.geometry("560x230")
        self.root.minsize(480, 190)
        self.root.configure(bg="#101827")
        self.root.protocol("WM_DELETE_WINDOW", self.exit_app)

        tk.Label(
            root, text="REMOTE KEYBOARD",
            font=("Segoe UI", 22, "bold"), fg="white", bg="#101827"
        ).pack(pady=(28, 10))
        self.status = tk.Label(
            root, text="Starting Remote Keyboard...",
            font=("Segoe UI", 14, "bold"), fg="#34d399",
            bg="#101827", wraplength=500
        )
        self.status.pack(pady=8)
        self.connection = tk.Label(
            root, text="",
            font=("Segoe UI", 11), fg="#d7e2ef",
            bg="#101827", justify="center"
        )
        self.connection.pack(pady=8)
        tk.Label(
            root,
            text="Keep this app open. Close this window to stop the receiver.",
            font=("Segoe UI", 10), fg="#9fb0c4", bg="#101827"
        ).pack(pady=(8, 16))

        self.salt = secrets.token_bytes(16)
        self.derived_key = derive_key(self.REMOTE_PASSWORD, self.salt)
        self.save_password_config()
        self.root.after(250, self.start_receiver)
        self.root.after(150, self.poll_events)

    def save_password_config(self):
        data = {
            "version": 1,
            "salt": base64.b64encode(self.salt).decode("ascii"),
            "key": base64.b64encode(self.derived_key).decode("ascii"),
        }
        path = config_path()
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(data), encoding="utf-8")
        os.replace(temp, path)

    def speak_startup(self):
        # A short beep is immediate; Windows Speech synthesizer then says
        # the requested startup phrase without stealing keyboard focus.
        try:
            import winsound
            winsound.MessageBeep(winsound.MB_OK)
        except Exception:
            pass
        try:
            import subprocess
            script = (
                "Add-Type -AssemblyName System.Speech; "
                "$s = New-Object System.Speech.Synthesis.SpeechSynthesizer; "
                "$s.Speak('Start Remote Keyboard'); $s.Dispose()"
            )
            flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            subprocess.Popen(
                ["powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", script],
                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL, creationflags=flags
            )
        except Exception:
            pass

    def start_receiver(self):
        if self.server:
            return
        try:
            # Listen on all laptop network interfaces so a hotspot address
            # change does not prevent the phone from connecting.
            self.server = RemoteServer(("0.0.0.0", PORT), self.salt, self.derived_key, self.events)
            self.server_thread = threading.Thread(target=self.server.serve_forever, daemon=True)
            self.server_thread.start()
            ip = get_lan_ip()
            self.status.configure(text="Remote Keyboard started. Waiting for your phone.", fg="#34d399")
            self.connection.configure(
                text=f"Phone connection details: Laptop IP {ip} | Port {PORT}\n"
                     "Phone and laptop must use the same Wi-Fi or mobile hotspot.\n"
                     "Phone password: roz"
            )
            self.speak_startup()
        except OSError as exc:
            self.server = None
            self.status.configure(text="Remote Keyboard could not start.", fg="#f87171")
            self.connection.configure(text=str(exc))

    def poll_events(self):
        try:
            while True:
                event, detail = self.events.get_nowait()
                if event == "connected":
                    self.connected = True
                    self.status.configure(text="Phone connected. Live audio streaming is active.", fg="#34d399")
                elif event == "disconnected":
                    self.connected = False
                    self.status.configure(text="Phone disconnected. Waiting for reconnection.", fg="#fbbf24")
                elif event == "audio_unavailable":
                    self.status.configure(text="Phone connected, but laptop audio capture is unavailable.", fg="#fbbf24")
                elif event == "audio_error":
                    self.status.configure(text="Phone connected, but laptop audio capture failed.", fg="#fbbf24")
                elif event == "command_received":
                    self.status.configure(text="Laptop received command: " + str(detail), fg="#34d399")
                elif event == "command_error":
                    self.status.configure(text="Command failed: " + str(detail), fg="#f87171")
        except queue.Empty:
            pass
        self.root.after(200, self.poll_events)

    def exit_app(self):
        if self.server:
            try:
                self.server.shutdown()
                self.server.server_close()
            except Exception:
                pass
            self.server = None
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
