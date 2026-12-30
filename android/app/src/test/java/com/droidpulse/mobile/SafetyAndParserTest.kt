package com.droidpulse.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyAndParserTest {

    @Test
    fun blocksCriticalAndSelfPackages() {
        val dyn = setOf("com.custom.launcher")
        assertNotNull(Safety.assertSafeToModify("android", dyn))
        assertNotNull(Safety.assertSafeToModify("com.android.systemui", dyn))
        assertNotNull(Safety.assertSafeToModify("moe.shizuku.privileged.api", dyn))
        assertNotNull(Safety.assertSafeToModify("com.droidpulse.mobile", dyn))
        assertNotNull(Safety.assertSafeToModify("com.custom.launcher", dyn))
        assertNull(Safety.assertSafeToModify("com.miui.msa.global", dyn))
    }

    @Test
    fun validatesPackageNamesAndHosts() {
        assertTrue(Safety.isValidPackageName("com.dts.freefireth"))
        assertFalse(Safety.isValidPackageName(""))
        assertFalse(Safety.isValidPackageName("bad;rm"))
        assertFalse(Safety.isValidPackageName(".leading.dot"))

        assertTrue(Safety.isValidHost("1.1.1.1"))
        assertTrue(Safety.isValidHost("dns.adguard-dns.com"))
        assertFalse(Safety.isValidHost("-c"))
        assertFalse(Safety.isValidHost("bad..host"))
    }

    @Test
    fun capsBinderPayloadSafelyUnderLimit() {
        val huge = "x".repeat(400_000)
        val capped = ShellService.capOutput(huge)
        assertTrue(capped.length <= ShellService.MAX_OUTPUT_CHARS + 64)
        assertTrue(capped.endsWith("[truncado]"))
    }

    @Test
    fun parsesDisplayMetricsSafely() {
        val rawSize = "Physical size: 1080x2400\nOverride size: 810x1800\n"
        assertEquals(1080 to 2400, OptimizerEngine.parseSizePairStatic(rawSize, false))
        assertEquals(810 to 1800, OptimizerEngine.parseSizePairStatic(rawSize, true))

        val rawDens = "Physical density: 440\nOverride density: 330\n"
        assertEquals(440, OptimizerEngine.parseDensityStatic(rawDens, false))
        assertEquals(330, OptimizerEngine.parseDensityStatic(rawDens, true))
    }

    @Test
    fun alignsResolutionToMultiplesOfEightAndMapsDownscaleFactors() {
        val (w, h) = OptimizerEngine.alignResolutionSafe(1080, 2400, 75)
        assertEquals(0, w % 8)
        assertEquals(0, h % 8)
        assertEquals(808, w)
        assertEquals(1800, h)

        assertEquals("0.75", OptimizerEngine.downscaleFactorForPercent(75))
        assertEquals("0.85", OptimizerEngine.downscaleFactorForPercent(85))
        assertEquals("0.65", OptimizerEngine.downscaleFactorForPercent(65))
        assertEquals("0.7", OptimizerEngine.fallbackFactorForPercent(75))
    }

    @Test
    fun classifiesCommonMissingRequirementsIntoFriendlyPopups() {
        val xiaomi = Diagnostics.classifyShellError("SecurityException: WRITE_SECURE_SETTINGS", true)
        assertNotNull(xiaomi)
        assertTrue(xiaomi!!.title.contains("Xiaomi"))
        assertEquals(DiagnosticAction.OPEN_DEV_SETTINGS, xiaomi.action)

        val other = Diagnostics.classifyShellError("java.lang.SecurityException: Permission Denial", false)
        assertNotNull(other)
        assertTrue(other!!.message.contains("Tecno Spark"))
        assertEquals(DiagnosticAction.OPEN_DEV_SETTINGS, other.action)

        val shizuku = Diagnostics.classifyShellError("Shizuku no está conectado o no tiene permiso.", false)
        assertNotNull(shizuku)
        assertEquals(DiagnosticAction.OPEN_SHIZUKU, shizuku!!.action)

        val net = Diagnostics.classifyShellError("Sin respuesta de 1.1.1.1 (100.0% pérdida)", false)
        assertNotNull(net)
        assertTrue(net!!.title.contains("internet"))

        assertNull(Diagnostics.classifyShellError("Success", false))
    }

    @Test
    fun parsesDumpsysMeminfoFallbackAndAppOpsAllow() {
        val mem = """
            Total PSS by process:
                214,512K: com.facebook.katana (pid 4120 / activities)
                102,400K: com.zhiliaoapp.musically:push (pid 5221)
                  512K: kworker
        """.trimIndent()
        val map = OptimizerEngine.parseDumpsysMeminfoPss(mem)
        assertTrue(map.containsKey("com.facebook.katana"))
        assertTrue(map.containsKey("com.zhiliaoapp.musically"))
        assertFalse(map.containsKey("kworker"))

        assertTrue(OptimizerEngine.hasAppOpsAllow("SYSTEM_ALERT_WINDOW: allow"))
        assertTrue(OptimizerEngine.hasAppOpsAllow("Uid mode: allow;"))
        assertFalse(OptimizerEngine.hasAppOpsAllow("SYSTEM_ALERT_WINDOW: disallow"))
        assertFalse(OptimizerEngine.hasAppOpsAllow("not allowed"))
        assertFalse(OptimizerEngine.hasAppOpsAllow("No operations."))
    }

    @Test
    fun detectsTranssionAndOtherOemsCorrectly() {
        assertEquals(OemFamily.TRANSSION, Diagnostics.detectOem("TECNO", "TECNO MOBILE LIMITED", "HiOS-13.5"))
        assertEquals(OemFamily.TRANSSION, Diagnostics.detectOem("Infinix", "INFINIX", "XOS-14"))
        assertEquals(OemFamily.TRANSSION, Diagnostics.detectOem("itel", "ITEL", "P40"))
        assertEquals(OemFamily.XIAOMI, Diagnostics.detectOem("Redmi", "Xiaomi", "HyperOS"))
        assertEquals(OemFamily.COLOROS, Diagnostics.detectOem("realme", "OPPO", "RMX"))
        assertEquals(OemFamily.VIVO, Diagnostics.detectOem("vivo", "vivo", "Funtouch"))
        assertEquals(OemFamily.SAMSUNG, Diagnostics.detectOem("samsung", "samsung", "TP1A"))
        assertEquals(OemFamily.MOTOROLA, Diagnostics.detectOem("motorola", "motorola", "MyUX"))

        assertTrue(Diagnostics.isAggressiveBatteryOem(OemFamily.TRANSSION))
        assertTrue(Diagnostics.isAggressiveBatteryOem(OemFamily.XIAOMI))
        assertFalse(Diagnostics.isAggressiveBatteryOem(OemFamily.MOTOROLA))
    }

    @Test
    fun classifiesTranssionBindAndTimeoutAndCrashErrors() {
        val bind = Diagnostics.forBindFailed(OemFamily.TRANSSION, "TIMEOUT (10s)")
        assertTrue(bind.title.contains("HiOS"))
        assertEquals(DiagnosticAction.OPEN_BATTERY_SETTINGS, bind.action)
        assertTrue(bind.message.contains("TIMEOUT (10s)"))

        val timeout = Diagnostics.classifyShellErrorForOem("SHELL_TIMEOUT: Tiempo de espera agotado", OemFamily.TRANSSION)
        assertNotNull(timeout)
        assertEquals(DiagnosticAction.OPEN_BATTERY_SETTINGS, timeout!!.action)

        val perm = Diagnostics.classifyShellErrorForOem("SecurityException: Permission Denial", OemFamily.TRANSSION)
        assertNotNull(perm)
        assertTrue(perm!!.title.contains("Tecno"))

        val (oomTitle, _) = Diagnostics.classifyCrashReason("java.lang.OutOfMemoryError", OemFamily.TRANSSION)
        assertTrue(oomTitle.contains("RAM"))

        val (themeTitle, _) = Diagnostics.classifyCrashReason("android.view.InflateException", OemFamily.TRANSSION)
        assertTrue(themeTitle.contains("visual"))
    }

    @Test
    fun evaluatesProgressiveUpdateRolloutAndRulesValidation() {
        assertEquals(116, UpdateManager.versionNameToCode("v1.1.6"))
        assertEquals(120, UpdateManager.versionNameToCode("1.2.0-beta"))

        val manifest = UpdateManifest(
            latestVersion = "1.2.0",
            versionCode = 120,
            minSupportedVersionCode = 110,
            rolloutPercent = 30,
            criticalUpdate = false,
            apkUrl = "https://github.com/jose-seminario/DroidPulse/releases/latest/download/DroidPulseAndroid.apk",
            releasePageUrl = "https://github.com/jose-seminario/DroidPulse/releases/latest",
            rulesUrl = UpdateManager.DEFAULT_RULES_URL,
            changelog = listOf("Mejora"),
            disabledFeatures = setOf("demo_flag"),
        )

        // Within 30% rollout
        assertTrue(UpdateManager.isUpdateEligible(116, "1.1.6", manifest, 10))
        // Outside 30% rollout
        assertFalse(UpdateManager.isUpdateEligible(116, "1.1.6", manifest, 75))
        // Below minSupportedVersionCode ignores rollout gating
        assertTrue(UpdateManager.isUpdateEligible(105, "1.0.5", manifest, 99))
        // Critical update ignores rollout gating
        assertTrue(UpdateManager.isUpdateEligible(116, "1.1.6", manifest.copy(criticalUpdate = true), 99))
        // Already up to date
        assertFalse(UpdateManager.isUpdateEligible(120, "1.2.0", manifest, 0))

        assertTrue(UpdateManager.isSafeHttpsUrl("https://github.com/jose-seminario/DroidPulse"))
        assertFalse(UpdateManager.isSafeHttpsUrl("http://insecure.example/a.apk"))

        val bucket = DiagnosticsLog.computeRolloutBucket("test-device-uuid")
        assertTrue(bucket in 0..99)
    }

    @Test
    fun adaptsShellTimeoutsForHeavyCommands() {
        assertEquals(
            ShellService.LONG_COMMAND_TIMEOUT_SECONDS,
            ShellService.timeoutForCommand(arrayOf("pm", "list", "packages", "-e"))
        )
        assertEquals(
            ShellService.LONG_COMMAND_TIMEOUT_SECONDS,
            ShellService.timeoutForCommand(arrayOf("cmd", "package", "compile", "-m", "speed", "com.dts.freefireth"))
        )
        assertEquals(
            ShellService.COMMAND_TIMEOUT_SECONDS,
            ShellService.timeoutForCommand(arrayOf("settings", "get", "global", "wifi_sleep_policy"))
        )
    }
}
