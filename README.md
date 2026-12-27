# Cornell Ink — v0.1 (MVP)

Handwrite on a Cornell page on an Android tablet; get a Cornell-style Markdown note for Obsidian.
Built for the Lenovo Tab P12 and Idea Tab Pro with the Tab Pen Plus (or Precision Pen 2). Any Android 13+ tablet with a pen should work.

## Install on the tablet (easiest)

Every push to `main` is built on GitHub (**Actions** tab) and published under **Releases**.
On the tablet, open the repo's **Releases** page in the browser (sign in to GitHub, since the repo is private),
tap the newest `CornellInk-0.1.N.apk` under **Assets**, then **Install**. The first time, Android asks you to allow
installs from the browser. Later versions install over the old one and keep your notes.

## Build and install yourself (Linux Mint)

1. Install **Android Studio** (the official tarball, or `sudo snap install android-studio --classic`).
2. **File → Open** this folder. Studio downloads Gradle, the Android SDK 35 platform and the libraries on the first sync (needs internet once).
   If Studio offers to upgrade the Android Gradle Plugin, accepting is fine.
3. On the tablet: **Settings → About tablet → tap "Build number" 7 times**, then **Developer options → USB debugging** on.
4. Plug the tablet in by USB, accept the prompt on the tablet, pick it in Studio's device menu and press **Run ▶**.

From a terminal instead:

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # where Studio put the SDK
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the engine tests with `./gradlew test` (26 tests: layout, markers, cue linking, Markdown, export rule, undo, open page).

## First use

1. **Library → Settings → Output folder → Choose**: pick your Obsidian vault (or any folder). Exports go to `Cornell/` inside it.
2. **New note**, write, then **Convert to Markdown**.
3. The first time per language, the review screen asks to **Download** the handwriting model (about 20 MB, once). After that everything runs offline.
4. Fix any words in the review list (tap an alternative or retype), then **Export to vault**.
5. For the side-by-side look in Obsidian, copy `Cornell/cornell-ink.css` (written on first export, also in `obsidian/` here) into `<vault>/.obsidian/snippets/`, then enable it under **Settings → Appearance → CSS snippets**.

## Writing on the page

| You write | You get |
| --- | --- |
| Top band | Title, plus `#tags`. Typed fields under **Details** take priority. |
| Left column (cues) | `> [!cue] Cue text` callout title |
| Right column (notes) beside a cue | The callout body. Notes with no cue beside them continue the cue above, across pages too. |
| Notes above the first cue | A plain section right after the title |
| Bottom band | `## Summary` |
| A small drawn square at the start of a line | `- [ ]` task; tick inside it for `- [x]` |
| A dot or short dash at the start of a line | `- ` bullet |
| `1.` or `2)` | numbered list |
| A line you underline | `####` heading |
| Highlighter across a line | `==highlighted line==` |
| Anything taller than ~2.5 ruled lines | An SVG figure, embedded with `![[…svg]]` |
| Lasso → **Keep as drawing** | Forces strokes to export as a figure |

Write a list item's wrapped second line indented (to the right of the bullet) and it joins the item; flush-left starts a new paragraph.

In review, each notes block has a **Cue ▾** menu to attach it to a different cue (or none). Your corrections and cue choices survive every re-run, and re-recognition only touches lines that changed.

## The page

New notes use an open page: it fills the screen edge to edge and gets longer as you write, so there are no pages to add.
When the notes or cue column nears the end, the summary (with anything already written in it) moves down. **Top** and
**Summary** in the toolbar jump to either end. **Full page** hides the top toolbar and the system bars.

Notes made with v0.1 stay A4, with their pages.

## Pen and touch

- Pen writes; fingers pan and pinch-zoom (palm rejection). Turn palm rejection off in Settings to write with a finger.
- **Pen buttons:** hold the first button to erase, the second to lasso. Lenovo's own pen shortcuts can take over the buttons — check this first on each tablet; if they don't reach the app, use the toolbar or turn the shortcuts off in Lenovo's pen settings.
- Lasso: draw around strokes, then drag inside the dashed box to move them, or use the toolbar actions.

## Re-export rule

Each file stores a `ci_hash` of its body. If you edit the note in Obsidian, the next export does **not** overwrite it: it writes `<name> (new).md` and tells you. An unchanged note is not rewritten.

## Project layout

```
app/src/main/java/app/cornellink/
  core/        Pure Kotlin, no Android: model, layout analysis, cue linking,
               document builder, Markdown + SVG rendering, export rule, editor/undo
  data/        .cink storage (zip of JSON), settings, SAF export to the vault
  reco/        ML Kit Digital Ink Recognition (on-device)
  ui/          Compose screens + InkCanvasView (stylus input and rendering)
app/src/test/  Engine tests with synthetic handwriting
obsidian/      CSS snippet for the Cornell callout
```

Notes are stored as `<app files>/notes/<id>.cink` (zip: `meta.json` + `note.json` with ink, corrections and the recognition cache).

## Not in v0.1 (from the spec roadmap)

- v0.2: custom page and Markdown templates, colour meanings, live preview, partial-stroke eraser.
- v0.3: search, PDF of the handwritten pages, batch export.
- Ink is drawn with a plain Android View (unbuffered stylus input). Moving to Google's Jetpack Ink library for lower latency is a drop-in change to `InkCanvasView` if writing feels laggy.
