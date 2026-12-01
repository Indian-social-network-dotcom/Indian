# Uran Editor Phase 2

## Implemented in this branch

- Simple mode keeps the existing single-video upload and trim path.
- Advanced mode supports multiple MP4/WebM clips, per-clip start/end trimming, move up/down ordering, midpoint split, and removal.
- Advanced mode can add a background audio file (20 MB limit) and adjust its mix volume.
- Advanced mode supports a text overlay, basic visual filters, fade-to-black transitions, and playback speed controls.
- Advanced export records a WebM video in the browser, then passes that file through the existing Cloudinary upload and Firestore save path.
- Native form controls and explicit labels are used for keyboard and screen-reader access.
- Final exported file is limited to 50 MB and 180 seconds.

## Cloudinary video moderation integration (prepared, disabled until account setup)

The branch now includes a signed Cloudinary webhook route in the existing Cloudflare Worker:
`/uran-moderation-webhook`.

When enabled, the unsigned browser upload uses the existing `indian_social_upload` preset. Because Cloudinary restricts parameters in unsigned browser uploads, moderation and notification settings must be configured in that upload preset itself (not appended from JavaScript). Set the preset's moderation add-on to `aws_rek_video` and its notification URL to the Worker endpoint below. The Firestore upload record is marked `pending`; the Uran feed hides pending and rejected records. The webhook verifies Cloudinary's SHA-1 signature, then updates the matching `uranShorts` record to `approved` or `rejected`.

It is deliberately OFF by default: `window.__URAN_VIDEO_MODERATION_ENABLED` must be set to `true` only after the add-on and webhook secret are configured. Before enabling:
1. Register Cloudinary's Amazon Rekognition Video Moderation add-on in the Cloudinary Console.
2. In the `indian_social_upload` unsigned upload preset, configure the `aws_rek_video` moderation add-on and set the notification URL to `https://indian-message-push.sadrealam892075.workers.dev/uran-moderation-webhook`.
3. Add the Cloudinary API secret to Cloudflare Worker secrets as `CLOUDINARY_API_SECRET`. Do not put it in GitHub or `index.html`.
4. Deploy the updated `indian-message-push` Worker source.
5. Ask Cloudinary Support to block delivery of assets while moderation is pending; Cloudinary documents that pending assets are deliverable by default unless delivery blocking is arranged.
6. Set `window.__URAN_VIDEO_MODERATION_ENABLED = true` in the site only after those steps succeed.

## Copyright handling (manual for now)

Automatic music fingerprint scanning is intentionally not included in this phase. The site owner will review uploaded Uran videos manually and respond to any copyright complaint. This is not a guarantee against claims or legal notices; keep a process for reviewing complaints and removing content when appropriate.

## Important service dependencies not enabled by this code

### Adult / explicit video moderation

Cloudinary documents an Amazon Rekognition Video Moderation add-on that can be requested with `moderation=aws_rek_video`. The add-on must first be registered in the Cloudinary account. Cloudinary says moderation is asynchronous and the initial response can be pending; it also notes that pending assets are deliverable by default unless delivery blocking is arranged with Cloudinary support.

Therefore this frontend must not treat an upload response as approved, and must not publish a pending asset as if moderation had passed. A trusted webhook/backend is needed to receive the final moderation result and update the Firestore record before the video becomes visible.

Official docs:
- https://cloudinary.com/documentation/aws_rekognition_video_moderation_addon
- https://cloudinary.com/documentation/client_side_uploading
- https://cloudinary.com/documentation/notifications
- https://cloudinary.com/documentation/signatures
- https://cloudinary.com/documentation/moderate_assets

### Child safety

Adult-content moderation is not a guarantee of detecting or handling child sexual exploitation material. A dedicated child-safety response process and provider/policy integration must be selected and configured before claiming this check is active.

### Copyright fingerprinting

Cloudinary's video moderation add-ons do not provide music/video copyright fingerprint matching. A separate licensed fingerprinting provider and server-side API credentials are required. No copyright scan is claimed by this branch.

## Test limitations

- GitHub Actions syntax checks and Firestore emulator tests do not replace browser testing.
- Browser support for MediaRecorder/WebM, audio mixing, performance, output size, NVDA, and TalkBack still requires end-to-end testing.
- Advanced export runs locally in the browser and may be memory-intensive on lower-powered phones.
