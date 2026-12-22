<h1 align="center">Notepad (Lite)</h1>

<p align="center">
  <strong>A fast, handwriting-first Android notebook, PDF annotator, and study companion (<code>com.zui.notes</code>)</strong>
</p>

<p align="center">
  <a href="https://github.com/brillaintpala/xnotes-modified/releases">
    <img src="https://img.shields.io/github/v/release/brillaintpala/xnotes-android?style=flat-square&label=Latest%20APK&color=2ea44f" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Package-com.zui.notes-blue?style=flat-square" alt="Package com.zui.notes" />
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-orange?style=flat-square" alt="MIT License" />
  </a>
</p>

<p align="center">
  <a href="https://github.com/brillaintpala/xnotes-modified/releases"><strong>⬇️ Download Notepad Lite APK</strong></a>
</p>

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/editor.png" width="90%" alt="Notepad editor with a PDF open in dark mode, annotated by hand with highlights and notes" />
  <br />
  <em>Annotating a PDF in dark mode with inverted pages</em>
</p>

<p align="center">
  <img src="docs/screenshots/explorer.png" width="90%" alt="Notepad file explorer in gallery view showing imported PDFs and notebooks" />
  <br />
  <em>Browsing imported PDFs and notebooks in the file explorer</em>
</p>

---

## Quick Demo & Custom Features

### 1. Hidden PDF Importer (Triple-Tap `Notepad`)
1. On the Home screen, tap **`Notepad`** in the **top-right corner** (or sidebar header) **3 times consecutively**.
2. The **PDF Importer** opens with four tabs:
   - **GitHub**: Enter any public or private repository (`owner/repo` or full URL) + optional **PAN / Personal Access Token**, or tap the one-click **`IIT-JEE-Materials`** preset. Browse folders just like on GitHub, use **Quick search**, check specific PDFs or entire folders, and download them in parallel.
   - **Pull from Web**: Built-in restricted browser locked to **`https://annas-archive.is/`** (blocks distracting external sites while allowing all download domains/CDNs to download automatically).
   - **Study Tube**: Search YouTube for videos, playlists, and channels, with no account and no adverts. The AI **Study Gate** looks at every video you tap and plays only lessons (without an NVIDIA API key in the AI settings, videos play unchecked).
   - **Downloads**: Track parallel background downloads, **rename** files after download, delete, or **Import to Notepad** individually or all at once.
3. A Study Tube video keeps playing in a **small window over your notes**, in the background, and with the screen off. The player has quality and soundtrack choice, `0.5x`–`2.0x` speed, translated subtitles and spoken dubbing, Fit/Fill/Zoom, Loop, Lock, and sponsor skipping.

### 2. Background Parallel Downloads + Top-Right Progress Pill
- Up to **4 parallel downloads** run via an Android foreground service, so downloads keep going even if you switch apps or lock your screen.
- A live **progress pill** in the top-right corner shows active download count & percentage, then switches to **`Done (N)`** when finished. Tap it anytime to rename or import your files.

### 3. One-Tap Split Screen (`+` Button)
- Inside any **Note** or **Infinite Canvas**, tap the **`+`** button on the right end of the toolbar.
- Search and select any other note, PDF, or canvas to open **two documents side-by-side** with a draggable split divider.

---

## Notepad Lite Performance Optimizations

- **R8 Minified & Resource-Shrunk Release Build**: Stripped unused code and resources for faster startup and lower RAM usage.
- **ART Baseline Profiles Enabled**: Pre-compiles hot Compose and UI paths on install for smooth 60fps scrolling and low-latency ink.
- **Device-Only Native Libraries**: Keeps `arm64-v8a` and `armeabi-v7a` while dropping `x86_64` emulator bloat.
- **Zero Clutter**: Removed About/Support pages for a clean, distraction-free workspace.

---

## Core Features

- **Low-latency pressure-sensitive ink**: pens, calligraphy, speed/taper strokes, highlighters, neon glow, and disappearing ink.
- **Study tools**: peelable **Tape** for self-testing, shape snapping, insert space anywhere on a page, and widen PDF margins for side notes.
- **Notebooks & Infinite Canvas**: structured paged notebooks or endless OpenGL canvas.
- **PDF power tools**: text highlight/underline/strikethrough, dark/invert/sepia colour filters (keeping embedded photos true-colour), and sharp vector PDF export.
- **Rich typed notes**: Markdown, LaTeX math equations, tables, and syntax-highlighted code blocks.
- **Synced Audio Recording**: record lectures while writing and replay ink in sync with audio.
- **Stylus Support**: Samsung S Pen, Lenovo Tab Pen Plus, OnePlus Stylo, Xiaomi Focus Pen Pro, Redmi Smart Pen, Honor Magic-Pencil, and Huawei M-Pencil.

---

## Install

1. Go to **[Releases](https://github.com/brillaintpala/xnotes-modified/releases)**.
2. Download **`Notepad-Lite-com.zui.notes.apk`**.
3. If an older version is installed, uninstall it first: every build is signed with a key of its own, so one does not install over another. Uninstalling deletes the notes kept in **App storage**, so share copies of those to another app before you do.
4. Install on Android 8.0+ (package ID: `com.zui.notes`).

---

## Build from Source

Requires **JDK 17**, **Android NDK `27.0.12077973`**, and **CMake `3.22.1`**.

```bash
git clone https://github.com/brillaintpala/xnotes-android.git
cd xnotes-android
./gradlew assembleRelease
```

---

## License

Released under the [MIT License](LICENSE).

Study Tube is built on [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), which is licensed under the [GPL-3.0](app/src/main/assets/licenses/newpipe-extractor.txt), so an APK that contains it is distributed under the GPL-3.0 as a whole.

The in-app camera ports capture logic from [Open Camera](https://sourceforge.net/p/opencamera/code/) (Mark Harman), also under the [GPL-3.0](app/src/main/assets/licenses/opencamera.txt).
