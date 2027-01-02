# Tests

`tests/run_tests.sh` — mock eSCL transport tests on the JVM (in-memory fake HttpURLConnection, no sockets; stub
`android.util.Xml`/XmlPullParser in `tests/stubs/`, test-only, not shipped).

Covered: capabilities/status parsing, jam/cover/empty mapping, ADF
multi-page flow, 503 retry/backoff, 409 message, same-host job
Location validation, DOCTYPE rejection, immediate cancel + DELETE,
50-page downsample memory sanity (JVM proxy).

`tests/DocProcessTest.kt` — synthetic-image tests: tilted-document corner detection, flat-image fallback, perspective warp, all 11 filters (incl. shadow gradient, speckle cleanup), EXIF mapping, quality/page-size dims, signature/watermark composite flattening, long-image stitch layout, book split, folder/tag/sort/search logic, auto-capture quad stability, and .docx zip parts + XML well-formedness (89 checks).

`tests/UpdaterTest.kt` — updater regression tests (v0.7.2 loop fix): version comparison (equal is not newer, 0.10 > 0.9), exact release-asset picking, and the pre-install archive gate (same package + higher versionCode + newer versionName). The installed version itself is read from PackageManager at runtime, never hardcoded.

Not covered (needs hardware/phone): real scanner firmware quirks
(only HP Color LaserJet MFP M283fdw proven), Android UI/Bitmap paths,
SAF/print intents, TalkBack, large-font layout.

`tests/PageDeleteTest.kt` — page delete/undo index logic (v0.7.3 thumbnail X badge): neighbour selection when the selected page is deleted, selection shift when an earlier page is deleted, last-page/empty state, out-of-range no-ops, undo restoring the same page object at the same index with the previous selection, and the file-cleanup gate that keeps a duplicated page's shared file alive.
