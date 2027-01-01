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

## v0.2.5 — Liquid Glass v3 + complete UI redesign
- Glass upgraded to LiquidGlassKit v3.0.0 exact numeric values
  (Views glass-style equivalent, no Compose rewrite): SurfaceAlpha
  0.62, CardAlpha 0.96, PanelAlpha 0.92, ChipAlpha 0.94,
  DialogAlpha 0.97, FallbackAlpha 0.94, highlight 0.35, border 1dp
  (dark white 0.22 / light black 0.10), specular rim white 0.45 at
  1.5dp, blur 10dp, lens 24/36dp (buttons 16/30dp), shadow 0,
  glass-off 0.97, intensity 0.4–1.6. One token source: GlassStyle.kt.
- Complete UI redesign: masthead + glass nav pill, section eyebrows,
  hero scan card with settings summary chips, grouped minimalist
  Settings with segmented theme/intensity controls, v3 glass toggle
  (51x31 track, #30C453) and slider (#0A84FF), pill buttons/chips,
  icon-tile rows, redesigned Home/Scanner/Pages/History/Settings,
  editor chrome and empty states. Light/Dark/System.
- Nothing removed: scan settings, Flatbed/ADF, Pages "+" append,
  one-preview editor, export/share, saved scanners, Manual dropdown,
  diagnostic log, updater. Scan/editor logic files unchanged;
  editor page image never tinted/blurred.
- Honest limit unchanged: true backdrop refraction/blur is
  Compose-only; in Views the lens look is drawn (glass-style).
- Launch audit: corrupt session/prefs fall back safely, background
  update check never blocks or errors app opening. Update card:
  fixed size, scrollable features, Prev/Next + dots, buttons visible.

## v0.2.6 — Clean professional UI (approved mockup)
- Complete visual reset per Bishal-approved mockup after v0.2.5 phone
  screenshots were rejected: white background/black text in light,
  charcoal/white in dark, flat soft-grey cards (#F7F7F8 / #1C1C1F)
  with hairline borders and radius 18, divider list rows, black
  primary buttons (radius 14), black selected chips, blue accent
  (#2563EB / #60A5FA) for links only, generous whitespace, 28sp
  screen titles, one-line scanner names.
- No ambient gradients, no teal pills, no glossy bevels, no floating
  nav pill, no grey gradient slabs. Bottom nav is a clean full-width
  bar with top hairline; content padding guarantees it never overlaps
  or clips content. Liquid Glass is now only a subtle frosted alpha
  on the nav bar/dialogs when the glass switch is on.
- Home meta row (Source/Quality/Mode/Size) replaces summary chips;
  Current document and Recent are divider list rows with chevron/Share;
  Scanner option tiles are white with ink selected border; Settings
  saved scanners are a divider list with no duplicate Connected button.
- Nothing removed; scan/editor logic files byte-identical to v0.2.5,
  editor image untinted, one-step Back, updater unchanged.
- Static-verified only; phone test pending against the mockup.

## v0.3.0 — Core P0/P1 (GitHub only, Play later)
Per the 1 Jan 2027 audit; Play items (targetSdk 36, AAB, Data safety,
updater removal), OCR SDK and Nepali UI deliberately deferred.
- Reliability/security: 503 retry with backoff, distinct 409 message,
  immediate Cancel (socket disconnect + DELETE job), atomic draft
  autosave, same-host job Location validation, cleartext/self-signed
  scoped to the selected LAN scanner only, XML DOCTYPE/size hardening,
  temp/export cleanup, scans excluded from Android backup, unused
  ACCESS_NETWORK_STATE permission removed.
- Export/library: save PDF/JPEG to a chosen folder (SAF), print PDF,
  open-with, editable filename (date default), Small/Balanced/High
  compression with estimated size, PDF page size follows scan size,
  history thumbnail/date/page count/size, rename, per-item delete.
- Discovery/UX: none-found troubleshooting + Retry, status reasons
  (jam/cover/empty/busy/asleep), capabilities-fallback honesty,
  TalkBack labels/selected states, in-app Help & troubleshooting.
  v0.2.6 clean professional UI unchanged.
- Quick P1: ID-card page size, Document/Photo/ID card/Receipt/Custom
  presets (last settings remembered), rescan one page in place,
  saved-scanner IP-change re-match by serial/name.
- Tests: `tests/run_tests.sh` mock eSCL transport suite, 21 checks
  passing. Real-scanner proof remains HP M283fdw only; v0.3.0 phone
  test pending.
