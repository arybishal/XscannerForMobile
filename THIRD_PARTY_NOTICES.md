# Third-party notices

## Google Material Icons

Xscanner uses Google Material Icons / Material Symbols vector paths
throughout the app (Home tools, navigation, camera, editor, settings
and dialogs). Material Icons are licensed under the Apache License,
Version 2.0. Copyright Google LLC.

- https://fonts.google.com/icons
- https://www.apache.org/licenses/LICENSE-2.0

The icon paths are embedded as Android vector drawables in
`app/src/main/res/drawable/`; no Material library dependency is shipped.

## Kotlin standard library

Apache License 2.0.

## Android platform APIs

Apache License 2.0.

## Google ML Kit Text Recognition

Xscanner v0.7.0 uses Google ML Kit Text Recognition v2 with the
**bundled** Latin and Devanagari models
(`com.google.mlkit:text-recognition:16.0.1` and
`com.google.mlkit:text-recognition-devanagari:16.0.1`) for on-device
OCR. The models ship inside the APK and run offline; no Play Services
model download, no account and no cloud OCR are involved.

ML Kit is provided by Google under the Google ML Kit Terms of Service:

- https://developers.google.com/ml-kit/terms
- https://developers.google.com/ml-kit/vision/text-recognition/v2

Xscanner's own code (UI, text assembly, searchable-PDF writer, Word
writer) remains MIT-licensed; the ML Kit libraries/models are Google's
and are not covered by Xscanner's MIT licence.
