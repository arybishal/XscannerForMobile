package com.bishalaryal.xscanner

/**
 * Pure update-decision logic (no Android types, JVM-testable).
 *
 * The installed version is NEVER hardcoded in source: MainActivity
 * reads versionName/versionCode at runtime from PackageManager
 * (which reports what Gradle put in the APK). A hardcoded copy went
 * stale once (v0.7.1 shipped thinking it was v0.7.0) and the updater
 * offered the same update forever — see CHANGELOG v0.7.2.
 */
object UpdaterLogic {

    /** Numeric dotted-version compare: "0.10.0" > "0.9.9", "v1.2" == "1.2.0". */
    fun compareVersions(a: String, b: String): Int {
        val pa = parts(a); val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    /** True only when [candidate] is strictly newer than [current]. */
    fun isNewer(candidate: String, current: String): Boolean =
        candidate.isNotBlank() && compareVersions(candidate, current) > 0

    private fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .split(".")
            .map { seg -> seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** The one release asset the updater will ever download. */
    fun expectedAssetName(tag: String): String =
        "XscannerForMobile-v${tag.trim().removePrefix("v").removePrefix("V")}.apk"

    /**
     * Exact-name asset pick: returns the asset name only if the release
     * contains precisely [expectedAssetName] for [tag]. Near-matches
     * (other versions, .aab, renamed files) are never picked.
     */
    fun pickAsset(tag: String, assetNames: List<String>): String? {
        val want = expectedAssetName(tag)
        return assetNames.firstOrNull { it == want }
    }

    /**
     * Pre-install gate for a downloaded APK archive. All must hold:
     * same package as the installed app, strictly greater versionCode
     * (Android's own upgrade ordering), and a strictly newer
     * versionName than the installed one. Equal version (the loop
     * case) and downgrades are rejected.
     */
    fun isAcceptableArchive(
        ownPackage: String,
        currentVersionName: String,
        currentVersionCode: Long,
        archivePackage: String?,
        archiveVersionName: String?,
        archiveVersionCode: Long
    ): Boolean {
        if (archivePackage.isNullOrEmpty() || archivePackage != ownPackage) return false
        if (archiveVersionCode <= currentVersionCode) return false
        return isNewer(archiveVersionName ?: "", currentVersionName)
    }
}
