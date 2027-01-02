# Changelog

## v0.7.3 — Delete a page from its thumbnail (2 Jan 2027)

- Every page thumbnail on the Pages screen now has a small circular
  X badge on its top-right corner. Tap it to delete that unwanted
  page straight away — no need to open it in the editor first. The
  badge is small to look at (24 dp) but has a full 48 dp touch
  target and a "Delete page N" TalkBack label, and it reads clearly
  in light and dark theme.
- Deleting is safe: a "Page N deleted" bar with **Undo** appears
  for a few seconds. Undo puts the page back at the same position
  with its edits intact; the page file is only removed after the
  bar goes away. The editor's Delete button now uses the same
  delete + Undo path instead of a confirm dialog.
- Deleting the page open in the editor moves to the neighbouring
  page; deleting the last page shows the empty state. Page numbers,
  the editor and the autosaved draft update immediately. Tapping
  the X never opens the editor, and long-press drag to reorder is
  unchanged.
- Tests: synthetic 95/95 + mock eSCL 21/21 + OCR 27/27 + updater
  22/22 + new page delete/undo 21/21. Phone check pending.

## v0.7.2 — Updater loop fix (2 Jan 2027)

- Fixed the endless "update available" loop: v0.7.1 still carried a
  hardcoded in-app version string ("0.7.0") that was never bumped, so
  the installed app always believed it was v0.7.0 and kept offering
  the same update after installing it. The app now reads its real
  versionName/versionCode from Android (PackageManager) at runtime —
  there is no second copy of the version in the code to go stale.
- Updater hardening: the downloaded APK must now be the same package
  AND a strictly higher versionCode AND a newer versionName before
  the installer opens (equal version is rejected); any stale cached
  update file is deleted before downloading; update checks and
  downloads send no-cache headers. Checksum and GitHub-host checks
  unchanged.
- Regression tests for version comparison (equal is not newer,
  0.10 > 0.9), exact release-asset picking, and the pre-install
  archive gate.
- If you are on v0.7.1: its update card will offer v0.7.2 — install
  it once (from the card or manually) and the loop stops for good.

## v0.7.1 — Crop crash + jitter fix (2 Jan 2027)

- Fixed app closing after crop/resize on Pages: crop drag no longer
  writes to disk on every finger move (fsync storm on the UI thread)
  and finger-up no longer rebuilds the whole Pages screen and
  re-decodes every bitmap. One async save on release.
- Fixed crop-handle jitter (Pages editor and camera corner adjust):
  absolute drag math from drag-start, corner grab-offset kept (no
  snap-to-finger), recycled-bitmap draw guards.

Full notes and APK downloads for every version: https://github.com/arybishal/XscannerForMobile/releases

## v0.7.0 — Extract Text OCR + Gradle build (2 Jan 2027)
Extract Text is real: on-device OCR with Google ML Kit bundled Latin + Devanagari models (English, Nepali/Hindi, or Both merged), from the current document, current page, camera capture (Extract Text camera mode) or a gallery image. Editable result with word/character count, page separators, Copy, Share and Save TXT (Downloads or folder). Searchable PDF from our own PDF writer: scan picture + invisible OCR text layer positioned over the words, with a generated ToUnicode map so Devanagari searches and copies correctly; corrections typed in the result box are used. Word .docx now carries real editable OCR text paragraphs (page picture optional); pictures-only Word remains, honestly labelled. Pages screen gains Extract this page / whole document. Build moved to Gradle (AGP 8.7.3, Kotlin 2.0.21, Gradle 8.13, R8-minified release, universal arm64+arm32 APK, AAB also built); build.py kept as legacy fallback. Same package, same signing key, min Android 9 / target 35, no new dangerous permission (ML Kit adds the normal ACCESS_NETWORK_STATE). Universal APK is about 21.9 MB (was 0.94 MB) because both OCR models and native libraries for arm64 + arm32 ship inside it for offline use. Tests: synthetic 89/89 + mock eSCL 21/21 + OCR 27/27 (assembly, merge, searchable-PDF text extraction incl. Devanagari, Word text). Real-page OCR accuracy phone test pending.

## v0.6.0 — Filters, annotate, organise, export, book + auto-capture (2 Jan 2027)
11 filters (Original, Enhanced, Magic, Magic Pro, No Shadow, Lighten, Grayscale, B&W, B&W Pro, Sepia, Invert) with live preview in the camera filter screen and Pages editor, last filter remembered. Editor annotation: Sign (signature pad, clear, saved for reuse, drag/resize), Draw (colour/width), Smart Erase cover brush, Add text (drag, size/colour), Watermark (diagonal, opacity, one/all pages) — preview, Undo/Cancel, flatten on Apply; camera Sign + Smart Erase modes now functional (capture/import then annotate). History organisation: folders create/rename/delete + assign, tags add/remove, filter by folder/tag, sort date/name/size/pages, search name/tags/folder, old history migrates to Unfiled. Exports: one long stitched image (share/save), pages to gallery via MediaStore (no permission), PDF-to-images share/save, image-based Word .docx from our own OOXML writer (honest label, no OCR text) share/save. Camera: Auto-capture toggle (edge-found + stability, cancellable countdown, no duplicates) and Book mode (centre guide, spread split into two pages). Extract Text remains honest coming-soon (no OCR SDK). No new permission. Tests: synthetic 89/89 + mock eSCL 21/21. Real-camera phone test pending for auto-capture/book/sign flows.

## v0.5.1 — Google Material icons everywhere (2 Jan 2027)
Every unicode/text glyph icon replaced with official Google Material icon vector paths (Apache-2.0, see THIRD_PARTY_NOTICES.md): Home tool grid, search, camera FAB, bottom nav, full-screen camera (close/flash/HD/menu/controls), Add pages, editor tools and sliders, chips, Pages/History/Settings rows, buttons, dialogs, banner/toast and empty states. Theme-tinted (ink/muted, white on camera), consistent sizes, TalkBack labels kept. No layout, feature or logic change; no new dependency. Tests: DocProcess 36/36 + mock eSCL 21/21.

## v0.5.0 — Home tools grid + in-app camera (2 Jan 2027)
CamScanner-style Home: Search documents (live Recents filter), 8-tool grid (Smart Scan, Printer Scan, Import Images, Import Files with PDF page import, ID Cards front+back on one A4 page, Extract Text coming-soon, PDF Tools compress/extract/split/merge, All tools), Recents, big camera button. Full-screen in-app Camera2 camera: flash Off/Auto/On, HD toggle, tap-to-focus, Single/Batch with page badge + Done, mode strip (Scan/ID Cards functional; Extract Text/Sign/Smart Erase coming soon), shutter, Import shortcuts, CAMERA permission with explanation + camera-app fallback on denial. Tests: DocProcess 36/36 + mock eSCL 21/21. Real-camera phone test pending.

## v0.4.0 — Camera scan (2 Jan 2027)
CamScanner-style camera document scanning in the same app: capture via the phone camera app (no CAMERA permission), automatic edge detection with 4 draggable corners, perspective correction, Original/Enhanced/Grayscale/B&W filters, Small/Balanced/High quality + A4/Letter/ID-card page size, batch multi-page capture, gallery multi-import (Photo Picker), camera/printer/gallery pages mixed in one document, EXIF rotation fixed. Pure-Kotlin processing, no new SDK/permission; synthetic-image tests 28/28 + mock eSCL 21/21. Real-camera phone test pending.

## v0.3.0 — Core P0/P1 (1 Jan 2027)
Reliability and security hardening (busy retry, immediate cancel, atomic autosave, same-host job validation, scoped TLS, XML hardening), SAF save/print/open-with, editable file name, compression choice with size estimate, history thumbnails/rename/delete, scanner-not-found troubleshooting, status reasons, Help screen, ID-card size, presets, rescan one page, saved-scanner IP re-matching, mock eSCL test suite (21/21).

## v0.2.6 — Clean professional UI (27 Dec 2026)
Complete visual reset per approved mockup: white/black light, charcoal/white dark, flat cards, hairline borders, black primary buttons, clean bottom bar, subtle glass on nav/dialogs only.

## v0.2.5 — Liquid Glass v3 + redesign (27 Dec 2026)
Glass v3 values and full UI redesign. Superseded by v0.2.6 after phone screenshots.

## v0.2.4 — Liquid Glass (26 Dec 2026)
Views-native glass styling app-wide, glass settings, frosted update card.

## Earlier
v0.1.x–v0.2.3: eSCL discovery and manual connection, capability-driven settings, flatbed/ADF scanning, multi-page documents, editor, PDF/JPEG/PNG export and share, history, saved scanners with online/offline status, diagnostic log, in-app updater. HP Color LaserJet MFP M283fdw scanning proven on a real phone.
