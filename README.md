# Xscanner For Mobile

Android app to scan from network scanners / multifunction printers that expose
**eSCL / AirScan / Mopria Scan**, edit pages, and export PDF/JPEG/PNG.

Honest scope: support depends on the scanner model and firmware, not only the
brand. No universal Canon/Brother/HP/Epson/Fujitsu promise. USB-only scanners
and Windows WIA/TWAIN drivers do not work directly on Android (a Windows
bridge is a later phase). OCR/searchable PDF is Phase 2, not in v0.1.0.

## v0.1.0 (Phase 0/1 MVP)
- mDNS discovery (`_uscan._tcp`, `_uscans._tcp`) + manual IP/host/port/http-https/path
- eSCL ScannerCapabilities/ScannerStatus parsing; capability-driven settings
  (flatbed/ADF/duplex if advertised, DPI, color, page size, format)
- POST ScanJobs, NextDocument page download, busy/paper/offline/wrong-IP errors
- Multi-page session; rotate/crop/rearrange/delete/duplicate,
  brightness/contrast/grayscale; image import for testing without a scanner
- Export PDF/JPEG/PNG to Downloads, share sheet, local scan history
- Settings: GitHub update check (arybishal/XscannerForMobile), licences
- Native Kotlin framework Views, zero budget, no paid SDK/server

Package: `com.bishalaryal.xscanner` · minSdk 28 · targetSdk 35

Build: `python3 build.py` (manual aapt2/kotlinc/d8 pipeline; signing key in
`keys/`, never commit it).
