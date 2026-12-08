# MediaGrab

Paste a link → pick an output format → download. Native Android (Kotlin + Jetpack Compose) media
downloader that also converts what it grabs (e.g. **mp4 → animated GIF**) and can keep a floating
bubble on screen pointing at whatever is currently playing.

```
Home ─────────────► paste • find media • choose format • Download
Downloads ────────► live progress, pause / resume / retry / open
Settings ─────────► network, GIF defaults, bubble, notification access
```

## Requirements

* JDK 21 (a full JDK — the Gradle Android plugin needs `javac`)
* Android SDK: platform **36**, build-tools **36.x**, platform-tools
* `local.properties` with `sdk.dir=/path/to/Android/Sdk`

## Build

```bash
./gradlew :app:testDebugUnitTest     # 117 JVM unit tests
./gradlew :app:assembleDebug         # -> app/build/outputs/apk/debug/app-debug.apk
```

Optional native FFmpeg build (adds ~30 MB, unlocks MP3/WebM targets):

```bash
./gradlew :app:assembleDebug -PwithFfmpeg=true
```

## How it works

### 1. Resolving a link (`data/extract`)

1. **Site extractors** — a handful of providers are handled by code that talks to their own
   endpoints instead of guessing at markup, because the markup never contains the file:

   | Site | How | Sound |
   | --- | --- | --- |
   | Facebook reels/`/share/` | reel page `browser_native_hd_url` / `_sd_url`, falling back to the legacy `video/embed` `hd_src`/`sd_src`; tries desktop → crawler → mobile agents because the document changes per agent | in the file |
   | Reddit | `/comments/<id>.json` → `secure_media.reddit_video.fallback_url` | **separate track**, muxed locally (below) |
   | Instagram | `i.instagram.com/api/v1/oembed/` → `media_id` → `api/v1/media/<id>/info/` → `video_versions` | in the file |
   | YouTube | not extracted — it requires a BotGuard `poToken`; ask for a direct link instead | — |

   Instagram, private Facebook videos and most Reddit posts only answer a *signed-in* session.
   Paste a Netscape `cookies.txt` in **Settings → Site logins**; it is parsed into an in-memory
   cookie jar shared by the extractors and the downloader, and never leaves the device.
2. **HTTP probe** — a `HEAD` request checks `Content-Type`, `Content-Length` and `Accept-Ranges`.
   A direct `.mp4`/`.mp3`/`.jpg` link short-circuits everything else. If the site rejects `HEAD`
   (400/403/405 — Facebook does) it retries with a one-byte `Range` GET.
2. **HLS** — `.m3u8` masters are expanded into variants (`1080p`, `720p`, …); media playlists are
   downloaded by concatenating segments. AES-128 encrypted streams are rejected with a clear
   message rather than producing a corrupt file.
3. **Page scraping** — otherwise the HTML is parsed with Jsoup for `<video>`, `<source>`,
   `<audio>`, OpenGraph/Twitter tags, JSON-LD `contentUrl`, media anchors and URLs hidden in
   inline scripts. If the mobile-UA pass finds nothing the page is re-fetched with a desktop UA
   (Instagram/Facebook only publish media tags to desktop agents).
4. **Ranking** — candidates are scored by kind, resolution, size and origin; sprites, tracking
   pixels and ad hosts are dropped. The best candidate is preselected, the rest stay pickable.
5. **Validation** — every candidate is probe-checked and anything answering `text/html`/JSON is
   thrown away, so a page's *embed* URL (YouTube publishes `og:video:type=text/html`) never
   becomes a "download". The downloaded bytes are sniffed as well (mp4/webm/gif/jpeg magic
   numbers), so a web page can never reach a decoder — you get a sentence, not
   `setDataSource failed: status = 0x80000000`.

### 2. Downloading (`data/download`)

* OkHttp streaming with `Range` resume — paused/failed transfers continue from the byte already
  on disk.
* **DASH merging** — when a site hands out video and audio separately (Reddit), the audio track
  is fetched too and the pair is muxed into one MP4 by copying samples through `MediaMuxer`, with
  no re-encoding. If the merge fails the silent video is kept and the reason is logged, never a
  half-written file.
* Two-phase MediaStore commit (`IS_PENDING=1` → copy → `0`) so nothing half-written shows up in
  the gallery. API 26–28 falls back to the public directory + media scanner.
* `WorkManager` `CoroutineWorker` running as a foreground `dataSync` job, with exponential backoff
  and optional Wi-Fi-only constraint.

### 3. Converting (`data/convert`)

| Target | Engine |
| --- | --- |
| **Animated GIF** | `MediaMetadataRetriever` frames → hand-written `GifEncoder` |
| MP4 (1080/720/480), M4A | Media3 `Transformer` (trim, downscale, strip video) |
| WAV | `MediaExtractor` + `MediaCodec` → 16-bit PCM writer |
| JPG / PNG / WEBP | `Bitmap.compress` |
| MP3 / WebM | only in the `-PwithFfmpeg=true` build |

The GIF encoder is pure Kotlin: median-cut palette (built from three sample frames so colour does
not drift mid-clip), optional ordered dithering, LSB-first variable-width LZW with 255-byte
sub-blocks, GIF89a container with a NETSCAPE loop block. It is verified two ways in unit tests —
by a spec-following decoder written in the test, and by the **JDK's own `ImageIO` decoder**.

### 4. The overlay (`overlay`)

* **In-app** (default, no permissions): a mini-player strip shows the resolved media and offers
  "Use".
* **Cross-app** (opt-in): `SYSTEM_ALERT_WINDOW` bubble + `MediaSessionManager` (notification
  access) to show what other apps are playing. MediaSession metadata never exposes a stream URL,
  so the bubble links back into MediaGrab instead of pretending it can extract it.
* **Screen recording** (last resort): `MediaProjection` + `MediaRecorder` saves an MP4. DRM
  surfaces record as a black rectangle — that is the DRM, not a bug.

## Debug event log (debug builds only)

Every interesting step is emitted as a structured event: mirrored to logcat always, and POSTed as
NDJSON to a tiny local server when an endpoint is configured.

```bash
python3 tools/event-server.py --host 0.0.0.0 --port 8787   # prints http://<lan-ip>:8787/
adb logcat -s MediaGrab                                     # works with no server at all
```

* The endpoint is editable at runtime in **Settings → Developer · event log**, so a DHCP lease
  change costs one text field, not a rebuild. Default comes from
  `-PdebugLogUrl=…` (falling back to `http://192.168.18.81:8787`).
* A slow or dead server degrades to logcat: events are batched (≤25 per POST, 512 queued,
  oldest dropped) on a background scope, and posting failures are swallowed.
* URLs are redacted in-process — scheme/host/path only, query and fragment stripped — before
  anything leaves the device. Release builds get `Telemetry.disabled()`, so no socket is opened.

See [`tools/README.md`](tools/README.md) for endpoints, the event catalogue and LAN
troubleshooting.

## Project layout

```
app/src/main/java/dev/mediagrab/
├── AppContainer.kt          manual DI (no Hilt)
├── MediaGrabApp.kt          application + lifecycle → overlay
├── MainActivity.kt          Compose host, share/view intents, capture consent
├── data/
│   ├── model/               MediaCandidate, MediaResolution, ResolveOutcome
│   ├── extract/             probe, HTML scraper, m3u8 parser, ranker, resolver
│   ├── download/            HttpDownloader, HlsDownloader, MediaStorePublisher,
│   │                        DownloadEngine, DownloadRepository
│   ├── convert/             TargetFormat, FormatCatalog, GifEncoder, converters
│   ├── local/               Room entity / DAO / database
│   └── prefs/               DataStore settings
├── work/                    DownloadWorker + notifications
├── overlay/                 bubble service, MediaSession listener, screen recorder
└── ui/                      theme, root scaffold, home / downloads / settings
```

## Permissions

| Permission | Why |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | fetching pages and files |
| `POST_NOTIFICATIONS` | progress + completion notifications (asked on first launch) |
| `FOREGROUND_SERVICE(_DATA_SYNC)` | downloads survive leaving the app |
| `SYSTEM_ALERT_WINDOW` | opt-in cross-app bubble only |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | opt-in screen recording only |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion=28`) | legacy MediaStore access |

Permissions are requested **in context** (when the feature is switched on), never at launch.

## What it deliberately does not do

* **No DRM circumvention** and no paywall/login bypass. Encrypted HLS is reported, not cracked.
* No JavaScript execution — pages that render their player client-side need the link to the real
  media file, or the screen-recording fallback.
* No scraping of services whose terms forbid it; MediaGrab is a generic "find the file behind this
  URL" tool.

## Tests

`./gradlew :app:testDebugUnitTest` — URL normalisation, mime mapping, filename sanitising,
formatting, HTML extraction (incl. `og:video:type=text/html` embed pages), m3u8 parsing
(incl. quoted-attribute commas), candidate ranking, resolver orchestration against MockWebServer
(HEAD rejection fallback, desktop-UA retry, HTML masquerading as media), HTTP download
(200/206/302/403/500, resume, custom headers), byte sniffing, format catalogue, the GIF encoder,
and the debug telemetry layer (JSON escaping, URL redaction, NDJSON batching).
