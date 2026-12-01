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

## AudD music fingerprinting integration (prepared; requires API token)

The Uran upload flow now creates a Firestore record with `copyrightStatus=pending`, then calls the authenticated Cloudflare Worker action `scanUranCopyright`. The Worker verifies the Firebase ID token, checks that the caller owns the video, reads the Cloudinary URL from Firestore (it does not trust a URL supplied by the browser), and queues an AudD Enterprise scan in the background.

The AudD API token is read only from the Cloudflare Worker secret `AUDD_API_TOKEN`; it is never placed in `index.html` or GitHub. The Enterprise endpoint accepts video URLs, returns recognized tracks with offsets, and counts one request per 12 seconds scanned. This implementation caps scanning at 15 chunks, matching the current 180-second Uran limit.

Results are stored in Firestore. The uploader's accessible Uran status message announces up to the first three recognized artist/title matches. The current public-feed filter is client-side only; until the separately postponed Firestore Rules update and Cloudinary private-delivery controls are implemented, a signed-in user who obtains a video URL may still access the underlying asset. Do not treat this UI filter as a complete security or rights-enforcement boundary.


- `no_match`: no known recording was identified; this is NOT proof that the video is copyright-free.
- `review_required`: one or more tracks were identified. The video stays hidden from the public Uran feed pending human review.
- `pending`: scan queued/running; the video stays hidden.
- `scan_failed` / `not_configured`: scan did not complete; the video stays hidden.

To activate:
1. Create an AudD account and obtain an API token from https://dashboard.audd.io/.
2. In Cloudflare, open the `indian-message-push` Worker, then Settings → Variables and Secrets.
3. Add a secret named `AUDD_API_TOKEN` and paste the token there. Never paste it into GitHub or chat.
4. Deploy the updated Worker from this branch after merging the PR.
5. Upload a test video with a known song and check the Firestore `copyrightStatus` and `copyrightMatches` fields.

AudD pricing currently lists 300 free trial requests where available for 14 days. The Enterprise endpoint counts one request per 12 seconds of audio. A full 180-second video can therefore use up to 15 requests. The listed Indie plan is USD $5/month for 1,000 requests, with extra requests charged at USD $5 per 1,000. Check the dashboard before enabling for all users.

Official docs:
- https://docs.audd.io/enterprise
- https://docs.audd.io/
- https://audd.io/pricing/

This detects recognized music recordings, not every kind of copyrighted video, visuals, samples, or unregistered content. A match is a review signal, not a legal finding; no match is not clearance.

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
