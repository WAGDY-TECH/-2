# PDF Editor — Arabic / محرر PDF العربي

A full-featured Android PDF editor with first-class Arabic (RTL) support and
any font on the device.

## Features

- **Open any PDF** from device storage (Storage Access Framework) or via the
  system "Open with" action.
- **Arabic text support**: add and edit Arabic text with correct glyph
  joining, ligatures (lam-alef), and right-to-left layout. Mixed
  Arabic/Latin/digit lines are handled too.
- **All fonts**: bundled Arabic fonts (Amiri, Noto Naskh Arabic), every font
  preinstalled on the device (`/system/fonts`), plus import any TTF/OTF from
  storage.
- Two text-embedding modes:
  - *Stamp mode* (default): text is shaped by the platform text engine
    (HarfBuzz) and embedded as a high-resolution transparent image — perfect
    Arabic with literally any font.
  - *Vector mode*: real, selectable PDF text using an embedded subset of the
    chosen font (via PdfBox-Android `PDType0Font`) with an Arabic presentation
    -form reshaper.
- **Draw** freehand, **highlight** with translucent strokes, and **white-out**
  to cover unwanted content (replace existing text: white-out, then retype).
- **Insert images/signatures** anywhere on the page; drag to position.
- **Page tools**: rotate, delete, and reorder pages.
- **Undo**, pinch-zoom/pan, swipe between pages.
- **Export**: writes a new PDF keeping original vector content intact.
- Fully localized English + Arabic UI with RTL layout support.

## Build

```bash
./gradlew :app:assembleDebug
```

Requires JDK 17. Open the folder in Android Studio (Ladybug or newer) or run
the wrapper command above; the debug APK is generated under
`app/build/outputs/apk/debug/`.

## Tech

- Kotlin, Android View system, ViewPager2, coroutines
- Rendering: `android.graphics.pdf.PdfRenderer`
- Writing: [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) 2.0.27.0
- Arabic shaping: built-in presentation-forms reshaper
  (`pdf/ArabicReshaper.kt`) + visual bidi reordering (`pdf/RtlText.kt`)
- Coordinate mapping between rendered pages and PDF user space for all four
  page rotations (`pdf/PageTransform.kt`)

## Project layout

```
app/src/main/java/com/wagdytech/pdfeditor/
├── MainActivity.kt            document picker / open-with entry
├── PdfEditorApp.kt            application + pdfbox init
├── editor/
│   ├── EditorActivity.kt      editor screen, dialogs, save flow
│   ├── EditorState.kt         overlay models + per-page edits
│   ├── PdfDocumentSession.kt  PdfRenderer wrapper with bitmap cache
│   ├── PdfPageAdapter.kt      ViewPager2 pages
│   └── PdfPageView.kt         touch editing surface
├── fonts/FontRepository.kt    bundled / system / imported fonts
└── pdf/
    ├── ArabicReshaper.kt      Arabic joining + ligatures
    ├── RtlText.kt             visual reordering for mixed bidi text
    ├── PageTransform.kt       display ↔ PDF coordinate mapping
    └── PdfExporter.kt         export engine (pdfbox)
```

## Fonts license

Bundled fonts are under the SIL Open Font License 1.1 — see
`LICENSE-FONTS.txt`.
