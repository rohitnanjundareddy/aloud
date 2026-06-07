# Building & viewing without Android Studio

Android Studio is just a heavy IDE. The APK itself only needs the Android SDK +
JDK + Gradle — and you can offload all of that to the cloud.

## Option A — Cloud build (lightest; nothing heavy on your laptop)

1. Create a GitHub repo and push this project:
   ```bash
   git init && git add . && git commit -m "FreeTTS Android"
   git branch -M main
   git remote add origin https://github.com/<you>/freetts-android.git
   git push -u origin main
   ```
2. The included workflow (`.github/workflows/build.yml`) runs automatically. Open the
   repo's **Actions** tab → latest run → download the **freetts-debug-apk** artifact.
   (No push? Click *Run workflow* manually.)
3. You now have `app-debug.apk`. To view it:
   - **On your phone:** copy the APK over (USB, Drive, email), tap it, allow
     "install from unknown sources". Real device, full speed, free.
   - **In a browser:** sign up at <https://appetize.io>, upload the APK, get an
     instant in-browser emulator (~100 free minutes/month). Good enough to click
     through the UI. BrowserStack App Live and now.gg are alternatives.

> Browser emulators run an **APK you upload** — they don't compile source. That's
> why step 2 (cloud build) comes first.

## Option B — Lighter local build (no Studio GUI)

If you'd rather build locally but skip the ~8 GB IDE:

1. Install **JDK 17** (Temurin) and the Android **command-line tools** only
   (~1–2 GB total, vs Android Studio's ~8 GB+): <https://developer.android.com/studio#command-line-tools-only>
2. Set `ANDROID_HOME`, then accept licenses and install packages:
   ```bash
   sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"
   yes | sdkmanager --licenses
   ```
3. Build:
   ```bash
   gradle wrapper --gradle-version 8.9   # first time only
   ./gradlew assembleDebug
   ```
   APK lands in `app/build/outputs/apk/debug/`. Edit code in **VS Code** (Kotlin
   extension) — far lighter than Studio.

## Notes

- The build needs internet to fetch dependencies from Google Maven + Maven Central.
- Whichever way you view it, the app still needs your **Piper server reachable** at
  the Server URL you set in-app. An Appetize browser emulator can't reach
  `10.0.2.2` or your LAN — expose the server publicly (e.g. an `ngrok`/`cloudflared`
  tunnel) and point the app at that URL. A real phone on the same Wi-Fi can use the
  server's LAN IP directly.
