# Remote Keyboard — Windows Receiver

This is the first Windows desktop milestone for the personal Remote Keyboard project.

## Current milestone
- Full-screen, keyboard-accessible receiver window.
- Set/update a connection password.
- Stores only a PBKDF2-HMAC-SHA256 derived key and random salt in the user's Local AppData folder.
- Starts a TCP receiver on port 45871, intended for the phone and laptop on the same mobile hotspot.
- Uses a challenge-response HMAC authentication handshake; the raw password is not sent over the local network.
- Accepts authenticated key, key-combination and Unicode text packets.
- Exit shuts down the receiver.

## Not yet included
The Android app does not exist yet. The matching Android client will be built later after the user finishes specifying its keyboard and gesture controls. Live laptop audio/NVDA audio streaming is a later milestone and is not claimed to work in this first build.

## Build
GitHub Actions workflow: `.github/workflows/build-remote-keyboard-windows.yml`

The executable is published as a workflow artifact for testing.
