# FreeTTS — Android

Native Android client (Kotlin + Jetpack Compose) for the FreeTTS Piper server.
Paste text or pick a PDF / DOCX / TXT; it reads aloud line by line with the current
line highlighted, and keeps playing in the background with lock-screen controls.

## Architecture

```
Android app  ──HTTP──▶  FastAPI + Piper server
  Compose UI            /api/voices   list installed voices
  ExoPlayer queue       /api/extract  text|file -> sentence segments (images dropped)
  MediaSessionService   /api/tts      one segment -> WAV
```

The app does **no synthesis itself** — it sends text/files to the server and plays
the returned audio. It calls `POST /api/prepare` (which extracts + segments the
text, drops images, splits it into ~3000-char chunks, and returns a session id +
chunk count), then plays a queue of `GET /api/stream?id=…&chunk=i` URLs as ExoPlayer
`MediaItem`s. Each chunk streams as MP3 while the next prefetches, so a document of
any size streams continuously and resiliently (a dropped connection costs one chunk,
not the whole thing).

> Trade-off vs the older per-segment mode: streamed chunks mean no per-line
> highlighting or tap-to-jump. The `/api/tts` endpoint is still on the server if you
> want to switch back to the highlighted reading view.

| Concern | Where |
|---|---|
| HTTP + JSON | `Api.kt` (OkHttp + kotlinx-serialization) |
| State + playlist build | `TtsViewModel.kt` |
| Player host (background) | `PlaybackService.kt` (Media3 `MediaSessionService`) |
| UI + controller wiring | `MainActivity.kt` |

## Build & run

1. **Start the server** (from the FreeTTS backend) and make it reachable from the phone:
   ```bash
   uvicorn main:app --host 0.0.0.0 --port 8000
   ```
2. Open this folder in **Android Studio** (Giraffe+). Let it sync — the Gradle wrapper
   and SDK components download on first sync.
3. Run on a device or emulator.
4. **Sign up / sign in:** enter the Server URL, pick *Sign up* (first time) or
   *Sign in*, enter email + password, and submit. Your account is stored on the
   server; the returned token is saved so you stay signed in across restarts until
   it expires (7 days) or you tap *Sign out*. (If the server has
   `REQUIRE_EMAIL_VERIFICATION=true`, signup shows a code field to confirm first.)
5. Set **Server URL**:
   - Emulator → `http://10.0.2.2:8000` (default; maps to your dev machine)
   - Physical device → `http://<your-computer-LAN-IP>:8000`
   Tap the refresh icon to load voices.

> Cleartext HTTP is enabled for dev convenience (`usesCleartextTraffic="true"`).
> For a real deployment, put the server behind HTTPS and remove that flag.

## Toolchain (pinned)

AGP 8.5.2 · Kotlin 2.0.20 · Compose BOM 2024.09.02 · Media3 1.3.1 ·
compileSdk 34 · minSdk 24. If Android Studio nudges you to newer versions, accept —
nothing here depends on these exact builds.

## Notes / next steps

- **Speed** maps to Piper's `length_scale` (`length_scale = 1 / speed`); **volume**
  is applied client-side on the player for instant response.
- Tap any line in the reader to jump playback there.
- **Fully on-device (no server):** swap the `/api/tts` fetch for
  [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx), which runs Piper `.onnx`
  voices directly on Android. Bundle a voice in `assets/`, generate PCM locally, and
  feed it to ExoPlayer via a custom `MediaSource` (or write to a temp WAV). Removes
  the network dependency entirely.
- Persist Server URL / last voice with `SharedPreferences` or DataStore (kept in
  memory for now to stay lean).
