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

## v0.2.4 — Liquid Glass style (bato 1, Android Views)
- iPhone Liquid Glass System applied app-wide in native Views (no Compose
  rewrite): translucent tint, 1dp rim border, top highlight and a lens
  curve/refraction illusion (curved specular arc, rim gradient, inner
  glow) on the top bar, bottom nav, cards, chips, buttons, inputs,
  dialogs, dropdown/collapsible headers, editor panels, toast pill and
  the update card. Tokens mapped from LiquidGlassKit (LIQUID-GLASS.md);
  one token source in `GlassStyle.kt`.
- Settings: Liquid Glass on/off + intensity (Low/Normal/High). Glass off
  = plain near-opaque surfaces. Light/Dark/System themes all supported.
- API 31+ RenderEffect blur is used only on the decorative glow behind
  the bottom nav, never on readable content; below API 31 the plain
  translucent fallback is used. True backdrop refraction/blur of
  scrolling content is Compose/Backdrop-only and is not replicated in
  Views — the lens look here is drawn, not recorded.
- Editor preview image is never tinted or blurred; only its frame and
  tool panels are glass. Scan/editor logic and flow are unchanged.
- Update popup is now a fixed-size frosted glass card with a swipeable
  feature list (3 bullets per page, dots); background check on open,
  Settings check, in-app download + verified install unchanged.
- No elevation shadow under translucent glass (kit white-band rule).
