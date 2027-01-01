# Contributing

Thanks for helping make Xscanner work on more scanners.

## Most valuable: compatibility reports
Open an issue with: printer brand + exact model, firmware version if known, Android version, what happened (not found / scan fails / wrong pages), and the in-app diagnostic log (Settings → Diagnostic log). The log contains no document content.

## Code
- Native Kotlin, Android Views, manual build (`python3 build.py`), no Gradle.
- Keep the clean UI style: white/black flat, hairline borders, black primary buttons, blue links only.
- One Back press = one step back; only the root screen exits.
- No new permission, SDK or paid service without discussing in an issue first.
- Run `bash tests/run_tests.sh` before opening a pull request; add mock tests for new eSCL behaviour.
- Never commit signing keys, APKs or build output.

## Honest claims
Only claim hardware support that was tested on a real device. Mark untested paths as untested in the pull request.
