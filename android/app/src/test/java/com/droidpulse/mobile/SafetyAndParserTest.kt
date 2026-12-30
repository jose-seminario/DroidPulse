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
        assertNotNull(Safety.assertSafeToModify("com.sh.smart.caller", dyn))
        assertNotNull(Safety.assertSafeToModify("com.transsion.hilauncher", dyn))
        assertNotNull(Safety.assertSafeToModify("com.transsion.XOSLauncher", dyn))
        assertNotNull(Safety.assertSafeToModify("com.coloros.safecenter", dyn))
        assertNotNull(Safety.assertSafeToModify("com.bbk.launcher2", dyn))
        assertNotNull(Safety.assertSafeToModify("com.custom.launcher", dyn))
        assertTrue("com.transsion.palmstore" in Safety.KNOWN_STORES)
        assertTrue("com.vivo.appstore" in Safety.KNOWN_STORES)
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
        val finalTrunc = ShellService.formatFinalOutput(huge, true)
        assertFalse(finalTrunc.endsWith("[truncado]\n[truncado]"))
        assertEquals("hola\n[truncado]", ShellService.formatFinalOutput("hola", true))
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
        assertEquals(
            ShellService.LONG_COMMAND_TIMEOUT_SECONDS,
            ShellService.timeoutForCommand(arrayOf("cmd", "package", "bg-dexopt-job"))
        )
    }

    @Test
    fun parsesApkSizesFormatsLabelsAndFiltersUnusedApps() {
        val rawSizes = """
            DP_SZ:com.example.heavy:204800
            DP_SZ:com.example.small:12288
            DP_SZ:badpkg:999
        """.trimIndent()
        val sizes = OptimizerEngine.parseApkSizesOutput(rawSizes)
        assertEquals(200.0, sizes["com.example.heavy"]!!, 0.1)
        assertEquals(12.0, sizes["com.example.small"]!!, 0.1)
        assertFalse(sizes.containsKey("badpkg"))

        assertEquals("Sin abrir registrada", OptimizerEngine.formatAgeLabel(-1))
        assertEquals("Abierta hoy", OptimizerEngine.formatAgeLabel(0))
        assertEquals("Hace 1 día", OptimizerEngine.formatAgeLabel(1))
        assertEquals("Hace 45 días", OptimizerEngine.formatAgeLabel(45))

        assertEquals("Tamaño no disponible", OptimizerEngine.formatSizeLabel(0.0))
        assertEquals("180 MB", OptimizerEngine.formatSizeLabel(180.4))
        assertEquals("1.5 GB", OptimizerEngine.formatSizeLabel(1536.0))

        val items = listOf(
            UnusedAppInfo("com.a.one", "One", 10, "Hace 10 días", 20.0, "20 MB"),
            UnusedAppInfo("com.a.two", "Two", 45, "Hace 45 días", 80.0, "80 MB"),
            UnusedAppInfo("com.a.three", "Three", 120, "Hace 120 días", 200.0, "200 MB"),
            UnusedAppInfo("com.a.four", "Four", -1, "Sin abrir registrada", 50.0, "50 MB"),
        )
        assertEquals(4, OptimizerEngine.filterUnusedApps(items, "all").size)
        assertEquals(2, OptimizerEngine.filterUnusedApps(items, "30").size)
        assertEquals(1, OptimizerEngine.filterUnusedApps(items, "60").size)
        assertEquals(1, OptimizerEngine.filterUnusedApps(items, "90").size)
        assertEquals(1, OptimizerEngine.filterUnusedApps(items, "never").size)
    }

    @Test
    fun parsesWakeupsVirtualRamAndAuditsDeveloperSettings() {
        val alarmDump = """
            u0a142:com.facebook.katana +1m20s running, 14 wakeups:
            *alarm*:com.facebook.katana.SYNC
            1000:android +2m00s running, 99 wakeups:
            u0a155:com.zhiliaoapp.musically +10s running, 5 wakeups:
        """.trimIndent()
        val wakeups = OptimizerEngine.parseWakeupAlarms(alarmDump)
        assertTrue(wakeups.isNotEmpty())
        assertEquals("com.facebook.katana", wakeups.first().pkg)
        assertEquals(14, wakeups.first().count)
        assertEquals(5, wakeups.first { it.pkg == "com.zhiliaoapp.musically" }.count)

        assertTrue(OptimizerEngine.isVirtualRamExcessive(4096.0, 3072.0))
        assertFalse(OptimizerEngine.isVirtualRamExcessive(4096.0, 2048.0))
        assertFalse(OptimizerEngine.isVirtualRamExcessive(8192.0, 6144.0))

        val issues = OptimizerEngine.evaluateAuditIssues(
            forceMsaa = "1",
            alwaysFinishActivities = "1",
            animWindow = "1.5",
            animTransition = "1.0",
            animAnimator = "1.0",
            maxCachedProcesses = "1",
            maxPhantomProcesses = "16",
            logBufferSize = "8M",
            ramTotalMb = 4096.0,
            swapTotalMb = 3072.0,
        )
        val ids = issues.map { it.id }.toSet()
        assertTrue("msaa" in ids)
        assertTrue("always_finish" in ids)
        assertTrue("slow_animations" in ids)
        assertTrue("low_cached_limit" in ids)
        assertTrue("low_phantom" in ids)
        assertTrue("log_buffer" in ids)
        assertTrue("virtual_ram" in ids)

        val clean = OptimizerEngine.evaluateAuditIssues(
            forceMsaa = "false",
            alwaysFinishActivities = "0",
            animWindow = "0.5",
            animTransition = "0.5",
            animAnimator = "0.5",
            maxCachedProcesses = "16",
            maxPhantomProcesses = "32",
            logBufferSize = "256K",
            ramTotalMb = 4096.0,
            swapTotalMb = 1500.0,
        )
        assertTrue(clean.isEmpty())
    }

    @Test
    fun parsesLowEndTweaksAndMapsRefreshRates() {
        assertEquals("60.0" to "60.0", OptimizerEngine.refreshRateValuesForPreset("60"))
        assertEquals("90.0" to "60.0", OptimizerEngine.refreshRateValuesForPreset("90"))
        assertEquals(null to null, OptimizerEngine.refreshRateValuesForPreset("auto"))

        val status = OptimizerEngine.parseLowEndTweaksStatus(
            blurs = "1",
            wifiScan = "0",
            bleScan = "0",
            mobileAlways = "0",
            peakHz = "60.0",
            stayAwake = "3",
            autoDnd = true,
            fixedBrightness = true,
        )
        assertTrue(status.blursDisabled)
        assertTrue(status.hiddenScansOff)
        assertTrue(status.mobileDataAlwaysOnOff)
        assertEquals("60", status.peakRefreshRate)
        assertTrue(status.stayAwakeCharging)
        assertTrue(status.autoDndInGame)
        assertTrue(status.fixedBrightnessInGame)

        assertEquals(
            ShellService.LONG_COMMAND_TIMEOUT_SECONDS,
            ShellService.timeoutForCommand(arrayOf("sm", "fstrim"))
        )
    }

    @Test
    fun diagnosesLagCausesAndFormatsComparisonDeltas() {
        assertEquals(120, UpdateManager.versionNameToCode("1.2.0"))

        val causes = ProfileManager.diagnoseLagCause(
            ramTotalMb = 4096.0,
            ramAvailableMb = 650.0,
            storageTotalGb = 64.0,
            storageFreeGb = 5.0,
            tempC = 42.1,
            jitterMs = 24.5,
        )
        assertEquals(4, causes.size)
        assertTrue(causes.any { it.title.contains("RAM") })
        assertTrue(causes.any { it.title.contains("espacio") })
        assertTrue(causes.any { it.title.contains("caliente") })
        assertTrue(causes.any { it.title.contains("saltos") })

        val healthy = ProfileManager.diagnoseLagCause(
            ramTotalMb = 6144.0,
            ramAvailableMb = 3000.0,
            storageTotalGb = 128.0,
            storageFreeGb = 60.0,
            tempC = 34.0,
            jitterMs = 3.0,
        )
        assertEquals(1, healthy.size)
        assertEquals("good", healthy.first().severity)

        val before = PerfSnapshot(ramAvailableMb = 1200.0, avgPingMs = 68.0, jitterMs = 19.0, tempC = 40.0, timestampMs = 1L)
        val after = PerfSnapshot(ramAvailableMb = 1620.0, avgPingMs = 42.0, jitterMs = 5.0, tempC = 37.5, timestampMs = 2L)
        val summary = ProfileManager.formatComparisonDelta(before, after)
        assertTrue(summary.contains("+420 MB libres"))
        assertTrue(summary.contains("-26.0 ms"))
        assertTrue(summary.contains("-14.0 ms"))
        assertTrue(summary.contains("-2.5 °C"))
    }

    @Test
    fun parsesUsageStatsQuotedAndEpochAndChecksVersionAndHosts() {
        val dump = """
            package=com.old.quoted time="2025-11-10 10:00:00" lastTimeUsed="2025-11-10 10:00:00"
            package=com.new.epoch time=1767000000000 lastTimeUsed=1767000000000
            package=com.never.used lastTimeUsed="1969-12-31 19:00:00"
        """.trimIndent()
        val parsed = OptimizerEngine.parseUsageStatsLastUsed(dump)
        assertTrue(parsed.containsKey("com.old.quoted"))
        assertTrue(parsed.containsKey("com.new.epoch"))
        assertFalse(parsed.containsKey("com.never.used"))
        assertEquals(1767000000000L, parsed["com.new.epoch"])

        assertTrue(UpdateManager.isRulesVersionNewer("2026.12.2", "2026.12.1"))
        assertTrue(UpdateManager.isRulesVersionNewer("2027.1.0", "2026.12.9"))
        assertFalse(UpdateManager.isRulesVersionNewer("2026.12.2", "2026.12.2"))
        assertFalse(UpdateManager.isRulesVersionNewer("2026.12.1", "2026.12.2"))

        assertTrue(UpdateManager.isSafeHttpsUrl("https://raw.githubusercontent.com/jose-seminario/DroidPulse/main/update_manifest.json"))
        assertFalse(UpdateManager.isSafeHttpsUrl("https://evil.example/fake.apk"))
    }
}
