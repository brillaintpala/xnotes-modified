<p align="center">
  <img src="docs/assets/hero.png" width="100%" alt="Notepad — handwritten notes with a floating lesson video playing over them" />
</p>

<h1 align="center">Notepad</h1>

<p align="center">
  <strong>Write your notes. Watch your lessons. One app — no ads, no account, no tracking.</strong><br/>
  A handwriting-first Android notebook and PDF annotator with a built-in, ad-free
  <b>Study Tube</b> player, an <b>NVIDIA AI assistant</b>, and internet-free <b>Wi-Fi file share</b>.
</p>

<p align="center">
  <a href="https://github.com/brillaintpala/xnotes-modified/releases/latest">
    <img src="https://img.shields.io/github/v/release/brillaintpala/xnotes-modified?style=flat-square&label=Latest%20APK&color=2ea44f" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Package-com.zui.notes-blue?style=flat-square" alt="Package com.zui.notes" />
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/License-GPL--3.0%20(APK)-orange?style=flat-square" alt="GPL-3.0 (APK)" />
  <a href="https://brillaintpala.github.io/xnotes-modified/">
    <img src="https://img.shields.io/badge/Website-%20Live-8a2be2?style=flat-square&logo=github&logoColor=white" alt="Website" />
  </a>
</p>

<p align="center">
  <a href="https://github.com/brillaintpala/xnotes-modified/releases/download/v0.9.30-notepad-lite/Notepad-Lite-com.zui.notes.apk"><strong>⬇️ Download Notepad Lite</strong></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/brillaintpala/xnotes-modified/releases/download/v0.9.30-notepad-all-versions/Notepad-All-Versions-com.zui.notes.apk"><strong>⬇️ All Versions</strong></a>
  &nbsp;·&nbsp;
  <a href="https://brillaintpala.github.io/xnotes-modified/"><strong>🌐 Website &amp; Ad Kit</strong></a>
</p>

---

## ✨ Why Notepad?

Most study apps do one thing. Notepad does the whole desk:

| | |
|---|---|
| ✍️ **Write** | Low-latency pen, highlighter and calligraphy ink on notebooks, canvases and PDFs |
| 🎬 **Watch** | Study Tube: YouTube lectures with **no ads**, floating over your notes, playing with the screen off |
| 🤖 **Ask** | An NVIDIA AI assistant inside your notes, with a model picker and web search |
| 📥 **Keep** | Import from GitHub or the web, download any video as MP4, organise it all in a built-in explorer |
| 📶 **Share** | Send files phone-to-phone over Wi-Fi — no internet, no hotspot, no cloud |
| 🔒 **Private** | No account, no ads, no analytics — see [PRIVACY.md](PRIVACY.md) |

---

## ✍️ Notes that feel like paper

- **Low-latency pressure-sensitive ink** — pens, calligraphy, speed/taper strokes, highlighters, neon glow and disappearing ink, with full S Pen / stylus support (Samsung, Lenovo, OnePlus, Xiaomi, Redmi, Honor, Huawei).
- **Notebooks & infinite canvas** — structured paged notebooks or an endless OpenGL canvas (GLES 3.0).
- **PDF power tools** — hand-write on imported PDFs, highlight / underline / strike text, dark · invert · sepia reading modes (embedded photos stay true-colour), sharp vector PDF export, and widened margins for side notes.
- **Study tools** — peelable **Tape** to self-test, shape snapping, insert space anywhere on a page.
- **Rich typed notes** — Markdown, LaTeX math, tables and syntax-highlighted code blocks.
- **Synced audio recording** — record a lecture while you write, then replay your ink in sync with the audio.
- **Find in document** — a find bar floating over the note tints every match, steps between them and counts where you stand; it searches the words inside imported PDFs too.
- **Split screen** — tap **＋** inside any note and open a second note, PDF or canvas side-by-side with a draggable divider.
- **In-app camera** — capture pages on Open Camera's capture path: preview, tap-to-focus, flash and shutter without leaving the app.
- **A real file explorer** — browse app and shared storage in-app; import, export, share, rename; multiple app icons and themes.

<p align="center">
  <img src="docs/screenshots/editor.png" width="49%" alt="Annotating a PDF in dark mode with inverted pages" />
  <img src="docs/screenshots/explorer.png" width="49%" alt="The built-in file explorer in gallery view" />
</p>

---

## 🎬 Study Tube — YouTube, minus the noise

Triple-tap **Notepad** in the top-right corner of the home screen to open the secret menu → **Study Tube**.

- **Airtight Study Gate** — Study Tube is off until you add an NVIDIA API key and NVIDIA confirms it. With no key, or a key NVIDIA refuses, **nothing plays**. Every video you tap is judged a lesson or a distraction; distractions are blocked. The key check is honest: a model your account cannot use is never mistaken for a bad key.
- **No adverts, no account** — searches and videos go straight to YouTube with no login and no cookies, read natively inside the app.
- **A player built for studying** — quality and soundtrack choice, `0.5x`–`2.0x` speed, translated subtitles and spoken dubbing, Fit/Fill/Zoom, Loop, Lock, sponsor skipping, a sleep timer and **A–B repeat** to drill one part of a lesson.
- **Floats over your notes** — a small window keeps playing while you write, in the background, and with the screen off.
- **Continue watching** — your begun videos with how far each got; one tap carries on from there.
- **Download any video** — the best picture and best sound are fetched apart and joined by FFmpeg into a real **MP4** up to 1080p (the yt-dlp way), or the soundtrack alone. Everything lands in **Downloads/Xnotes**.
- **Built-in local player** — the device's own videos play in the same player, with the same controls and floating window.

## 🤖 NVIDIA AI assistant

- Chat inside your notes with **NVIDIA's models** — a picker with search, withdrawn models replaced automatically, models your account cannot use answered by stand-ins.
- Answers stream and are **kept when the connection breaks**; the chat stays above the keyboard.
- Bring pages, pictures and selected text into the conversation; optional web search via Tavily or your own SearXNG.

## 📥 Downloads, live

- **Every download shows itself live** in the Downloads section — PDFs, videos, MP4 joins, soundtracks — with what it is doing and its real progress, in a top-right pill and a foreground-service notification.
- **Cancel truly cancels**; a finished video can be **played straight from the list**; PDFs import into Notepad with one tap.
- **Deleting is destructive** — clearing the list deletes the downloaded files, videos included.

## 📶 Wi-Fi share — phone to phone, no internet

**Send:** file explorer → **＋** → **Wi-Fi share** → pick files → **Start share**. The phone shows an address (like `192.168.1.5:2121`) and a 4-digit password.
**Receive:** on the other phone (same Wi-Fi) → **Wi-Fi share** → **Receive files** → type the address and password → **Connect** → tap files to take them. They land in **Downloads/Xnotes**. Any FTP app can connect too. Nothing goes through a hotspot, the internet or any outside server, and five wrong passwords end a connection.

## 🔐 Import from everywhere

- **GitHub PDF Importer** — paste any repository (`owner/repo` or URL), browse it like on GitHub, tick PDFs or whole folders, download in parallel (optional access token stays in memory only).
- **Pull from Web** — an in-app browser opening every library on open-slum.org (Anna's Archive, Library Genesis, Z-Library, Sci-Hub, Randombook and more); external download servers allowed, distraction sites blocked.

---

## 📦 Install

1. Download the APK from [**Releases**](https://github.com/brillaintpala/xnotes-modified/releases/latest):
   - **Notepad Lite** — optimised, `arm64-v8a` + `armeabi-v7a` (almost every phone).
   - **All Versions** — universal APK for any device.
2. If an older build is installed, **uninstall it first** — every build is signed with a key of its own, so one does not install over another. Uninstalling deletes notes kept in *App storage*, so share copies of those out first.
3. Install on **Android 8.0+** (package `com.zui.notes`).

---

## 🛠 Build from source

Requires **JDK 17**, the **Android SDK** (compile/target 36) and **NDK `27.0.12077973`** + **CMake `3.22.1`** (only for the canvas).

```bash
git clone https://github.com/brillaintpala/xnotes-modified.git
cd xnotes-modified
./gradlew assembleRelease
```

Every push is built and tested by GitHub Actions (`.github/workflows/build-apk.yml`), which also publishes both APKs as releases.

---

## 📄 License & credits

- **Source code** — [MIT License](LICENSE), based on [xnotes](https://github.com/shardulvs/xnotes-android) by Shardul Vikram Singh.
- **The APK as a whole** is distributed under the **GPL-3.0**, because it contains [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) ([license](app/src/main/assets/licenses/newpipe-extractor.txt)); its source is this repository, at the tag the release names.
- The in-app camera ports capture logic from [Open Camera](https://sourceforge.net/p/opencamera/code/) by Mark Harman ([GPL-3.0](app/src/main/assets/licenses/opencamera.txt)).
- Further licences: `app/src/main/assets/licenses/` (base2tone, gemoji, material-color-utilities).
- Privacy: [PRIVACY.md](PRIVACY.md) — no account, no ads, no analytics, no tracking.
- Not affiliated with Google, YouTube or NVIDIA. Study Tube reads public YouTube content; the AI assistant runs on your own NVIDIA API key.

<p align="center"><i>Notes, lessons, and everything between — in one app.</i></p>
