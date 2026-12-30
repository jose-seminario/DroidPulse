package com.droidpulse.mobile

import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

/**
 * Lightweight, dependency-free diagnostic recorder.
 * Stores a rolling breadcrumb trail on disk so crashes, HiOS/XOS battery kills,
 * and Shizuku bind failures always produce a clear, shareable report.
 */
object DiagnosticsLog {
    private const val MAX_BREADCRUMBS = 40
    private const val MAX_REPORT_CHARS = 6500
    private const val PREFS_NAME = "dp_diag_prefs"
    private const val KEY_INSTALL_ID = "anon_install_id"
    private const val LOG_FILE_NAME = "diagnostic_log.txt"
    const val CRASH_FILE_NAME = "last_crash.txt"

    private val lock = Any()
    private val fileLock = Any()
    private val breadcrumbs = ArrayDeque<String>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var lastBindError: String? = null

    @Volatile
    var lastError: String? = null

    @Volatile
    var lastShizukuStatus: String = "unknown"

    fun init(context: Context) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        loadPersistedTail(ctx)
        crumb("app.init", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) sdk=${Build.VERSION.SDK_INT}")
    }

    fun crumb(tag: String, detail: String = "") {
        val stamp = try {
            SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        } catch (_: Throwable) {
            "00:00:00.000"
        }
        val cleanDetail = detail.replace('\n', ' ').trim().take(180)
        val line = if (cleanDetail.isEmpty()) "$stamp [$tag]" else "$stamp [$tag] $cleanDetail"
        synchronized(lock) {
            breadcrumbs.addLast(line)
            while (breadcrumbs.size > MAX_BREADCRUMBS) {
                breadcrumbs.removeFirst()
            }
        }
        persistBreadcrumbs()
    }

    fun recordError(tag: String, error: String) {
        lastError = "$tag: ${error.take(400)}"
        crumb("ERR:$tag", error)
    }

    fun recordBindError(error: String?) {
        lastBindError = error?.take(500)
        if (!error.isNullOrBlank()) {
            crumb("ERR:shizuku_bind", error)
        }
    }

    fun recentBreadcrumbs(): List<String> = synchronized(lock) { breadcrumbs.toList() }

    /** Deterministic 0..99 rollout bucket per installation (no personal data). */
    fun installRolloutBucket(context: Context): Int {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var id = prefs.getString(KEY_INSTALL_ID, null)
            if (id.isNullOrBlank()) {
                id = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_INSTALL_ID, id).apply()
            }
            computeRolloutBucket(id)
        } catch (_: Throwable) {
            0
        }
    }

    fun computeRolloutBucket(seed: String): Int {
        var hash = 2166136261L.toInt()
        for (ch in seed) {
            hash = hash xor ch.code
            hash *= 16777619
        }
        return abs(hash % 100)
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Throwable) {
            true
        }
    }

    fun readSystemPropSafe(name: String): String {
        return try {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, name, "") as? String).orEmpty().trim()
        } catch (_: Throwable) {
            ""
        }
    }

    fun detectRomSummary(): String {
        val candidates = listOf(
            "ro.os.version" to "HiOS/XOS",
            "ro.tr_os.version" to "TranssionOS",
            "ro.miui.ui.version.name" to "MIUI/HyperOS",
            "ro.mi.os.version.name" to "HyperOS",
            "ro.build.version.oneui" to "OneUI",
            "ro.build.version.opporom" to "ColorOS",
            "ro.build.version.realmeui" to "RealmeUI",
            "ro.vivo.os.version" to "FuntouchOS",
            "ro.build.version.emui" to "EMUI/MagicOS",
        )
        for ((prop, label) in candidates) {
            val v = readSystemPropSafe(prop)
            if (v.isNotBlank()) return "$label $v"
        }
        return Build.DISPLAY ?: "Stock/Desconocida"
    }

    fun buildReport(
        context: Context,
        title: String,
        reason: String,
        throwable: Throwable? = null,
        extraDetail: String? = null,
    ): String {
        val oem = Diagnostics.detectOem()
        val rom = detectRomSummary()
        val batteryIgnored = try {
            if (isBatteryOptimizationIgnored(context)) "Sin restricciones" else "RESTRINGIDA (ahorro activo)"
        } catch (_: Throwable) {
            "Desconocido"
        }
        val abis = try {
            Build.SUPPORTED_ABIS?.joinToString(", ") ?: "?"
        } catch (_: Throwable) {
            "?"
        }
        val crumbs = synchronized(lock) { breadcrumbs.toList() }
        val logText = if (crumbs.isEmpty()) readPersistedLog(context) else crumbs.joinToString("\n")

        val report = buildString {
            append("=== DROIDPULSE REPORTE DE ERROR ===\n")
            append("Estado: $title\n")
            append("Posible causa: $reason\n")
            append("App: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})\n")
            append("Equipo: ${Build.BRAND} / ${Build.MANUFACTURER} / ${Build.MODEL} (${Build.DEVICE})\n")
            append("OEM detectado: ${oem.displayName}\n")
            append("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            append("ROM: $rom\n")
            append("Build: ${Build.DISPLAY}\n")
            append("ABI: $abis\n")
            append("Batería app: $batteryIgnored\n")
            append("Shizuku: $lastShizukuStatus\n")
            if (!lastBindError.isNullOrBlank()) {
                append("Error bind Shizuku: $lastBindError\n")
            }
            if (!lastError.isNullOrBlank()) {
                append("Último error: $lastError\n")
            }
            if (!extraDetail.isNullOrBlank()) {
                append("\n--- Detalle ---\n")
                append(extraDetail.trim().take(1200)).append('\n')
            }
            if (throwable != null) {
                append("\n--- Excepción ---\n")
                append("${throwable.javaClass.name}: ${throwable.message}\n")
                append(throwable.stackTrace.take(20).joinToString("\n")).append('\n')
                throwable.cause?.let { cause ->
                    append("Caused by: ${cause.javaClass.name}: ${cause.message}\n")
                    append(cause.stackTrace.take(10).joinToString("\n")).append('\n')
                }
            }
            if (logText.isNotBlank()) {
                append("\n--- Pasos previos (breadcrumbs) ---\n")
                append(logText.takeLast(2200)).append('\n')
            }
        }
        return clampReport(report)
    }

    fun saveCrashReport(context: Context, report: String) {
        try {
            File(context.filesDir, CRASH_FILE_NAME).writeText(clampReport(report), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    fun readAndClearCrashReport(context: Context): String? {
        return try {
            val file = File(context.filesDir, CRASH_FILE_NAME)
            if (!file.exists()) return null
            val text = file.readText(Charsets.UTF_8).trim()
            file.delete()
            text.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    fun clampReport(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length <= MAX_REPORT_CHARS) {
            trimmed
        } else {
            trimmed.substring(0, MAX_REPORT_CHARS) + "\n...[reporte recortado]"
        }
    }

    private fun persistBreadcrumbs() {
        val ctx = appContext ?: return
        val snapshot = synchronized(lock) { breadcrumbs.joinToString("\n") }
        synchronized(fileLock) {
            try {
                File(ctx.filesDir, LOG_FILE_NAME).writeText(snapshot, Charsets.UTF_8)
            } catch (_: Throwable) {
            }
        }
    }

    private fun loadPersistedTail(context: Context) {
        try {
            val file = File(context.filesDir, LOG_FILE_NAME)
            if (!file.exists()) return
            val lines = file.readText(Charsets.UTF_8).lines().filter { it.isNotBlank() }.takeLast(12)
            synchronized(lock) {
                breadcrumbs.clear()
                lines.forEach { breadcrumbs.addLast("[prev] $it") }
            }
        } catch (_: Throwable) {
        }
    }

    private fun readPersistedLog(context: Context): String {
        return try {
            val file = File(context.filesDir, LOG_FILE_NAME)
            if (file.exists()) file.readText(Charsets.UTF_8) else ""
        } catch (_: Throwable) {
            ""
        }
    }
}
