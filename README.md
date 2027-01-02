<p align="center">
  <img src="docs/screenshots/banner-1280x640.png" alt="Xscanner For Mobile — Android Wi-Fi scanner app for eSCL, AirScan and Mopria network printers, scan to PDF" width="100%">
</p>

<h1 align="center">Xscanner For Mobile</h1>

<p align="center">
  <strong>Free Android scanner app — scan from your network printer or phone camera to PDF.</strong><br>
  eSCL · AirScan · Mopria network scanner + camera document scanner: flatbed + ADF, edge detection, filters, multi-page PDF, editor, print and share. No account, no upload, no ads.
</p>

<p align="center">
  <a href="https://github.com/arybishal/XscannerForMobile/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/arybishal/XscannerForMobile?label=version&color=111113"></a>
  <img alt="Android 9 and above" src="https://img.shields.io/badge/Android-9%2B-111113">
  <img alt="Written in Kotlin" src="https://img.shields.io/badge/Kotlin-native-111113">
  <img alt="No ads, no account" src="https://img.shields.io/badge/ads-none%20%C2%B7%20account-none-111113">
  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-111113"></a>
  <a href="https://github.com/arybishal/XscannerForMobile/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/arybishal/XscannerForMobile/total?color=2563EB"></a>
</p>

<p align="center">
  <a href="https://github.com/arybishal/XscannerForMobile/releases/latest"><strong>⬇ Download the latest APK</strong></a> ·
  <a href="#features">Features</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#troubleshooting">Troubleshooting</a> ·
  <a href="#faq">FAQ</a>
</p>

---

**Xscanner For Mobile** turns your Android phone into a **wireless document scanner** for printers and all-in-one devices already on your Wi-Fi network. It speaks **eSCL** — the driverless scanning protocol behind **Apple AirScan** and **Mopria Scan** — so there is no PC, no USB cable, no vendor account and no cloud upload. Find the scanner, tap **Scan**, arrange the pages, and export a clean **multi-page PDF** (or JPEG/PNG) to share, print, or save to any folder.

It is built for real paperwork: contracts from the ADF feeder, ID cards on the flatbed glass, receipts, school forms and office documents — scanned on-device, stored on-device.

> **Honest status:** scanning is proven on an **HP Color LaserJet MFP M283fdw**. Any printer that exposes eSCL/AirScan *should* work — Canon, Brother, Epson, Fujitsu and others ship eSCL models — but other brands and firmware are **not yet hardware-tested**. Support depends on your model exposing eSCL. The app is distributed as a **GitHub APK** (not on Google Play yet), with a built-in updater.

## Table of contents

- [Screenshots](#screenshots)
- [Features](#features)
- [Camera scan](#camera-scan-new-in-v040)
- [How it works](#how-it-works)
- [Requirements](#requirements)
- [Quick start](#quick-start)
- [Scan settings and presets](#scan-settings-and-presets)
- [Page editor](#page-editor)
- [Export, share and print](#export-share-and-print)
- [History and saved scanners](#history-and-saved-scanners)
- [Privacy and security](#privacy-and-security)
- [Compatibility and honest limits](#compatibility-and-honest-limits)
- [Troubleshooting](#troubleshooting)
- [FAQ](#faq)
- [Build from source](#build-from-source)
- [Project structure](#project-structure)
- [Roadmap](#roadmap)
- [Changelog](#changelog)
- [Contributing](#contributing)
- [Author](#author)

## Screenshots

App previews rendered from the clean UI design (white/black, light theme shown; dark theme included in the app). Previews show the printer-scan screens; the v0.4.0 camera-scan screens (Add pages, Adjust corners, Filter & quality) follow the same design and are described under Features.

| Home — ready to scan | Scanner settings | Pages and editor |
|---|---|---|
| <img src="docs/screenshots/home.png" alt="Xscanner Android Wi-Fi scanner home screen showing connected HP network printer, flatbed 300 dpi A4 colour scan settings" width="260"> | <img src="docs/screenshots/scanner-settings.png" alt="Xscanner scan settings with flatbed and ADF feeder source, presets, page size, colour mode and 300 dpi resolution" width="260"> | <img src="docs/screenshots/pages-editor.png" alt="Xscanner multi-page document editor with page thumbnails, crop handles, adjust, rotate and export PDF" width="260"> |

| History | Settings |
|---|---|
| <img src="docs/screenshots/history.png" alt="Xscanner scan history with PDF documents, page count, file size and share" width="260"> | <img src="docs/screenshots/settings.png" alt="Xscanner settings with theme, Liquid Glass, saved scanners and manual IP connection" width="260"> |

## Features

### Find and connect to your scanner

- **Automatic discovery** of eSCL/AirScan scanners on your Wi-Fi (`_uscan._tcp` / `_uscans._tcp` via mDNS/NSD), reading the real resource path, port and scheme from the device — nothing hardcoded.
- **Manual connection** by IP address or hostname for scanners that do not advertise.
- **Saved scanners** with online/offline status, one-tap reconnect, and automatic re-matching when a scanner's IP address changes (matched by serial/name).
- **Plain-language status**: idle, busy, ADF empty/loaded, paper jam, cover open, asleep, warming up.
- **"No scanners found" help** with a troubleshooting checklist and Retry.

### Scan

- **Flatbed glass or ADF feeder**, with a clear source choice; ADF scans keep fetching pages until the feeder is empty, and pages already scanned are kept if a later page fails.
- **Capability-driven settings** — the app reads `ScannerCapabilities` and only offers options your scanner actually supports. If a device reports incomplete capabilities, the app says so instead of inventing options.
- **Colour, greyscale and black & white**; **150 / 200 / 300 / 600 dpi** (supported values only, 300 dpi default).
- **Page sizes**: A4, Letter, Legal, A5, ID card (85.6 × 54 mm) and full bed.
- **Presets**: Document, Photo, ID card, Receipt, Custom — last settings and preset are remembered.
- **Reliable jobs**: scanner-busy (HTTP 503) retries with backoff, refused settings (HTTP 409) get a clear message, and **Cancel works immediately**, releasing the scanner.
- **Crash-safe draft autosave** — an app crash or switch does not lose your document.

### Home tools grid (new in v0.5.0)

- **Search documents** filters your Recents live by name, tag or folder.
- **8 tools**: Smart Scan, Printer Scan, Import Images, **Import Files**
  (PDF pages rendered into the document, capped at 50 per file),
  **ID Cards** (front + back composed on one A4 page), **Extract Text**
  (on-device OCR, English + Nepali/Hindi), **PDF Tools** (compress/export
  quality with size estimate, extract a page, split into single-page
  PDFs, merge PDFs into the document) and **All** tools.
- **Recents** with page count, source and size, plus a big circular
  camera button above the bottom bar.

### Camera scan (v0.4.0, in-app camera in v0.5.0)

- **Scan with your phone camera** — no printer needed. Home → **Smart Scan** (or the big camera button), or Pages → **+** → Camera. A full-screen **in-app camera** (Camera2) with flash Off/Auto/On, **HD quality** toggle, tap-to-focus, **Single / Batch** modes, a mode strip (**Scan, Book, ID Cards, Sign, Smart Erase and Extract Text** — all functional), big shutter button, **Auto-capture** toggle (steady page edges trigger a cancellable countdown) and Import Images/Files shortcuts.
- **Automatic edge detection** finds the document and pre-fills **4 draggable corners**; drag any corner if it missed, and **perspective correction** straightens tilted paper into a flat page. Detection failure is never a dead end — manual corners always work.
- **11 filters** with live preview (camera filter screen and Pages editor): Original, **Enhanced** (default), **Magic / Magic Pro** (shadow flattening + contrast, Pro adds sharpening), **No Shadow**, **Lighten**, Grayscale, **B&W / B&W Pro** (adaptive threshold, Pro cleans speckles), Sepia and Invert. Last filter is remembered.
- **Book mode**: line the book spine up with the centre guide; one spread capture is split into left and right pages, each edge-detected and filtered.
- **Sign / Smart Erase modes**: capture or import a page, then place your signature (drawn once, saved on-device for reuse, drag + resize) or cover parts of the page with a white brush.
- **Quality settings**: Small / Balanced / High control the saved page resolution and PDF size; **page size** A4 / Letter / ID card. Last filter, quality and size are remembered.
- **Import from gallery**: pick up to 20 photos at once (system Photo Picker, no storage permission); each goes through the same corners + filter flow.
- **Mix sources**: camera, gallery and printer pages live in the **same document** — reorder, edit and export one PDF.
- **Camera permission, explained first**: the in-app camera asks for the CAMERA permission with a plain explanation; deny it and Xscanner falls back to your phone's camera app (the v0.4.0 flow) — never a dead end. Processing is entirely on-device, no upload, works offline.

### Edit pages

- Thumbnail strip: **add more pages** into the same document, **reorder, duplicate, rotate**, and **rescan one page** in place. Each thumbnail has a small **X badge** on its top-right corner to delete an unwanted page in one tap, with an **Undo** bar if you tapped by mistake.
- One-preview editor: **crop with drag handles, pinch zoom, brightness, contrast, straighten, resize, greyscale**, rotate and reset. The page image is never tinted by the UI theme.
- **Annotate**: **Sign** (signature pad, clear, saved for reuse, drag/resize on the page), **Draw** (pen colour/width), **Smart Erase** (cover brush), **Add text** (typed, drag, size/colour) and **Watermark** (diagonal text, opacity, this page or all pages). Marks preview first, flatten into the page on **Apply**, with Undo/Cancel before that.

### Extract Text — OCR (new in v0.7.0)

- **On-device text recognition** with Google ML Kit's **bundled** Latin and
  Devanagari models: **English**, **Nepali · Hindi**, or **Both** (merged)
  for mixed pages. No Play Services download, no account, works offline —
  the models ship inside the APK (universal arm64 + arm32, about
  21.9 MB vs 0.94 MB in v0.6.0) so OCR works fully offline.
- Sources: the **current document**, the **current page**, a **camera
  capture** (Extract Text camera mode) or a **gallery image**.
- The result is **editable text** with word/character count and page
  separators — correct any word and the correction is what every export
  uses. **Copy**, **Share**, **Save TXT** (Downloads or a folder you pick).
- **Searchable PDF**: our own PDF writer draws the scan picture with an
  invisible OCR text layer positioned over the printed words (including a
  generated ToUnicode map, so Devanagari searches/copies correctly).
- **Word .docx with real text**: editable paragraphs per page, with the
  page picture optionally included after the text. A pictures-only Word
  export is still available and labelled as such.
- Honest limits: printed text only (no handwriting), English +
  Nepali/Hindi scripts only, and accuracy depends on a flat, well-lit page.

### Export, share, print

- **PDF, JPEG and PNG** export; PDF page size follows the scan page size.
- **Compression choice** — Small / Balanced / High — with an **estimated file size** before you export.
- **Editable file name** with a date-based default.
- **Share** to any app, **open with** a viewer, **save to a chosen folder** (Storage Access Framework), and **print** through the Android print framework.
- **Long image**: all pages stitched into one tall JPEG/PNG to share or save.
- **Pages as images (PDF-to-images)**: save pages straight to the gallery (`Pictures/Xscanner`, MediaStore, no storage permission) or share them as images.
- **Word .docx**: editable OCR-text paragraphs (from Extract Text, corrections included, page picture optional), or a pictures-only Word file — both from our own OOXML writer, to share or save via the file picker.
- **Searchable PDF**: scan picture + invisible, searchable/copyable OCR text layer (English and Devanagari).

### App

- Clean professional UI in **light, dark and system** themes, subtle Liquid Glass on the navigation bar and dialogs (can be switched off).
- **History** with thumbnail, date, page count and size; rename, delete and share per document. **Organise**: folders (create/rename/delete, file documents, Unfiled), **tags** per document, filter by folder/tag, **sort** by date/name/size/pages, and search across name, tags and folder. Old history migrates safely (Unfiled, no tags).
- **In-app updater**: background check on open (never blocks, works offline), fixed-size update card with the feature list, in-app download with checksum/package/version verification (same package, higher versionCode and newer versionName — the installed version is read from Android at runtime, never hardcoded), then install.
- **Diagnostic log** you can copy or share when reporting a scanner problem.
- TalkBack labels, 48 dp touch targets, English UI, no ads, no account, no analytics.

## How it works

Xscanner implements the standard **eSCL (AirScan/Mopria) scan flow** directly on the phone:

1. **Discover** — mDNS/NSD finds `_uscan._tcp` / `_uscans._tcp` services and reads the `rs` resource path from the TXT record.
2. **Capabilities** — `GET ScannerCapabilities` builds the settings UI from what the device supports.
3. **Status** — `GET ScannerStatus` checks idle/busy/ADF/jam before starting.
4. **Job** — `POST ScanJobs` creates the job (HTTP 201 + `Location`); the job address is validated to stay on the selected scanner's host.
5. **Pages** — `GET {Location}/NextDocument` fetches each page until the scanner reports no more; `DELETE` cancels and releases the device.

Scanner responses are treated as untrusted input: hardened XML parsing (DOCTYPE/entities rejected), response size limits, and plain-HTTP/self-signed-certificate access scoped **only** to the scanner you selected on your local network — never globally.

## Requirements

| | |
|---|---|
| Phone | Android 9 (API 28) or newer |
| Network | Phone and printer/scanner on the **same Wi-Fi network** |
| Scanner | A printer/all-in-one that exposes **eSCL / AirScan / Mopria Scan** (most modern HP, Canon, Brother, Epson models) |
| Account | None |
| Internet | Not needed for scanning; only for update checks |

## Quick start

1. **Download** the latest `XscannerForMobile-vX.Y.Z.apk` from [Releases](https://github.com/arybishal/XscannerForMobile/releases/latest) and install it (allow install from your browser/files app if Android asks).
2. Put your phone and printer on the **same Wi-Fi** and wake the printer.
3. Open Xscanner — your scanner should appear automatically. If not, use **Settings → Add manually** with the printer's IP address.
4. Choose **Flatbed** or **ADF**, pick a preset, and tap **Scan**.
5. Arrange pages, then **Export PDF** — share it, print it, or save it to a folder.

Updates arrive inside the app: a card appears when a new GitHub release is available.

## Scan settings and presets

| Setting | Options |
|---|---|
| Source | Flatbed (glass) · ADF (feeder) |
| Preset | Document · Photo · ID card · Receipt · Custom |
| Page size | A4 · Letter · Legal · A5 · ID card · Full bed |
| Colour mode | Colour · Greyscale · Black & white |
| Resolution | 150 · 200 · 300 · 600 dpi (device-supported only) |
| Format | PDF · JPEG · PNG |

Only options reported by your scanner's capabilities are shown. Your last settings are remembered for the next scan.

## Page editor

Every document is a list of pages you fully control: add pages with **+**, drag to reorder, duplicate, rotate, or rescan a single page without redoing the document. Delete an unwanted page with the **X badge** on its thumbnail (or the editor's Delete button) — an **Undo** bar appears for a few seconds in case of a mistaken tap. The editor gives crop handles, pinch zoom, brightness/contrast, straighten, resize and greyscale on one preview — what you see is exactly what exports.

## Export, share and print

Export as a **multi-page PDF** (page size matches your scan size) or as JPEG/PNG images. Pick **Small / Balanced / High** compression with a live size estimate, name the file, then share, open, print, or save it to any folder via Android's file picker. Exports are also kept in History.

## History and saved scanners

History lists every export with thumbnail, date, page count and size — rename, share, open or delete each one. Saved scanners show online/offline state and reconnect in one tap; if your router gives the printer a new IP address, Xscanner re-matches it by serial/name instead of creating a duplicate.

## Privacy and security

- **On-device by default.** Scans are processed and stored on your phone. Nothing is uploaded anywhere; there is no account, no analytics and no ads.
- **Local network only.** The app talks to the scanner you selected on your Wi-Fi. Plain HTTP and self-signed certificates — common on printers — are allowed **only for that selected local scanner**, never for the internet.
- **Untrusted scanner input.** XML responses are parsed with DOCTYPE/entities rejected and size limits; scan-job addresses must stay on the same host.
- **Private storage.** Drafts and scans live in app-private storage, are excluded from Android backup/device transfer, temporary files are cleaned up, and sharing uses `FileProvider` (no `file://` URIs).
- **Minimal permissions.** Internet/local network, Wi-Fi state and multicast for discovery, and install-packages solely for the in-app updater. No storage, location or contacts permission; camera only for in-app scanning, with a camera-app fallback.

## Compatibility and honest limits

- ✅ **Proven:** HP Color LaserJet MFP M283fdw (flatbed + ADF, multi-page PDF) on a real phone.
- 🟡 **Camera scan (v0.6.0):** auto-capture, Book split and Sign/Smart Erase capture flows are new and static/synthetic-verified only; in-app Camera2 preview/capture is static-verified only; edge detection, perspective warp and filters are unit-tested on synthetic document images; real-camera phone testing is in progress. Busy backgrounds can fool edge detection more often than ML-based scanners — drag the corners to fix it.
- 🟡 **Expected, untested:** other eSCL/AirScan models from HP, Canon, Brother, Epson, Fujitsu and others. Firmware differences exist — if your model fails, send the diagnostic log via an issue.
- ❌ **Not in this version:** OCR scripts beyond Latin + Devanagari, handwriting recognition, WSD/WS-Scan, USB OTG, WIA/TWAIN (those are Windows driver models), TIFF, cloud backup. A scanner-sent multi-page PDF currently renders its first page only.
- 🟡 **OCR (v0.7.0):** ML Kit bundled models, unit-tested text assembly/searchable-PDF/Word output; real-page accuracy needs phone testing on English and Nepali/Hindi documents.
- 📦 **Distribution:** GitHub APK with in-app updates. Not on Google Play yet.

## Troubleshooting

**Scanner not found?**

- Phone and printer on the **same Wi-Fi** (not mobile data, not a guest network).
- Guest networks and **AP/client isolation** block device-to-device traffic — use the main network.
- Turn **VPN off** while scanning.
- Wake the printer from sleep and check it shows a Wi-Fi/IP address on its own screen.
- Still nothing? **Settings → Add manually** and enter the printer's IP address.

**Scan fails or stops?**

- **ADF empty / jam / cover open** — the app shows the reason in plain language; fix it on the printer and retry.
- **Scanner busy** — another job is running; Xscanner retries automatically for a short while.
- **Settings refused (409)** — try a lower DPI or a different source/size your model supports.
- Use **Cancel** to release a stuck job immediately.

More detail: [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md). Reporting a problem? Attach the in-app **diagnostic log** (Settings) to a [GitHub issue](https://github.com/arybishal/XscannerForMobile/issues) — it contains no document content.

## FAQ

**Is Xscanner a free Android scanner app?**
Yes. It is free, has no ads, no account and no watermark. Basic scanning and PDF export are fully free.

**Does it scan to PDF from a Wi-Fi printer without a computer?**
Yes. Your phone talks directly to the printer over Wi-Fi using eSCL/AirScan and builds the PDF on the phone.

**Which printers and scanners work?**
Any model that exposes eSCL / Apple AirScan / Mopria Scan — many modern HP, Canon, Brother and Epson all-in-ones. The HP Color LaserJet MFP M283fdw is hardware-proven; other models are expected to work but are not yet tested.

**Does it support ADF multi-page scanning?**
Yes. Load the feeder, choose ADF, and pages are fetched until the feeder is empty, then exported as one multi-page PDF. You can also add flatbed pages into the same document.

**Can I scan an ID card?**
Yes — there is an ID-card page size (85.6 × 54 mm) and an ID card preset.

**Are my documents uploaded to a server?**
No. Scanning, editing and PDF creation happen on your phone. The only network traffic is to your scanner on your local Wi-Fi, plus optional update checks to GitHub.

**Why is it not on Google Play?**
Play release is planned later. For now the APK is published on GitHub Releases and the app updates itself from there.

**Does it do OCR or searchable PDF?**
Yes — since v0.7.0. Extract Text reads English and Nepali/Hindi
(Devanagari) on-device (bundled ML Kit models, offline), and exports
editable text, TXT, searchable PDF and Word .docx with real text.

**What Android version do I need?**
Android 9 (API 28) or newer.

## Build from source

Native Kotlin (Android Views), built with **Gradle** since v0.7.0
(AGP 8.7.3, Kotlin 2.0.21, Gradle 8.13 wrapper, JDK 17, SDK platform 35).
Release signing reads `keys/key.properties` + `keys/xscanner-release.jks`
(gitignored — use your own keystore; without them the release build is
unsigned). The old manual `build.py` pipeline is kept as a fallback
reference for the pre-OCR code; it cannot bundle the ML Kit native
libraries, so Gradle is the release route.

```bash
git clone https://github.com/arybishal/XscannerForMobile.git
cd XscannerForMobile
./gradlew :app:assembleRelease :app:bundleRelease
bash tests/run_tests.sh # mock eSCL (21) + synthetic (89) + OCR (27)
```

The mock test suite covers capabilities/status parsing, jam/cover/empty states, ADF multi-page jobs, busy-retry, refused-settings messages, same-host job validation, XML hardening and immediate cancel — without needing a real scanner. The synthetic suite covers corner detection, warp, all 11 filters, signature/watermark flattening, long-image stitch layout, book split, folder/tag/sort/search logic, auto-capture stability and .docx zip/XML validity.

## Project structure

```text
app/src/main/kotlin/com/bishalaryal/xscanner/
  MainActivity.kt   UI screens, navigation, updater, history, settings
  Escl.kt           eSCL discovery, capabilities, scan jobs, status
  Pages.kt          document/page model, draft autosave, export
  EditViews.kt      crop/adjust editor views
  GlassStyle.kt     clean flat UI tokens and subtle glass
  CameraScan.kt     camera/gallery ingest, EXIF, corner view
  DocProcess.kt     edge detection, warp, 11 filters, library logic (pure Kotlin)
  Annotate.kt       sign/draw/erase/text/watermark views + flattening
  Docx.kt           own OOXML (.docx) writer, OCR-text + picture pages
  OcrEngine.kt      ML Kit bundled OCR (Latin + Devanagari), on-device
  OcrText.kt        OCR text model, merge, edited-text round-trip (pure)
  SearchablePdf.kt  own searchable-PDF writer, invisible text layer (pure)
  ShareProvider.kt  FileProvider-style sharing + camera capture target
tests/              mock eSCL + synthetic camera-processing test suites
docs/               screenshots and troubleshooting
build.py            legacy manual build pipeline (pre-OCR fallback)
app/build.gradle.kts Gradle build, ML Kit deps, signing, R8
```

Feature ideas for v0.6.0 (filters, annotation, folders/tags, long image, Word export, book/auto-capture) were inspired by what users expect from modern scanner apps in general; every implementation here is original Xscanner code under the MIT licence.

## Roadmap

Planned, in rough order — no dates promised:

- Google Play release (targetSdk 36, AAB, privacy/Data safety, closed testing)
- More OCR scripts (beyond Latin + Devanagari) if size allows
- Blank-page removal, manual duplex
- More hardware testing across Canon, Brother and Epson models

## Changelog

Every version is published with full notes and the APK on the [Releases page](https://github.com/arybishal/XscannerForMobile/releases). Summary: [CHANGELOG.md](CHANGELOG.md).

## Contributing

Issues and pull requests are welcome — especially **scanner compatibility reports** (brand, model, firmware, and the diagnostic log). See [CONTRIBUTING.md](CONTRIBUTING.md). For security reports, see [SECURITY.md](SECURITY.md).

## Icons

All icons are [Google Material Icons](https://fonts.google.com/icons)
(Apache License 2.0), embedded as vector drawables — see
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

Xscanner For Mobile is open source under the [MIT License](LICENSE) — free to use, copy, modify and distribute, with the copyright notice kept. Copyright © 2026–2027 Bishal Aryal.

## Author

Built by **Bishal Aryal** — [bishalaryal.com.np](https://bishalaryal.com.np)

If Xscanner saves you a trip to a computer, a ⭐ on the repo helps other people find a free, private, no-account way to scan from their Wi-Fi printer.

---

<sub>Keywords: Android Wi-Fi scanner app · eSCL scanner · AirScan Android · Mopria scan · network scanner · wireless printer scanner · scan to PDF · ADF multi-page PDF · document scanner · HP Canon Brother Epson network scanning.</sub>
