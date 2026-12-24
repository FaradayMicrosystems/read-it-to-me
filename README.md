# Read It To Me

An Android and Linux app that reads your documents aloud and gives you an MP3.

**Add a PDF, Markdown file, article link or text → hit Go → it starts reading within moments → save or share the MP3 when it's done.**

- **Natural voices (optional, offline):** a one-time ~350 MB download of the Kokoro AI voices, which sound far more human than the phone's built-in ones. British and American accents (Kokoro has no Australian voice); British Emma is the default once installed. Runs entirely on the phone.
- On Android you can use your phone's built-in voices instead, Australian English by default. On Linux the natural voices are the only ones
- Handles messy formatting: Markdown symbols, PDF line-wraps, headers and footers, and web page clutter are cleaned up before reading
- Plays while the rest is still being made, and remembers where you got up to
- Keeps going with the screen off, with a progress notification
- Built-in player with fine speed control (0.05× steps, 0.5×–3×), plus Save to any folder and Share

## Install on Android

Open this repo's **[Releases](../../releases)** page on your phone and tap the latest `.apk`.
Every update is pushed straight to `main` and published as a new release.

If there's no Australian voice: **Settings → Accessibility → Text-to-speech → Speech Services by Google ⚙ → Install voice data → English (Australia)**.

## Install on Linux

For 64-bit Intel/AMD computers. Download the `.AppImage` from **[Releases](../../releases)**, then:

```sh
chmod +x ReadItToMe-*.AppImage
./ReadItToMe-*.AppImage
```

The first time, it asks to download the voices (about 350 MB, once only; updates keep them). You can drop a document onto the window, and Ctrl+Enter is Go. Share copies the MP3 so you can paste it into an email, chat or folder.

It also works without a window: `./ReadItToMe-*.AppImage --make-mp3 report.pdf report.mp3`

Recordings and voices are kept in `~/.local/share/read-it-to-me`.

## How the two apps stay the same

- `shared/`: everything both apps do: screens, document reading, voices, player, bookmarks. Changes here reach both.
- `app/`: Android only (services, notifications, the phone's own voices).
- `desktop/`: Linux only (sound output, file windows, packaging), including small stand-ins for the few Android classes that `shared/` uses.

There's one version number, `baseVersion` in `app/build.gradle.kts`, and one release with both files. If either app fails its tests, neither is released.

## Building

GitHub Actions builds every push to `main`, tests the APK on an emulator and the AppImage on a virtual desktop, and only publishes a release if everything passes (see `.github/workflows/`). The build downloads the pinned sherpa-onnx library (hash-checked) on first run. Locally: Android Studio, or `gradle assembleRelease` with JDK 17 and the Android SDK/NDK. For Linux: `gradle :desktop:createDistributable`, then `desktop/packaging/appimage.sh`.

## Licences

App code © Faraday Microsystems. Bundled [LAME](app/src/main/cpp/lame/VENDORED.md) MP3 encoder: LGPL. [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx): Apache-2.0. Natural voices: [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M), Apache-2.0 (downloaded by the app, not bundled). [JLayer](https://github.com/umjammer/jlayer) MP3 decoder (Linux): LGPL.
