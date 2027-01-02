// Xscanner For Mobile — Gradle build (v0.7.0+).
// Versions pinned for JDK 17: AGP 8.7.3 + Kotlin 2.0.21 + Gradle 8.13
// (see gradle/wrapper/gradle-wrapper.properties). The old manual
// build.py pipeline is kept in the repo as a fallback reference only;
// it cannot bundle the ML Kit OCR native libraries.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
