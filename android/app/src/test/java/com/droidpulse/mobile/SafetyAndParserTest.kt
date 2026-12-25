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
}
