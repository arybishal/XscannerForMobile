# Changelog

Full notes and APK downloads for every version: https://github.com/arybishal/XscannerForMobile/releases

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
