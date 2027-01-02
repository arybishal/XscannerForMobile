# Tests

`tests/run_tests.sh` — mock eSCL transport tests on the JVM (in-memory fake HttpURLConnection, no sockets; stub
`android.util.Xml`/XmlPullParser in `tests/stubs/`, test-only, not shipped).

Covered: capabilities/status parsing, jam/cover/empty mapping, ADF
multi-page flow, 503 retry/backoff, 409 message, same-host job
Location validation, DOCTYPE rejection, immediate cancel + DELETE,
50-page downsample memory sanity (JVM proxy).

`tests/DocProcessTest.kt` — synthetic-image tests for camera scan: tilted-document corner detection accuracy, flat-image fallback, perspective warp, Enhanced/Grayscale/B&W (incl. shadow gradient) filters, EXIF orientation mapping, quality/page-size output dims.

Not covered (needs hardware/phone): real scanner firmware quirks
(only HP Color LaserJet MFP M283fdw proven), Android UI/Bitmap paths,
SAF/print intents, TalkBack, large-font layout.
