# Uran Editor Phase 2

## Implemented in this branch

- Simple mode keeps the existing single-video upload and trim path.
- Advanced mode supports multiple MP4/WebM clips, per-clip start/end trimming, move up/down ordering, midpoint split, and removal.
- Advanced mode can add a background audio file (20 MB limit) and adjust its mix volume.
- Advanced mode supports a text overlay, basic visual filters, fade-to-black transitions, and playback speed controls.
- Advanced export records a WebM video in the browser, then passes that file through the existing Cloudinary upload and Firestore save path.
- Native form controls and explicit labels are used for keyboard and screen-reader access.
- Final exported file is limited to 50 MB and 180 seconds.

## Important service dependencies not enabled by this code

### Adult / explicit video moderation

Cloudinary documents an Amazon Rekognition Video Moderation add-on that can be requested with `moderation=aws_rek_video`. The add-on must first be registered in the Cloudinary account. Cloudinary says moderation is asynchronous and the initial response can be pending; it also notes that pending assets are deliverable by default unless delivery blocking is arranged with Cloudinary support.

Therefore this frontend must not treat an upload response as approved, and must not publish a pending asset as if moderation had passed. A trusted webhook/backend is needed to receive the final moderation result and update the Firestore record before the video becomes visible.

Official docs:
- https://cloudinary.com/documentation/aws_rekognition_video_moderation_addon
- https://cloudinary.com/documentation/moderate_assets

### Child safety

Adult-content moderation is not a guarantee of detecting or handling child sexual exploitation material. A dedicated child-safety response process and provider/policy integration must be selected and configured before claiming this check is active.

### Copyright fingerprinting

Cloudinary's video moderation add-ons do not provide music/video copyright fingerprint matching. A separate licensed fingerprinting provider and server-side API credentials are required. No copyright scan is claimed by this branch.

## Test limitations

- GitHub Actions syntax checks and Firestore emulator tests do not replace browser testing.
- Browser support for MediaRecorder/WebM, audio mixing, performance, output size, NVDA, and TalkBack still requires end-to-end testing.
- Advanced export runs locally in the browser and may be memory-intensive on lower-powered phones.
