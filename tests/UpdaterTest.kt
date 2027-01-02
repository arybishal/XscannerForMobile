package com.bishalaryal.xscanner

/**
 * Regression tests for the v0.7.1 updater loop: the installed version
 * was a hardcoded constant that was not bumped, so the app compared
 * the latest release against a stale version and offered the same
 * update forever. The version now comes from PackageManager at
 * runtime; these tests pin the pure decision logic it feeds.
 */
object UpdaterTest {
    private var passed = 0; private var failed = 0
    private fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name $detail") }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // --- version compare: equal is NOT newer (the loop case) ---
        check("same version not newer",
            !UpdaterLogic.isNewer("0.7.1", "0.7.1"))
        check("same version v-prefixed not newer",
            !UpdaterLogic.isNewer("v0.7.2", "0.7.2"))
        check("patch bump newer",
            UpdaterLogic.isNewer("0.7.2", "0.7.1"))
        check("older not newer",
            !UpdaterLogic.isNewer("0.7.0", "0.7.1"))
        check("minor 0.10 beats 0.9 (numeric, not lexical)",
            UpdaterLogic.isNewer("0.10.0", "0.9.9"))
        check("0.9 not newer than 0.10",
            !UpdaterLogic.isNewer("0.9.9", "0.10.0"))
        check("major bump newer",
            UpdaterLogic.isNewer("1.0.0", "0.99.99"))
        check("missing segments are zero",
            !UpdaterLogic.isNewer("1.2", "1.2.0") &&
                UpdaterLogic.isNewer("1.2.1", "1.2"))
        check("blank candidate not newer",
            !UpdaterLogic.isNewer("", "0.7.1") &&
                !UpdaterLogic.isNewer("  ", "0.7.1"))
        check("compare equal zero",
            UpdaterLogic.compareVersions("0.7.2", "v0.7.2") == 0)

        // --- asset pick: exact name only ---
        val assets = listOf(
            "XscannerForMobile-v0.7.1.apk",
            "XscannerForMobile-v0.7.2.apk",
            "XscannerForMobile-v0.7.2.aab",
            "app-release.apk")
        check("asset exact pick",
            UpdaterLogic.pickAsset("0.7.2", assets) ==
                "XscannerForMobile-v0.7.2.apk")
        check("asset exact pick v-tag",
            UpdaterLogic.pickAsset("v0.7.2", assets) ==
                "XscannerForMobile-v0.7.2.apk")
        check("asset no near-match for other version",
            UpdaterLogic.pickAsset("0.7.3", assets) == null)
        check("asset aab never picked",
            UpdaterLogic.pickAsset("0.7.2",
                listOf("XscannerForMobile-v0.7.2.aab")) == null)
        check("expected asset name",
            UpdaterLogic.expectedAssetName("v0.7.2") ==
                "XscannerForMobile-v0.7.2.apk")

        // --- archive accept gate ---
        val own = "com.bishalaryal.xscanner"
        check("archive newer code+name accepted",
            UpdaterLogic.isAcceptableArchive(
                own, "0.7.1", 24, own, "0.7.2", 25))
        check("archive same version rejected (loop guard)",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.2", 25, own, "0.7.2", 25))
        check("archive newer name but same code rejected",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.1", 24, own, "0.7.2", 24))
        check("archive newer code but same name rejected",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.1", 24, own, "0.7.1", 25))
        check("archive downgrade rejected",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.2", 25, own, "0.7.1", 24))
        check("archive wrong package rejected",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.1", 24, "com.example.other", "9.9.9", 999))
        check("archive null package/name rejected",
            !UpdaterLogic.isAcceptableArchive(
                own, "0.7.1", 24, null, null, 25))

        println("UpdaterTest: $passed passed, $failed failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}
