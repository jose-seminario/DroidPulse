package com.droidpulse.mobile

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

data class BloatRule(
    val pkg: String,
    val label: String,
    val level: String,
    val description: String,
    val estRamMb: Int,
    val estStorageMb: Int,
)

data class KnownGame(val pkg: String, val name: String, val icon: String)

data class BloatDb(
    val version: String,
    val rules: List<BloatRule>,
    val games: List<KnownGame>,
)

data class ProcessMetric(val pkg: String, val ramMb: Double, val isProtected: Boolean)

data class ClassifiedApp(
    val pkg: String,
    val label: String,
    val description: String,
    val level: String,
    val liveRamMb: Double,
    val estRamMb: Int,
    val estStorageMb: Int,
    val isSystem: Boolean,
)

data class LiveMetrics(
    val ramTotalMb: Double,
    val ramAvailableMb: Double,
    val storageTotalGb: Double,
    val storageFreeGb: Double,
    val batteryLevel: Int,
    val temperatureC: Double,
    val topProcesses: List<ProcessMetric>,
)

data class Radiography(
    val brand: String,
    val model: String,
    val androidVersion: String,
    val metrics: LiveMetrics,
    val apps: List<ClassifiedApp>,
    val games: List<KnownGame>,
    val userPackages: List<String>,
    val disabledPackages: List<String>,
    val greenCount: Int,
    val yellowCount: Int,
    val redCount: Int,
    val dbVersion: String,
)

data class SecurityFinding(
    val pkg: String,
    val installer: String,
    val isSideloaded: Boolean,
    val riskLevel: String,
    val permissions: List<String>,
    val summary: String,
)

data class BackupSnapshot(
    val id: String,
    val label: String,
    val createdAt: String,
    val modifiedPackages: List<String>,
    val restoreDisplay: Boolean,
    val prevWmSize: String,
    val prevWmDensity: String,
    val prevAnimWindow: String,
    val prevAnimTransition: String,
    val prevAnimAnimator: String,
)

data class PingReport(
    val targetHost: String,
    val minMs: Double,
    val avgMs: Double,
    val maxMs: Double,
    val jitterMs: Double,
    val packetLossPct: Double,
    val samples: List<Double>,
)

data class NetworkStatus(
    val privateDnsMode: String,
    val privateDnsHost: String,
    val restrictBackground: Boolean,
    val wifiSleepPolicy: String,
)

data class UnusedAppInfo(
    val pkg: String,
    val label: String,
    val ageDays: Int,
    val ageLabel: String,
    val sizeMb: Double,
    val sizeLabel: String,
)

enum class BackgroundProfile(val label: String, val bucket: String, val bgOp: String, val wakeOp: String) {
    NORMAL("Normal", "active", "allow", "allow"),
    SAVER("Ahorro", "rare", "ignore", "allow"),
    FREEZE("Pausar", "restricted", "ignore", "ignore"),
}

data class WakeupAppInfo(
    val pkg: String,
    val label: String,
    val count: Int,
    val detail: String,
)

data class AuditIssue(
    val id: String,
    val title: String,
    val detail: String,
    val severity: String, // "high" | "warn" | "info"
    val canFix: Boolean,
)

data class ProcessLimitsStatus(
    val maxCachedProcesses: String,
    val maxPhantomProcesses: String,
    val ramTotalMb: Double,
    val swapTotalMb: Double,
    val virtualRamWarning: Boolean,
)

data class LowEndTweaksStatus(
    val blursDisabled: Boolean,
    val hiddenScansOff: Boolean,
    val mobileDataAlwaysOnOff: Boolean,
    val peakRefreshRate: String,
    val stayAwakeCharging: Boolean,
    val autoDndInGame: Boolean,
    val fixedBrightnessInGame: Boolean,
)

class OptimizerEngine(
    private val context: Context,
    private val shell: ShizukuShell,
) {
    private val backupsDir: File
        get() = File(context.filesDir, "backups").apply { mkdirs() }

    private val activeTurboFile: File
        get() = File(context.filesDir, "active_turbo_id.txt")

    fun saveActiveTurboId(backupId: String?) {
        try {
            if (backupId.isNullOrBlank()) {
                if (activeTurboFile.exists()) activeTurboFile.delete()
            } else {
                activeTurboFile.writeText(backupId.trim())
            }
        } catch (_: Throwable) {
        }
    }

    fun loadActiveTurboSnapshot(): BackupSnapshot? {
        return try {
            if (!activeTurboFile.exists()) return null
            val id = activeTurboFile.readText().trim()
            if (id.isBlank()) return null
            listBackups().firstOrNull { it.id == id }
        } catch (_: Throwable) {
            null
        }
    }

    fun hasDisplayOverrideActive(): Boolean {
        val out = shell.exec("wm", "size").stdout
        val dens = shell.exec("wm", "density").stdout
        return out.contains("Override size") || dens.contains("Override density")
    }

    fun emergencyResetDisplayAndAnimations(knownGames: List<String> = emptyList()): String {
        val activeProfId = ProfileManager(context).activeProfileId()
        val anim = QuickProfile.entries.firstOrNull { it.id == activeProfId }?.animScale ?: "1.0"
        shell.exec("wm", "size", "reset")
        shell.exec("wm", "density", "reset")
        shell.exec("settings", "put", "global", "window_animation_scale", anim)
        shell.exec("settings", "put", "global", "transition_animation_scale", anim)
        shell.exec("settings", "put", "global", "animator_duration_scale", anim)
        for (pkg in knownGames) {
            if (Safety.isValidPackageName(pkg)) {
                resetPerGameDownscale(pkg)
            }
        }
        saveActiveTurboId(null)
        return "Pantalla (100% nativa) y animaciones restauradas."
    }

    /**
     * Real local device telemetry available even BEFORE Shizuku is started.
     * Every subsystem is isolated in try/catch so OEM framework quirks
     * (Xiaomi MIUI/HyperOS broadcast hooks, custom ROMs) can NEVER crash startup.
     */
    fun readLocalMetrics(): LiveMetrics {
        var ramTotalMb = 0.0
        var ramAvailMb = 0.0
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                ramTotalMb = (mi.totalMem / 1_048_576.0).roundToInt().toDouble()
                ramAvailMb = (mi.availMem / 1_048_576.0).roundToInt().toDouble()
            }
        } catch (_: Throwable) {
        }

        var storageTotalGb = 0.0
        var storageFreeGb = 0.0
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            storageTotalGb = (((stat.totalBytes / 1_073_741_824.0) * 10.0).roundToInt()) / 10.0
            storageFreeGb = (((stat.availableBytes / 1_073_741_824.0) * 10.0).roundToInt()) / 10.0
        } catch (_: Throwable) {
        }

        var level = 0
        var tempC = 0.0
        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val intent = if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(null, filter)
            }
            if (intent != null) {
                val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (rawLevel >= 0) {
                    level = ((rawLevel * 100f) / scale).roundToInt().coerceIn(0, 100)
                }
                val tempRaw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                if (tempRaw > 0) {
                    tempC = (((tempRaw / 10.0) * 10.0).roundToInt()) / 10.0
                }
            }
        } catch (_: Throwable) {
            try {
                val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0
                if (cap in 0..100) level = cap
            } catch (_: Throwable) {
            }
        }

        return LiveMetrics(
            ramTotalMb = ramTotalMb,
            ramAvailableMb = ramAvailMb,
            storageTotalGb = storageTotalGb,
            storageFreeGb = storageFreeGb,
            batteryLevel = level,
            temperatureC = tempC,
            topProcesses = emptyList(),
        )
    }

    fun loadDatabase(): BloatDb {
        val rawFromCache = try {
            val cachedFile = File(context.filesDir, UpdateManager.RULES_CACHE_FILE)
            if (cachedFile.exists()) {
                val txt = cachedFile.readText(Charsets.UTF_8)
                if (UpdateManager.validateRulesJson(txt) != null) txt else null
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        return try {
            val raw = rawFromCache
                ?: context.assets.open("bloatware_db.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(raw)
            val version = json.optString("version", BuildConfig.VERSION_NAME)
            val rulesArr = json.optJSONArray("rules") ?: JSONArray()
            val rules = mutableListOf<BloatRule>()
            for (i in 0 until rulesArr.length()) {
                val r = rulesArr.optJSONObject(i) ?: continue
                val pkg = r.optString("package", "")
                if (pkg.isBlank()) continue
                val rawLevel = r.optString("level", "yellow").trim().lowercase()
                val normLevel = if (rawLevel in setOf("green", "yellow", "orange", "red")) rawLevel else "yellow"
                rules.add(
                    BloatRule(
                        pkg = pkg,
                        label = r.optString("label", pkg),
                        level = normLevel,
                        description = r.optString("description", ""),
                        estRamMb = r.optInt("est_ram_mb", 0),
                        estStorageMb = r.optInt("est_storage_mb", 0),
                    )
                )
            }
            val gamesArr = json.optJSONArray("games") ?: JSONArray()
            val games = mutableListOf<KnownGame>()
            for (i in 0 until gamesArr.length()) {
                val g = gamesArr.optJSONObject(i) ?: continue
                val pkg = g.optString("package", "")
                if (pkg.isBlank()) continue
                games.add(
                    KnownGame(
                        pkg = pkg,
                        name = g.optString("name", pkg),
                        icon = g.optString("icon", "🎮"),
                    )
                )
            }
            BloatDb(version, rules, games)
        } catch (_: Throwable) {
            BloatDb("1.1.2", emptyList(), emptyList())
        }
    }

    fun getDynamicProtected(): Set<String> {
        val set = mutableSetOf<String>()
        val ime = shell.exec("settings", "get", "secure", "default_input_method")
        if (ime.ok) {
            val pkg = ime.stdout.trim().substringBefore('/')
            if (Safety.isValidPackageName(pkg)) set.add(pkg)
        }
        val home = shell.exec(
            "cmd", "package", "resolve-activity", "--brief",
            "-c", "android.intent.category.HOME",
            "-a", "android.intent.action.MAIN"
        )
        if (home.ok) {
            home.stdout.lines().forEach { line ->
                val pkg = line.trim().substringBefore('/')
                if (Safety.isValidPackageName(pkg) && !pkg.startsWith("priority")) set.add(pkg)
            }
        }
        return set
    }

    private fun readProcessRamMap(): Map<String, Double> {
        val ps = shell.exec("ps", "-A", "-o", "RSS,NAME")
        if (ps.ok && ps.stdout.isNotBlank()) {
            val parsed = parsePsRssMap(ps.stdout)
            if (parsed.isNotEmpty()) return parsed
        }
        // Fallback for OEM ROMs (e.g. HiOS/Tecno) where /proc ps is restricted or empty
        val mem = shell.execShell("dumpsys meminfo | sed -n '/Total PSS by process:/,/^$/p' | head -n 80")
        if (mem.stdout.isNotBlank()) {
            val parsed = parseDumpsysMeminfoPss(mem.stdout)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyMap()
    }

    fun oemFamily(): OemFamily = Diagnostics.detectOem()

    fun isXiaomiDevice(): Boolean = Diagnostics.isXiaomi(oemFamily())

    fun isTranssionDevice(): Boolean = oemFamily() == OemFamily.TRANSSION

    fun isBatteryOptimizationIgnored(): Boolean = DiagnosticsLog.isBatteryOptimizationIgnored(context)

    /** Non-destructive check for Xiaomi's extra "USB debugging (Security settings)" toggle. */
    fun checkXiaomiSecurityMissing(): Boolean {
        if (!isXiaomiDevice()) return false
        val current = shell.exec("settings", "get", "global", "window_animation_scale")
        val valStr = current.stdout.trim().takeIf { it.toFloatOrNull() != null } ?: "1.0"
        return !shell.exec("settings", "put", "global", "window_animation_scale", valStr).ok
    }

    fun generateRadiography(onProgress: ((String) -> Unit)? = null): Radiography {
        onProgress?.invoke("Cargando catálogo de reglas...")
        DiagnosticsLog.crumb("radio.start")
        val db = loadDatabase()
        onProgress?.invoke("Leyendo RAM, almacenamiento y batería...")
        val local = readLocalMetrics()
        onProgress?.invoke("Detectando teclado y launcher protegidos...")
        val protected = getDynamicProtected()
        onProgress?.invoke("Midiendo consumo real de procesos...")
        val ramMap = readProcessRamMap()
        val topProcesses = ramMap.entries
            .filter { it.value >= 10.0 }
            .map { ProcessMetric(it.key, it.value, Safety.isHardProtected(it.key, protected) != null) }
            .sortedByDescending { it.ramMb }
            .take(15)

        val metrics = local.copy(topProcesses = topProcesses)

        onProgress?.invoke("Listando apps instaladas...")
        val sysRes = shell.exec("pm", "list", "packages", "-s")
        if (!sysRes.ok || sysRes.stdout.isBlank()) {
            throw IllegalStateException(sysRes.stderr.ifBlank { "No se pudo leer la lista de apps del sistema." })
        }
        val sysSet = sysRes.stdout.lines()
            .mapNotNull { line ->
                if (line.startsWith("package:")) line.removePrefix("package:").trim().takeIf { it.isNotEmpty() } else null
            }
            .toSet()
        if (sysSet.isEmpty()) {
            throw IllegalStateException("La lista de apps del sistema llegó vacía.")
        }

        val enabledRes = shell.exec("pm", "list", "packages", "-e")
        if (!enabledRes.ok || enabledRes.stdout.isBlank()) {
            throw IllegalStateException(enabledRes.stderr.ifBlank { "No se pudo leer la lista de apps instaladas." })
        }
        val enabledSet = enabledRes.stdout.lines()
            .mapNotNull { line ->
                if (line.startsWith("package:")) line.removePrefix("package:").trim().takeIf { it.isNotEmpty() } else null
            }
            .toSet()

        val disabledList = shell.exec("pm", "list", "packages", "-d").stdout.lines()
            .mapNotNull { line ->
                if (line.startsWith("package:")) {
                    line.removePrefix("package:").trim().takeIf { Safety.isValidPackageName(it) }
                } else null
            }
            .sorted()

        onProgress?.invoke("Clasificando apps y juegos...")

        val ruleMap = db.rules.associateBy { it.pkg }
        val games = db.games.filter { it.pkg in enabledSet }
        val gamePkgs = games.map { it.pkg }.toSet()

        val userPackages = enabledSet
            .filter { it !in sysSet && Safety.isHardProtected(it, protected) == null }
            .sorted()

        val apps = mutableListOf<ClassifiedApp>()
        var green = 0
        var yellow = 0
        var red = 0

        for (pkg in enabledSet) {
            val isSystem = pkg in sysSet
            val liveRam = ramMap[pkg] ?: 0.0
            val redReason = Safety.isHardProtected(pkg, protected)
            if (redReason != null) {
                red++
                apps.add(ClassifiedApp(pkg, prettyName(pkg), redReason, "red", liveRam, 0, 0, isSystem))
                continue
            }
            val rule = ruleMap[pkg]
            if (rule != null) {
                when (rule.level) {
                    "green" -> green++
                    "yellow", "orange" -> yellow++
                    "red" -> red++
                }
                apps.add(
                    ClassifiedApp(
                        pkg, rule.label, rule.description, rule.level,
                        liveRam, rule.estRamMb, rule.estStorageMb, isSystem
                    )
                )
            } else if (!isSystem && pkg !in gamePkgs) {
                yellow++
                apps.add(
                    ClassifiedApp(
                        pkg, prettyName(pkg),
                        "App de usuario. Puedes pausarla en Modo Juego o deshabilitarla.",
                        "yellow", liveRam, liveRam.roundToInt(), 0, false
                    )
                )
            }
        }

        val order = mapOf("green" to 0, "yellow" to 1, "orange" to 2, "red" to 3)
        apps.sortWith(compareBy<ClassifiedApp> { order[it.level] ?: 9 }.thenByDescending { it.liveRamMb })

        val brandClean = (Build.BRAND ?: "Android").replaceFirstChar { it.uppercase() }
        return Radiography(
            brand = brandClean,
            model = Build.MODEL ?: "Dispositivo",
            androidVersion = Build.VERSION.RELEASE ?: "?",
            metrics = metrics,
            apps = apps,
            games = games,
            userPackages = userPackages,
            disabledPackages = disabledList,
            greenCount = green,
            yellowCount = yellow,
            redCount = red,
            dbVersion = db.version,
        )
    }

    fun createBackup(label: String, packages: List<String>, restoreDisplay: Boolean): BackupSnapshot {
        val sdf = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val id = "bkp_${sdf.format(Date())}"
        val snap = BackupSnapshot(
            id = id,
            label = label,
            createdAt = Date().time.toString(),
            modifiedPackages = packages,
            restoreDisplay = restoreDisplay,
            prevWmSize = if (restoreDisplay) shell.exec("wm", "size").stdout else "",
            prevWmDensity = if (restoreDisplay) shell.exec("wm", "density").stdout else "",
            prevAnimWindow = if (restoreDisplay) shell.exec("settings", "get", "global", "window_animation_scale").stdout.ifBlank { "1.0" } else "1.0",
            prevAnimTransition = if (restoreDisplay) shell.exec("settings", "get", "global", "transition_animation_scale").stdout.ifBlank { "1.0" } else "1.0",
            prevAnimAnimator = if (restoreDisplay) shell.exec("settings", "get", "global", "animator_duration_scale").stdout.ifBlank { "1.0" } else "1.0",
        )
        try {
            val obj = JSONObject().apply {
                put("id", snap.id)
                put("label", snap.label)
                put("createdAt", snap.createdAt)
                put("modifiedPackages", JSONArray(snap.modifiedPackages))
                put("restoreDisplay", snap.restoreDisplay)
                put("prevWmSize", snap.prevWmSize)
                put("prevWmDensity", snap.prevWmDensity)
                put("prevAnimWindow", snap.prevAnimWindow)
                put("prevAnimTransition", snap.prevAnimTransition)
                put("prevAnimAnimator", snap.prevAnimAnimator)
            }
            File(backupsDir, "$id.json").writeText(obj.toString(2))
        } catch (_: Throwable) {
        }
        return snap
    }

    fun listBackups(): List<BackupSnapshot> {
        return try {
            backupsDir.listFiles { f -> f.extension == "json" }
                ?.mapNotNull { file ->
                    try {
                        val obj = JSONObject(file.readText())
                        val arr = obj.optJSONArray("modifiedPackages") ?: JSONArray()
                        val pkgs = (0 until arr.length()).map { arr.getString(it) }
                        BackupSnapshot(
                            id = obj.getString("id"),
                            label = obj.optString("label", "Respaldo"),
                            createdAt = obj.optString("createdAt", "0"),
                            modifiedPackages = pkgs,
                            restoreDisplay = obj.optBoolean("restoreDisplay", false),
                            prevWmSize = obj.optString("prevWmSize", ""),
                            prevWmDensity = obj.optString("prevWmDensity", ""),
                            prevAnimWindow = obj.optString("prevAnimWindow", "1.0"),
                            prevAnimTransition = obj.optString("prevAnimTransition", "1.0"),
                            prevAnimAnimator = obj.optString("prevAnimAnimator", "1.0"),
                        )
                    } catch (_: Throwable) {
                        null
                    }
                }
                ?.sortedByDescending { it.id }
                ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun restoreBackup(backupId: String): String {
        val file = File(backupsDir, "$backupId.json")
        if (!backupId.all { it.isLetterOrDigit() || it == '_' || it == '-' } || !file.exists()) {
            return "No se encontró el respaldo solicitado."
        }
        val obj = JSONObject(file.readText())
        val label = obj.optString("label", "")
        val isGameTurbo = label.contains("Modo Juego")
        val arr = obj.optJSONArray("modifiedPackages") ?: JSONArray()
        var restored = 0
        val failed = mutableListOf<String>()

        for (i in 0 until arr.length()) {
            val pkg = arr.optString(i, "")
            if (!Safety.isValidPackageName(pkg)) continue
            if (isGameTurbo) {
                shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow")
                shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow")
                shell.exec("am", "set-standby-bucket", pkg, "active")
                restored++
                continue
            }
            var ok = false
            val ins = shell.exec("cmd", "package", "install-existing", pkg)
            if (ins.ok && ins.stdout.lowercase().contains("installed") && !ins.stdout.lowercase().contains("doesn't exist")) {
                ok = true
            }
            val en = shell.exec("pm", "enable", pkg)
            val enLow = en.stdout.lowercase()
            if (en.ok && (enLow.contains("enabled") || enLow.contains("new state"))) ok = true
            shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow")
            shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow")
            shell.exec("am", "set-standby-bucket", pkg, "active")
            if (ok) restored++ else failed.add(pkg)
        }

        if (obj.optBoolean("restoreDisplay", false)) {
            restoreDisplay(
                obj.optString("prevWmSize", ""),
                obj.optString("prevWmDensity", ""),
                obj.optString("prevAnimWindow", "1.0"),
                obj.optString("prevAnimTransition", "1.0"),
                obj.optString("prevAnimAnimator", "1.0"),
            )
        } else if (isGameTurbo) {
            val activeProfId = ProfileManager(context).activeProfileId()
            val fallbackAnim = QuickProfile.entries.firstOrNull { it.id == activeProfId }?.animScale ?: "1.0"
            shell.exec("settings", "put", "global", "window_animation_scale", fallbackAnim)
            shell.exec("settings", "put", "global", "transition_animation_scale", fallbackAnim)
            shell.exec("settings", "put", "global", "animator_duration_scale", fallbackAnim)
        }

        if (isGameTurbo) {
            val match = Regex("""\(([^)]+)\)""").find(label)
            val gamePkg = match?.groupValues?.getOrNull(1)
            if (!gamePkg.isNullOrBlank() && Safety.isValidPackageName(gamePkg)) {
                resetPerGameDownscale(gamePkg)
                shell.exec("dumpsys", "deviceidle", "whitelist", "-$gamePkg")
            }
            restoreInGamePrevState()
            saveActiveTurboId(null)
            return "Modo Juego desactivado: $restored app(s) y ajustes restaurados."
        }

        return if (failed.isEmpty()) {
            "Restauradas $restored app(s) correctamente."
        } else {
            "Restauradas $restored app(s). Fallaron: ${failed.joinToString(", ")}"
        }
    }

    private fun deleteBackupQuietly(backupId: String) {
        try {
            val f = File(backupsDir, "$backupId.json")
            if (f.exists()) f.delete()
        } catch (_: Throwable) {
        }
    }

    fun applyCleanup(packages: List<String>): String {
        val protected = getDynamicProtected()
        val before = readLocalMetrics()
        val safe = mutableListOf<String>()
        val failed = mutableListOf<String>()

        for (pkg in packages.distinct()) {
            val err = Safety.assertSafeToModify(pkg, protected)
            if (err != null) failed.add(err) else safe.add(pkg)
        }

        if (safe.isEmpty()) {
            return if (failed.isNotEmpty()) failed.joinToString("\n") else "No hay apps seleccionadas."
        }

        val bkp = createBackup("Respaldo automático antes de limpieza", safe, false)
        val thirdPartyRes = shell.exec("pm", "list", "packages", "-3")
        val thirdPartyKnown = thirdPartyRes.ok && thirdPartyRes.stdout.isNotBlank()
        val thirdParty = if (thirdPartyKnown) {
            thirdPartyRes.stdout.lines()
                .mapNotNull { line ->
                    if (line.startsWith("package:")) line.removePrefix("package:").trim().takeIf { it.isNotEmpty() } else null
                }
                .toSet()
        } else {
            emptySet()
        }

        val removed = mutableListOf<String>()
        for (pkg in safe) {
            // If listing third-party apps failed, default safely to reversible disable-user.
            val primary = if (!thirdPartyKnown || pkg in thirdParty) {
                shell.exec("pm", "disable-user", "--user", "0", pkg)
            } else {
                shell.exec("pm", "uninstall", "-k", "--user", "0", pkg)
            }
            val pMsg = primary.stdout.lowercase()
            val primaryOk = primary.ok && (pMsg.contains("success") || pMsg.contains("disabled"))
            val res = if (!primaryOk && thirdPartyKnown && pkg !in thirdParty) {
                shell.exec("pm", "disable-user", "--user", "0", pkg)
            } else {
                primary
            }
            val msg = res.stdout.lowercase()
            if (res.ok && (msg.contains("success") || msg.contains("disabled"))) {
                removed.add(pkg)
            } else {
                failed.add("$pkg: ${res.bestMessage}")
            }
        }
        if (removed.isEmpty()) {
            deleteBackupQuietly(bkp.id)
        }
        // Never run `am kill-all` on the phone itself because it kills background Shizuku Manager
        // and OEM services; we only modify verified non-protected packages above.
        shell.exec("pm", "trim-caches", "512M")
        val after = readLocalMetrics()
        val gained = (after.ramAvailableMb - before.ramAvailableMb).coerceAtLeast(0.0).roundToInt()

        val sb = StringBuilder()
        sb.append("Limpiadas: ${removed.size} apps • +$gained MB RAM disponibles ahora.")
        if (failed.isNotEmpty()) {
            sb.append("\nFallaron (${failed.size}): ${failed.take(3).joinToString(" | ")}")
        }
        return sb.toString()
    }

    fun enableApp(pkg: String): String {
        if (!Safety.isValidPackageName(pkg)) return "Paquete inválido."
        val res = shell.exec("pm", "enable", pkg)
        shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow")
        shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow")
        shell.exec("am", "set-standby-bucket", pkg, "active")
        val outLow = res.stdout.lowercase()
        return if (res.ok && (outLow.contains("enabled") || outLow.contains("new state"))) {
            "Reactivada: $pkg"
        } else {
            "No se pudo reactivar $pkg: ${res.bestMessage}"
        }
    }

    fun boostRam(targets: List<String>): String {
        val protected = getDynamicProtected()
        val before = readLocalMetrics()
        shell.exec("pm", "trim-caches", "512M")
        var stopped = 0
        for (pkg in targets.distinct()) {
            if (Safety.assertSafeToModify(pkg, protected) == null) {
                if (shell.exec("am", "force-stop", pkg).ok) stopped++
            }
        }
        val after = readLocalMetrics()
        val gained = (after.ramAvailableMb - before.ramAvailableMb).coerceAtLeast(0.0).roundToInt()
        return "RAM liberada: +$gained MB disponibles ($stopped apps detenidas sin tocar Shizuku)."
    }

    private fun parseAnim(raw: String): String {
        val t = raw.trim()
        return if (t.toFloatOrNull() != null) t else "1.0"
    }

    private fun restoreDisplay(sizeRaw: String, densRaw: String, aw: String, at: String, aa: String) {
        val ovSize = parseSizePairStatic(sizeRaw, true)
        if (ovSize != null) shell.exec("wm", "size", "${ovSize.first}x${ovSize.second}") else shell.exec("wm", "size", "reset")
        val ovDens = parseDensityStatic(densRaw, true)
        if (ovDens != null) shell.exec("wm", "density", ovDens.toString()) else shell.exec("wm", "density", "reset")
        shell.exec("settings", "put", "global", "window_animation_scale", parseAnim(aw))
        shell.exec("settings", "put", "global", "transition_animation_scale", parseAnim(at))
        shell.exec("settings", "put", "global", "animator_duration_scale", parseAnim(aa))
    }

    fun trimCaches(): String {
        val before = readLocalMetrics()
        shell.exec("pm", "trim-caches", "999G")
        val after = readLocalMetrics()
        val freedMb = ((after.storageFreeGb - before.storageFreeGb) * 1024.0).coerceAtLeast(0.0).roundToInt()
        return if (freedMb > 0) {
            "Caché limpiada: +$freedMb MB de espacio libre real."
        } else {
            "Caché recortada (Android ya tenía el caché al mínimo o el cambio fue menor a 100 MB)."
        }
    }

    /**
     * Reads real last-used timestamps from Android's `dumpsys usagestats` (supporting
     * both epoch ms and Android 9-15 quoted date strings) plus approximate total APK
     * directory sizes (including split APKs) in safe batches.
     */
    fun listUnusedAppsDetailed(
        userPackages: List<String>,
        onProgress: ((String) -> Unit)? = null,
    ): List<UnusedAppInfo> {
        onProgress?.invoke("Revisando cuándo abriste tus apps...")
        val filtered = shell.execShell("dumpsys usagestats | grep -E 'package=.*lastTimeUsed='")
        val out = if (filtered.stdout.isNotBlank()) {
            filtered.stdout
        } else {
            shell.exec("dumpsys", "usagestats").stdout
        }
        val lastUsedMap = parseUsageStatsLastUsed(out)

        val candidates = userPackages
            .filter { Safety.isValidPackageName(it) && it != context.packageName && !it.startsWith("moe.shizuku") }

        val sizeMap = mutableMapOf<String, Double>()
        val chunks = candidates.take(80).chunked(10)
        chunks.forEachIndexed { idx, chunk ->
            onProgress?.invoke("Calculando tamaño (${idx + 1}/${chunks.size})...")
            val script = buildString {
                for (pkg in chunk) {
                    append("p=\$(pm path $pkg 2>/dev/null | head -n 1 | cut -d: -f2); ")
                    append("if [ -n \"\$p\" ]; then d=\"\${p%/*}\"; sz=\$(du -sk \"\$d\" 2>/dev/null | grep -oE '[0-9]+' | head -n 1); ")
                    append("if [ -z \"\$sz\" ]; then sz=\$(du -sk \"\$p\" 2>/dev/null | grep -oE '[0-9]+' | head -n 1); fi; ")
                    append("echo \"DP_SZ:$pkg:\${sz:-0}\"; fi; ")
                }
            }
            val res = shell.execShell(script)
            if (res.stdout.isNotBlank()) {
                sizeMap.putAll(parseApkSizesOutput(res.stdout))
            }
        }

        val now = System.currentTimeMillis()
        val dayMs = 86_400_000L
        return candidates
            .map { pkg ->
                val ts = lastUsedMap[pkg] ?: 0L
                val ageDays = if (ts in 1..now) ((now - ts) / dayMs).toInt() else -1
                val sizeMb = sizeMap[pkg] ?: 0.0
                UnusedAppInfo(
                    pkg = pkg,
                    label = prettyName(pkg),
                    ageDays = ageDays,
                    ageLabel = formatAgeLabel(ageDays),
                    sizeMb = sizeMb,
                    sizeLabel = formatSizeLabel(sizeMb),
                )
            }
            .sortedWith(
                compareBy<UnusedAppInfo> {
                    if (it.ageDays < 0) Int.MAX_VALUE else -it.ageDays
                }.thenByDescending { it.sizeMb }
            )
    }

    fun listUnusedApps(userPackages: List<String>): List<Pair<String, String>> {
        return listUnusedAppsDetailed(userPackages).map { it.pkg to it.ageLabel }
    }

    /** Reversible batch pause (pm disable-user) with automatic backup snapshot. */
    fun disableAppsBatch(packages: List<String>): String {
        val protected = getDynamicProtected()
        val safe = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (pkg in packages.distinct()) {
            val err = Safety.assertSafeToModify(pkg, protected)
            if (err != null) failed.add(err) else safe.add(pkg)
        }
        if (safe.isEmpty()) {
            return if (failed.isNotEmpty()) failed.joinToString("\n") else "No elegiste ninguna app."
        }
        val bkp = createBackup("Apps pausadas (${safe.size})", safe, false)
        var okCount = 0
        for (pkg in safe) {
            val res = shell.exec("pm", "disable-user", "--user", "0", pkg)
            val msg = res.stdout.lowercase()
            if (res.ok && (msg.contains("disabled") || msg.contains("success"))) {
                okCount++
            } else {
                failed.add("$pkg: ${res.bestMessage}")
            }
        }
        if (okCount == 0) {
            deleteBackupQuietly(bkp.id)
        }
        return buildString {
            append("Pausamos $okCount app(s). Puedes reactivarlas cuando quieras en 'Apps pausadas' o en Deshacer.")
            if (failed.isNotEmpty()) append("\nNo pudimos pausar (${failed.size}): ${failed.take(2).joinToString(" | ")}")
        }
    }

    /** Permanent batch uninstall for user-selected third-party apps. */
    fun uninstallAppsBatch(packages: List<String>): String {
        val protected = getDynamicProtected()
        var okCount = 0
        val failed = mutableListOf<String>()
        for (pkg in packages.distinct()) {
            val err = Safety.assertSafeToModify(pkg, protected)
            if (err != null) {
                failed.add(err)
                continue
            }
            val res = shell.exec("pm", "uninstall", pkg)
            if (res.ok && res.stdout.lowercase().contains("success")) {
                okCount++
            } else {
                failed.add("$pkg: ${res.bestMessage}")
            }
        }
        return buildString {
            append("Quitamos $okCount app(s) de tu celular.")
            if (failed.isNotEmpty()) append("\nNo pudimos quitar (${failed.size}): ${failed.take(2).joinToString(" | ")}")
        }
    }

    /**
     * Pre-compiles selected/frequent apps with `speed-profile` (reduces stutters on slow CPUs)
     * and optionally runs Android's safe idle optimization (`bg-dexopt-job`).
     */
    fun optimizeSpeedProfile(
        userPackages: List<String>,
        gamePkg: String = "",
        runBgDexopt: Boolean = false,
        onProgress: ((String) -> Unit)? = null,
    ): String {
        val targets = userPackages
            .filter { Safety.isValidPackageName(it) && it != context.packageName && !it.startsWith("moe.shizuku") }
            .take(8)
        var compiled = 0
        targets.forEachIndexed { idx, pkg ->
            onProgress?.invoke("Acelerando apps (${idx + 1}/${targets.size})...")
            val mode = if (gamePkg.isNotBlank() && pkg == gamePkg) "speed" else "speed-profile"
            val res = shell.exec("cmd", "package", "compile", "-m", mode, pkg)
            if (res.ok) compiled++
        }
        if (gamePkg.isNotBlank() && gamePkg !in targets && Safety.isValidPackageName(gamePkg)) {
            onProgress?.invoke("Optimizando tu juego principal...")
            if (shell.exec("cmd", "package", "compile", "-m", "speed", gamePkg).ok) compiled++
        }
        val bgDone = if (runBgDexopt) {
            onProgress?.invoke("Ejecutando ajuste profundo de Android...")
            shell.exec("cmd", "package", "bg-dexopt-job").ok
        } else {
            false
        }
        return buildString {
            append("Optimizamos $compiled app(s) para que abran con menos tirones.")
            if (runBgDexopt) {
                append(if (bgDone) "\nAjuste profundo completado." else "\nEl ajuste profundo no está disponible en esta versión de Android.")
            }
        }
    }

    // ---- Bloque 2: Background control, cached limits, wakeup alarms & bad-settings auditor ----

    private val prevCachedLimitFile: File
        get() = File(context.filesDir, "prev_cached_limit.txt")

    fun applyAppBackgroundProfile(pkg: String, profile: BackgroundProfile): String {
        val protected = getDynamicProtected()
        val err = Safety.assertSafeToModify(pkg, protected)
        if (err != null) return err

        val bRes = shell.exec("am", "set-standby-bucket", pkg, profile.bucket)
        shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", profile.bgOp)
        shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", profile.bgOp)
        shell.exec("cmd", "appops", "set", pkg, "WAKE_LOCK", profile.wakeOp)
        if (profile == BackgroundProfile.FREEZE) {
            shell.exec("am", "force-stop", pkg)
        }
        val pretty = prettyName(pkg)
        return if (bRes.ok) {
            when (profile) {
                BackgroundProfile.NORMAL -> "$pretty volvió a funcionar normal."
                BackgroundProfile.SAVER -> "$pretty quedó en modo ahorro en segundo plano."
                BackgroundProfile.FREEZE -> "$pretty quedó pausada cuando no la usas."
            }
        } else {
            "Ajuste parcial aplicado a $pretty (${bRes.bestMessage})."
        }
    }

    fun detectWakeupApps(): List<WakeupAppInfo> {
        val statsRes = shell.execShell("dumpsys alarm | sed -n '/Alarm Stats:/,\$p' | grep -E 'u0a|wakeups|running' | head -n 220")
        val raw = statsRes.stdout.ifBlank {
            shell.execShell("dumpsys alarm | grep -E 'u0a.*wakeups|running, [0-9]+ wakeups' | head -n 200").stdout
        }
        if (raw.isBlank()) return emptyList()
        return parseWakeupAlarms(raw)
    }

    fun readProcessLimitsStatus(): ProcessLimitsStatus {
        val cached = shell.exec("device_config", "get", "activity_manager", "max_cached_processes").stdout.trim()
        val phantom = shell.exec("device_config", "get", "activity_manager", "max_phantom_processes").stdout.trim()
        val local = readLocalMetrics()
        val meminfo = shell.exec("cat", "/proc/meminfo").stdout
        var swapTotalMb = 0.0
        for (line in meminfo.lines()) {
            if (line.startsWith("SwapTotal:")) {
                val kb = line.split(Regex("\\s+")).getOrNull(1)?.toDoubleOrNull() ?: 0.0
                swapTotalMb = (kb / 1024.0).roundToInt().toDouble()
                break
            }
        }
        return ProcessLimitsStatus(
            maxCachedProcesses = if (cached.isBlank() || cached == "null") "auto" else cached,
            maxPhantomProcesses = if (phantom.isBlank() || phantom == "null") "auto" else phantom,
            ramTotalMb = local.ramTotalMb,
            swapTotalMb = swapTotalMb,
            virtualRamWarning = isVirtualRamExcessive(local.ramTotalMb, swapTotalMb),
        )
    }

    fun setCachedProcessesLimit(limit: Int?): String {
        if (limit == null) {
            if (!prevCachedLimitFile.exists()) {
                return "El límite de apps en memoria ya estaba en normal."
            }
            val prev = try { prevCachedLimitFile.readText().trim() } catch (_: Throwable) { "delete" }
            val res = if (prev.toIntOrNull() != null) {
                shell.exec("device_config", "put", "activity_manager", "max_cached_processes", prev)
            } else {
                shell.exec("device_config", "delete", "activity_manager", "max_cached_processes")
            }
            try { if (prevCachedLimitFile.exists()) prevCachedLimitFile.delete() } catch (_: Throwable) {}
            return if (res.ok) "Límite de apps en memoria restaurado a normal."
            else "No se pudo restaurar el límite (${res.bestMessage})."
        }
        val current = shell.exec("device_config", "get", "activity_manager", "max_cached_processes").stdout.trim()
        if (!prevCachedLimitFile.exists()) {
            try {
                prevCachedLimitFile.writeText(if (current.isBlank() || current == "null") "delete" else current)
            } catch (_: Throwable) {
            }
        }
        val safeLimit = limit.coerceIn(6, 32)
        val res = shell.exec("device_config", "put", "activity_manager", "max_cached_processes", safeLimit.toString())
        return if (res.ok) "Listo: máximo $safeLimit apps guardadas en memoria (reversible)."
        else "Tu celular bloqueó este cambio (${res.bestMessage})."
    }

    fun auditDeveloperSettings(): List<AuditIssue> {
        val forceMsaa = shell.exec("getprop", "debug.egl.force_msaa").stdout.trim()
        val alwaysFinish = shell.exec("settings", "get", "global", "always_finish_activities").stdout.trim()
        val animW = shell.exec("settings", "get", "global", "window_animation_scale").stdout.trim()
        val animT = shell.exec("settings", "get", "global", "transition_animation_scale").stdout.trim()
        val animA = shell.exec("settings", "get", "global", "animator_duration_scale").stdout.trim()
        val logSize = shell.exec("getprop", "persist.logd.size").stdout.trim()
        val limits = readProcessLimitsStatus()

        return evaluateAuditIssues(
            forceMsaa = forceMsaa,
            alwaysFinishActivities = alwaysFinish,
            animWindow = animW,
            animTransition = animT,
            animAnimator = animA,
            maxCachedProcesses = limits.maxCachedProcesses,
            maxPhantomProcesses = limits.maxPhantomProcesses,
            logBufferSize = logSize,
            ramTotalMb = limits.ramTotalMb,
            swapTotalMb = limits.swapTotalMb,
        )
    }

    fun fixAuditIssue(issueId: String): String {
        return when (issueId) {
            "always_finish" -> {
                val r = shell.exec("settings", "put", "global", "always_finish_activities", "0")
                if (r.ok) "Corregido: tus apps y juegos ya no se cerrarán al cambiar de ventana."
                else "No pudimos corregirlo automáticamente (${r.bestMessage})."
            }
            "slow_animations" -> {
                val r1 = shell.exec("settings", "put", "global", "window_animation_scale", "0.5")
                shell.exec("settings", "put", "global", "transition_animation_scale", "0.5")
                shell.exec("settings", "put", "global", "animator_duration_scale", "0.5")
                if (r1.ok) "Listo: animaciones ajustadas a 0.5x (se siente más rápido)."
                else "No pudimos ajustar las animaciones (${r1.bestMessage})."
            }
            "low_cached_limit" -> {
                val r = shell.exec("device_config", "delete", "activity_manager", "max_cached_processes")
                try { if (prevCachedLimitFile.exists()) prevCachedLimitFile.delete() } catch (_: Throwable) {}
                if (r.ok) "Corregido: límite de apps en memoria devuelto a automático."
                else "No pudimos quitar el límite (${r.bestMessage})."
            }
            "msaa" -> {
                val r = shell.exec("setprop", "debug.egl.force_msaa", "false")
                if (r.ok) "Desactivamos Forzar 4x MSAA para recuperar fluidez."
                else "Desactívalo manualmente en Opciones de desarrollador → Forzar 4x MSAA."
            }
            else -> "Este aviso se revisa manualmente en Ajustes de tu celular."
        }
    }

    // ---- Bloque 3: Real Developer Options tweaks for low-end phones (100% reversible) ----

    private val gamePrefs by lazy {
        context.getSharedPreferences("dp_game_prefs", Context.MODE_PRIVATE)
    }

    private val inGameRollbackFile: File
        get() = File(context.filesDir, "prev_ingame_state.json")

    private val lowEndRollbackFile: File
        get() = File(context.filesDir, "prev_low_end_tweaks.json")

    fun isAutoDndInGame(): Boolean = gamePrefs.getBoolean("auto_dnd_in_game", true)

    fun setAutoDndInGame(enabled: Boolean) {
        gamePrefs.edit().putBoolean("auto_dnd_in_game", enabled).apply()
    }

    fun isFixedBrightnessInGame(): Boolean = gamePrefs.getBoolean("fixed_brightness_in_game", false)

    fun setFixedBrightnessInGame(enabled: Boolean) {
        gamePrefs.edit().putBoolean("fixed_brightness_in_game", enabled).apply()
    }

    private fun saveInGamePrevState(applyDnd: Boolean, applyBrightness: Boolean) {
        if (!applyDnd && !applyBrightness) return
        try {
            if (inGameRollbackFile.exists()) return
            val obj = JSONObject().apply {
                put("appliedDnd", applyDnd)
                put("appliedBrightness", applyBrightness)
                if (applyDnd) {
                    put("zenMode", shell.exec("settings", "get", "global", "zen_mode").stdout.trim())
                }
                if (applyBrightness) {
                    put("brightnessMode", shell.exec("settings", "get", "system", "screen_brightness_mode").stdout.trim())
                }
            }
            inGameRollbackFile.writeText(obj.toString())
        } catch (_: Throwable) {
        }
    }

    private fun restoreInGamePrevState() {
        try {
            if (!inGameRollbackFile.exists()) return
            val obj = JSONObject(inGameRollbackFile.readText())
            if (obj.optBoolean("appliedDnd", true)) {
                val zen = obj.optString("zenMode", "0").trim()
                val dndMode = when (zen) {
                    "1" -> "priority"
                    "2" -> "none"
                    "3" -> "alarms"
                    else -> "off"
                }
                val r = shell.exec("cmd", "notification", "set_dnd", dndMode)
                if (!r.ok) {
                    val fallbackZen = if (zen.toIntOrNull() != null) zen else "0"
                    shell.exec("settings", "put", "global", "zen_mode", fallbackZen)
                }
            }
            if (obj.optBoolean("appliedBrightness", true)) {
                val bMode = obj.optString("brightnessMode", "").trim()
                if (bMode == "0" || bMode == "1") {
                    shell.exec("settings", "put", "system", "screen_brightness_mode", bMode)
                }
            }
            inGameRollbackFile.delete()
        } catch (_: Throwable) {
        }
    }

    private fun saveLowEndPrevKey(key: String, value: String) {
        try {
            val obj = if (lowEndRollbackFile.exists()) {
                JSONObject(lowEndRollbackFile.readText())
            } else {
                JSONObject()
            }
            if (!obj.has(key)) {
                obj.put(key, value)
                lowEndRollbackFile.writeText(obj.toString())
            }
        } catch (_: Throwable) {
        }
    }

    fun readLowEndTweaksStatus(): LowEndTweaksStatus {
        val blurs = shell.exec("settings", "get", "global", "disable_window_blurs").stdout.trim()
        val wifiScan = shell.exec("settings", "get", "global", "wifi_scan_always_enabled").stdout.trim()
        val bleScan = shell.exec("settings", "get", "global", "ble_scan_always_enabled").stdout.trim()
        val mobileAlways = shell.exec("settings", "get", "global", "mobile_data_always_on").stdout.trim()
        val peakHz = shell.exec("settings", "get", "system", "peak_refresh_rate").stdout.trim()
        val stayAwake = shell.exec("settings", "get", "global", "stay_on_while_plugged_in").stdout.trim()
        return parseLowEndTweaksStatus(
            blurs = blurs,
            wifiScan = wifiScan,
            bleScan = bleScan,
            mobileAlways = mobileAlways,
            peakHz = peakHz,
            stayAwake = stayAwake,
            autoDnd = isAutoDndInGame(),
            fixedBrightness = isFixedBrightnessInGame(),
        )
    }

    fun setWindowBlursDisabled(disable: Boolean): String {
        if (Build.VERSION.SDK_INT < 31) {
            return "Tu versión de Android no usa este ajuste de desenfoques (disponible desde Android 12)."
        }
        val prev = shell.exec("settings", "get", "global", "disable_window_blurs").stdout.trim()
        saveLowEndPrevKey("disable_window_blurs", prev)
        val res = shell.exec("settings", "put", "global", "disable_window_blurs", if (disable) "1" else "0")
        return if (res.ok) {
            if (disable) "Listo: desenfoques apagados (alivia bastante la pantalla en gama baja)."
            else "Desenfoques del sistema activados de nuevo."
        } else {
            "Tu celular bloqueó este cambio (${res.bestMessage})."
        }
    }

    fun setHiddenScansDisabled(disable: Boolean): String {
        if (!disable) {
            return try {
                val obj = if (lowEndRollbackFile.exists()) JSONObject(lowEndRollbackFile.readText()) else null
                fun restoreOrDefault(key: String, fallback: String?) {
                    val saved = obj?.takeIf { it.has(key) }?.optString(key, "")?.trim()
                    if (!saved.isNullOrBlank() && saved != "null") {
                        shell.exec("settings", "put", "global", key, saved)
                    } else if (fallback == null) {
                        shell.exec("settings", "delete", "global", key)
                    } else {
                        shell.exec("settings", "put", "global", key, fallback)
                    }
                }
                restoreOrDefault("wifi_scan_always_enabled", "1")
                restoreOrDefault("ble_scan_always_enabled", "1")
                restoreOrDefault("mobile_data_always_on", null)
                "Escaneos en segundo plano restaurados."
            } catch (_: Throwable) {
                shell.exec("settings", "put", "global", "wifi_scan_always_enabled", "1")
                shell.exec("settings", "put", "global", "ble_scan_always_enabled", "1")
                shell.exec("settings", "delete", "global", "mobile_data_always_on")
                "Escaneos en segundo plano restaurados."
            }
        }
        saveLowEndPrevKey("wifi_scan_always_enabled", shell.exec("settings", "get", "global", "wifi_scan_always_enabled").stdout.trim())
        saveLowEndPrevKey("ble_scan_always_enabled", shell.exec("settings", "get", "global", "ble_scan_always_enabled").stdout.trim())
        saveLowEndPrevKey("mobile_data_always_on", shell.exec("settings", "get", "global", "mobile_data_always_on").stdout.trim())
        val r1 = shell.exec("settings", "put", "global", "wifi_scan_always_enabled", "0")
        val r2 = shell.exec("settings", "put", "global", "ble_scan_always_enabled", "0")
        val r3 = shell.exec("settings", "put", "global", "mobile_data_always_on", "0")
        return if (r1.ok || r2.ok || r3.ok) {
            "Listo: escaneos ocultos de Wi-Fi, Bluetooth y datos paralelos apagados."
        } else {
            "No pudimos cambiar los escaneos ocultos (${r1.bestMessage})."
        }
    }

    fun setRefreshRatePreset(preset: String): String {
        saveLowEndPrevKey("peak_refresh_rate", shell.exec("settings", "get", "system", "peak_refresh_rate").stdout.trim())
        saveLowEndPrevKey("min_refresh_rate", shell.exec("settings", "get", "system", "min_refresh_rate").stdout.trim())
        val (peak, min) = refreshRateValuesForPreset(preset)
        return if (peak == null) {
            shell.exec("settings", "delete", "system", "peak_refresh_rate")
            shell.exec("settings", "delete", "system", "min_refresh_rate")
            "Frecuencia de pantalla en automático."
        } else {
            val r1 = shell.exec("settings", "put", "system", "peak_refresh_rate", peak)
            shell.exec("settings", "put", "system", "min_refresh_rate", min ?: peak)
            if (r1.ok) "Frecuencia fijada en ${preset} Hz (si tu pantalla lo soporta)."
            else "Tu celular bloqueó cambiar los Hz (${r1.bestMessage})."
        }
    }

    fun setStayAwakeWhileCharging(enabled: Boolean): String {
        saveLowEndPrevKey("stay_on_while_plugged_in", shell.exec("settings", "get", "global", "stay_on_while_plugged_in").stdout.trim())
        val valStr = if (enabled) "3" else "0"
        val res = shell.exec("settings", "put", "global", "stay_on_while_plugged_in", valStr)
        return if (res.ok) {
            if (enabled) "La pantalla seguirá encendida mientras el celular cargue."
            else "Apagado de pantalla vuelto a normal."
        } else {
            "No pudimos cambiar este ajuste (${res.bestMessage})."
        }
    }

    fun runStorageTrim(): String {
        val res = shell.exec("sm", "fstrim")
        return if (res.ok) {
            "Optimización interna de almacenamiento completada."
        } else {
            "Tu celular restringe TRIM manual en este modelo (${res.bestMessage}). Android lo hace automáticamente al cargar."
        }
    }

    fun restoreAllLowEndTweaks(): String {
        if (!lowEndRollbackFile.exists()) {
            return "Tus ajustes ya estaban en sus valores originales."
        }
        try {
            val obj = JSONObject(lowEndRollbackFile.readText())
            fun restoreKey(ns: String, key: String) {
                if (!obj.has(key)) return
                if (key == "disable_window_blurs" && Build.VERSION.SDK_INT < 31) return
                val v = obj.optString(key, "").trim()
                if (v.isBlank() || v == "null") shell.exec("settings", "delete", ns, key)
                else shell.exec("settings", "put", ns, key, v)
            }
            restoreKey("global", "disable_window_blurs")
            restoreKey("global", "wifi_scan_always_enabled")
            restoreKey("global", "ble_scan_always_enabled")
            restoreKey("global", "mobile_data_always_on")
            restoreKey("system", "peak_refresh_rate")
            restoreKey("system", "min_refresh_rate")
            restoreKey("global", "stay_on_while_plugged_in")
            lowEndRollbackFile.delete()
        } catch (_: Throwable) {
        }
        return "Todos los ajustes de gama baja volvieron a como estaban."
    }

    // ---- Bloque 4: 1-tap quick profiles (Diario / Gamer / Batería) with rollback ----

    private val quickProfileRollbackFile: File
        get() = File(context.filesDir, "prev_quick_profile.json")

    fun applyQuickProfile(profile: QuickProfile): String {
        try {
            if (!quickProfileRollbackFile.exists()) {
                val obj = JSONObject().apply {
                    put("animW", shell.exec("settings", "get", "global", "window_animation_scale").stdout.trim())
                    put("animT", shell.exec("settings", "get", "global", "transition_animation_scale").stdout.trim())
                    put("animA", shell.exec("settings", "get", "global", "animator_duration_scale").stdout.trim())
                    put("wifiSleep", shell.exec("settings", "get", "global", "wifi_sleep_policy").stdout.trim())
                }
                quickProfileRollbackFile.writeText(obj.toString())
            }
        } catch (_: Throwable) {
        }

        shell.exec("settings", "put", "global", "window_animation_scale", profile.animScale)
        shell.exec("settings", "put", "global", "transition_animation_scale", profile.animScale)
        shell.exec("settings", "put", "global", "animator_duration_scale", profile.animScale)
        setWindowBlursDisabled(profile.disableBlurs)
        setHiddenScansDisabled(profile.disableHiddenScans)
        // Avoid capping cached apps on phones with plenty of RAM (>4.8 GB) in Daily profile.
        val ramMb = readLocalMetrics().ramTotalMb
        if (profile != QuickProfile.DAILY || ramMb in 1.0..4800.0) {
            setCachedProcessesLimit(profile.cachedLimit)
        }
        setRefreshRatePreset(profile.refreshPreset)
        shell.exec("settings", "put", "global", "wifi_sleep_policy", if (profile.wifiAwake) "2" else "0")

        if (profile == QuickProfile.GAMER) {
            shell.exec("pm", "trim-caches", "512M")
        }

        return "Perfil ${profile.label} activado: ${profile.subtitle}."
    }

    fun restoreQuickProfile(): String {
        try {
            if (quickProfileRollbackFile.exists()) {
                val obj = JSONObject(quickProfileRollbackFile.readText())
                shell.exec("settings", "put", "global", "window_animation_scale", parseAnim(obj.optString("animW", "1.0")))
                shell.exec("settings", "put", "global", "transition_animation_scale", parseAnim(obj.optString("animT", "1.0")))
                shell.exec("settings", "put", "global", "animator_duration_scale", parseAnim(obj.optString("animA", "1.0")))
                val ws = obj.optString("wifiSleep", "0").trim()
                shell.exec("settings", "put", "global", "wifi_sleep_policy", if (ws in setOf("0", "1", "2")) ws else "0")
                quickProfileRollbackFile.delete()
            } else {
                shell.exec("settings", "put", "global", "window_animation_scale", "1.0")
                shell.exec("settings", "put", "global", "transition_animation_scale", "1.0")
                shell.exec("settings", "put", "global", "animator_duration_scale", "1.0")
                shell.exec("settings", "put", "global", "wifi_sleep_policy", "0")
            }
        } catch (_: Throwable) {
        }
        setCachedProcessesLimit(null)
        restoreAllLowEndTweaks()
        return "Tu celular volvió al perfil normal."
    }

    /** Launches the selected game immediately after boosting (Android intent + safe shell fallback). */
    fun launchGame(gamePkg: String): Boolean {
        if (gamePkg.isBlank() || !Safety.isValidPackageName(gamePkg)) return false
        try {
            val intent = context.packageManager.getLaunchIntentForPackage(gamePkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                context.startActivity(intent)
                DiagnosticsLog.crumb("game.launch.intent", gamePkg)
                return true
            }
        } catch (t: Throwable) {
            DiagnosticsLog.recordError("game.launch.intent", "$gamePkg: ${t.message}")
        }
        return try {
            val res = shell.exec("monkey", "-p", gamePkg, "-c", "android.intent.category.LAUNCHER", "1")
            DiagnosticsLog.crumb("game.launch.monkey", "$gamePkg ok=${res.ok}")
            res.ok
        } catch (_: Throwable) {
            false
        }
    }

    private fun applyPerGameDownscale(gamePkg: String, clampedPct: Int): String? {
        if (Build.VERSION.SDK_INT < 31 ||
            gamePkg.isBlank() ||
            !Safety.isValidPackageName(gamePkg) ||
            UpdateManager(context).isFeatureDisabled("per_game_downscale")
        ) {
            return null
        }
        val primaryFactor = downscaleFactorForPercent(clampedPct)
        val fallbackFactor = fallbackFactorForPercent(clampedPct)

        // 1) Configure game_overlay intervention for Android 12+ GameManagerService
        val overlayCfg = "mode=2,downscaleFactor=$primaryFactor:mode=3,downscaleFactor=$primaryFactor"
        val ov = shell.exec("device_config", "put", "game_overlay", gamePkg, overlayCfg)

        // 2) Try direct `cmd game downscale` (Android 13+) with primary or 0.1-step fallback
        var cmdOk = false
        val r1 = shell.exec("cmd", "game", "downscale", primaryFactor, gamePkg)
        if (r1.ok && !r1.stdout.lowercase().contains("error") && !r1.stdout.lowercase().contains("unknown")) {
            cmdOk = true
        } else {
            val r2 = shell.exec("cmd", "game", "downscale", fallbackFactor, gamePkg)
            if (r2.ok && !r2.stdout.lowercase().contains("error") && !r2.stdout.lowercase().contains("unknown")) {
                cmdOk = true
            }
        }

        // 3) Activate Performance mode for the game
        val modeRes = shell.exec("cmd", "game", "mode", "performance", gamePkg)
        val mode2Res = if (!modeRes.ok) shell.exec("cmd", "game", "mode", "2", gamePkg) else modeRes

        return if (cmdOk || ov.ok || mode2Res.ok) {
            "$clampedPct% (solo dentro del juego • pantalla del celular intacta)"
        } else {
            null
        }
    }

    private fun resetPerGameDownscale(gamePkg: String) {
        if (!Safety.isValidPackageName(gamePkg)) return
        shell.exec("cmd", "game", "downscale", "disable", gamePkg)
        shell.exec("cmd", "game", "mode", "standard", gamePkg)
        shell.exec("cmd", "game", "mode", "1", gamePkg)
        shell.exec("device_config", "delete", "game_overlay", gamePkg)
    }

    fun activateGameTurbo(
        gamePkg: String,
        scalePct: Int,
        pausePkgs: List<String>,
        allowGlobalScreenFallback: Boolean = false,
    ): Pair<BackupSnapshot, String> {
        val protected = getDynamicProtected()
        val safePause = pausePkgs.distinct().filter { it != gamePkg && Safety.assertSafeToModify(it, protected) == null }
        val clamped = scalePct.coerceIn(60, 100)

        var usedGlobalWm = false
        val backup = createBackup("Respaldo Modo Juego ($gamePkg)", safePause, allowGlobalScreenFallback)
        val warnings = mutableListOf<String>()

        var appliedRes = "100% Nativa"
        if (clamped < 100) {
            // SAFE METHOD 1: Per-game downscaling (Android 12+) — never touches SystemUI, lockscreen, or Shizuku!
            val perGame = applyPerGameDownscale(gamePkg, clamped)
            if (perGame != null) {
                appliedRes = perGame
            } else if (allowGlobalScreenFallback) {
                // OPTIONAL FALLBACK (Android <= 11): 8-pixel aligned + minimum 540px guard
                val sizeOut = shell.exec("wm", "size").stdout
                val densOut = shell.exec("wm", "density").stdout
                val size = parseSizePairStatic(sizeOut, false)
                val dens = parseDensityStatic(densOut, false)
                if (size != null && dens != null) {
                    val (nw, nh) = alignResolutionSafe(size.first, size.second, clamped)
                    if (nw < 540 || size.first <= 720) {
                        warnings.add("Pantalla nativa <=720p: se mantuvo resolución nativa para evitar fallos del sistema.")
                    } else {
                        val nd = ((dens * clamped) / 100).coerceAtLeast(180)
                        val r = shell.exec("wm", "size", "${nw}x${nh}")
                        if (r.ok) {
                            usedGlobalWm = true
                            val dr = shell.exec("wm", "density", nd.toString())
                            if (!dr.ok) warnings.add("DPI: ${dr.bestMessage}")
                            appliedRes = "${nw}x${nh} ($clamped% global)"
                        } else {
                            warnings.add("Resolución: ${r.bestMessage}")
                        }
                    }
                }
            } else {
                appliedRes = if (gamePkg.isBlank()) {
                    "Nativa (elige un juego arriba para escalar al $clamped% sin alterar tu pantalla)"
                } else {
                    "Nativa (Android ${Build.VERSION.RELEASE} no soporta escalado por juego; pantalla protegida)"
                }
            }
        } else if (gamePkg.isNotBlank() && Safety.isValidPackageName(gamePkg)) {
            resetPerGameDownscale(gamePkg)
        }

        listOf(
            "window_animation_scale" to "0.0",
            "transition_animation_scale" to "0.0",
            "animator_duration_scale" to "0.5",
        ).forEach { (k, v) ->
            val r = shell.exec("settings", "put", "global", k, v)
            if (!r.ok) warnings.add("$k: ${r.bestMessage}")
        }

        var paused = 0
        for (pkg in safePause) {
            if (shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "ignore").ok) paused++
            shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "ignore")
            shell.exec("am", "set-standby-bucket", pkg, "restricted")
            shell.exec("am", "force-stop", pkg)
        }
        // NOTE: Do NOT call `am kill-all` here — it kills Shizuku Manager in the background on several ROMs!
        shell.exec("pm", "trim-caches", "999G")

        val compiled = if (gamePkg.isNotBlank() && Safety.isValidPackageName(gamePkg)) {
            shell.exec("cmd", "appops", "set", gamePkg, "RUN_IN_BACKGROUND", "allow")
            shell.exec("cmd", "appops", "set", gamePkg, "RUN_ANY_IN_BACKGROUND", "allow")
            shell.exec("am", "set-standby-bucket", gamePkg, "active")
            shell.exec("dumpsys", "deviceidle", "whitelist", "+$gamePkg")
            val r = shell.exec("cmd", "package", "compile", "-m", "speed", gamePkg)
            r.ok
        } else {
            false
        }

        // Optional in-game comfort toggles (No Molestar + brillo estable) with saved rollback state
        val useDnd = isAutoDndInGame()
        val useBright = isFixedBrightnessInGame()
        saveInGamePrevState(useDnd, useBright)
        if (useDnd) {
            val dnd = shell.exec("cmd", "notification", "set_dnd", "priority")
            if (!dnd.ok) shell.exec("settings", "put", "global", "zen_mode", "1")
        }
        if (useBright) {
            shell.exec("settings", "put", "system", "screen_brightness_mode", "0")
        }

        val finalBackup = if (usedGlobalWm != backup.restoreDisplay) {
            val updated = backup.copy(restoreDisplay = true)
            try {
                val f = File(backupsDir, "${backup.id}.json")
                if (f.exists()) {
                    val obj = JSONObject(f.readText())
                    obj.put("restoreDisplay", true)
                    f.writeText(obj.toString(2))
                }
            } catch (_: Throwable) {
            }
            updated
        } else {
            backup
        }
        saveActiveTurboId(finalBackup.id)

        val msg = buildString {
            append("Turbo activo • Resolución: $appliedRes • $paused apps bloqueadas en 2do plano")
            if (compiled) append(" • Juego optimizado")
            if (warnings.isNotEmpty()) append("\nAvisos: ${warnings.joinToString(" | ")}")
        }
        return finalBackup to msg
    }

    fun deactivateGameTurbo(backup: BackupSnapshot): String {
        if (backup.restoreDisplay) {
            restoreDisplay(
                backup.prevWmSize,
                backup.prevWmDensity,
                backup.prevAnimWindow,
                backup.prevAnimTransition,
                backup.prevAnimAnimator,
            )
        } else {
            val activeProfId = ProfileManager(context).activeProfileId()
            val fallbackAnim = QuickProfile.entries.firstOrNull { it.id == activeProfId }?.animScale ?: "1.0"
            shell.exec("settings", "put", "global", "window_animation_scale", fallbackAnim)
            shell.exec("settings", "put", "global", "transition_animation_scale", fallbackAnim)
            shell.exec("settings", "put", "global", "animator_duration_scale", fallbackAnim)
        }
        for (pkg in backup.modifiedPackages) {
            if (Safety.isValidPackageName(pkg)) {
                shell.exec("cmd", "appops", "set", pkg, "RUN_IN_BACKGROUND", "allow")
                shell.exec("cmd", "appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow")
                shell.exec("am", "set-standby-bucket", pkg, "active")
            }
        }
        val match = Regex("""\(([^)]+)\)""").find(backup.label)
        val gamePkg = match?.groupValues?.getOrNull(1)
        if (!gamePkg.isNullOrBlank() && Safety.isValidPackageName(gamePkg)) {
            resetPerGameDownscale(gamePkg)
            shell.exec("dumpsys", "deviceidle", "whitelist", "-$gamePkg")
        }
        restoreInGamePrevState()
        saveActiveTurboId(null)
        return "Modo Juego desactivado: pantalla, animaciones y apps restauradas."
    }

    fun getNetworkStatus(): NetworkStatus {
        val mode = shell.exec("settings", "get", "global", "private_dns_mode").stdout.trim()
        val host = shell.exec("settings", "get", "global", "private_dns_specifier").stdout.trim()
        val restrict = shell.exec("cmd", "netpolicy", "get", "restrict-background").stdout.lowercase()
        val sleep = shell.exec("settings", "get", "global", "wifi_sleep_policy").stdout.trim()
        return NetworkStatus(
            privateDnsMode = if (mode.isBlank() || mode == "null") "opportunistic" else mode,
            privateDnsHost = if (host == "null") "" else host,
            restrictBackground = restrict.contains("enabled"),
            wifiSleepPolicy = if (sleep.isBlank() || sleep == "null") "0" else sleep,
        )
    }

    fun applyNetworkBoost(dnsPreset: String, gamePkg: String?, restrictBg: Boolean, keepWifiAwake: Boolean): String {
        val warnings = mutableListOf<String>()
        var okCount = 0

        when (dnsPreset) {
            "cloudflare", "adguard", "google" -> {
                val host = when (dnsPreset) {
                    "cloudflare" -> "1dot1dot1dot1.cloudflare-dns.com"
                    "adguard" -> "dns.adguard-dns.com"
                    else -> "dns.google"
                }
                if (shell.exec("settings", "put", "global", "private_dns_mode", "hostname").ok) okCount++ else warnings.add("No se pudo activar DNS privado.")
                if (shell.exec("settings", "put", "global", "private_dns_specifier", host).ok) okCount++ else warnings.add("No se pudo fijar el host DNS.")
            }
            else -> {
                if (shell.exec("settings", "put", "global", "private_dns_mode", "opportunistic").ok) okCount++
                shell.exec("settings", "delete", "global", "private_dns_specifier")
            }
        }

        val sleepVal = if (keepWifiAwake) "2" else "0"
        if (shell.exec("settings", "put", "global", "wifi_sleep_policy", sleepVal).ok) okCount++ else warnings.add("No se pudo ajustar Wi-Fi.")

        if (restrictBg) {
            if (shell.exec("cmd", "netpolicy", "set", "restrict-background", "true").ok) okCount++ else warnings.add("No se pudo activar restrict-background.")
            if (!gamePkg.isNullOrBlank() && Safety.isValidPackageName(gamePkg)) {
                val uidOut = shell.exec("pm", "list", "packages", "-U", gamePkg).stdout
                val uid = uidOut.lines()
                    .firstOrNull { it.startsWith("package:$gamePkg ") }
                    ?.split(Regex("\\s+"))
                    ?.firstOrNull { it.startsWith("uid:") }
                    ?.removePrefix("uid:")
                if (uid != null && uid.all { it.isDigit() }) {
                    if (shell.exec("cmd", "netpolicy", "add", "restrict-background-whitelist", uid).ok) okCount++
                }
            }
        } else {
            if (shell.exec("cmd", "netpolicy", "set", "restrict-background", "false").ok) okCount++
        }

        return if (okCount == 0 && warnings.isNotEmpty()) {
            warnings.joinToString(" | ")
        } else if (warnings.isEmpty()) {
            "Perfil de red gamer aplicado correctamente."
        } else {
            "Perfil aplicado con avisos: ${warnings.joinToString(" | ")}"
        }
    }

    fun resetNetwork(): String {
        shell.exec("settings", "put", "global", "private_dns_mode", "opportunistic")
        shell.exec("settings", "delete", "global", "private_dns_specifier")
        shell.exec("cmd", "netpolicy", "set", "restrict-background", "false")
        shell.exec("settings", "put", "global", "wifi_sleep_policy", "0")
        return "Red restaurada a valores originales."
    }

    fun measurePing(host: String): Result<PingReport> {
        val h = host.trim()
        if (!Safety.isValidHost(h)) return Result.failure(IllegalArgumentException("Host inválido."))
        val res = shell.exec("ping", "-c", "6", "-W", "2", h)
        val out = res.stdout.ifBlank { res.stderr }
        val samples = mutableListOf<Double>()
        var loss = 0.0
        var sawLossLine = false

        for (line in out.lines()) {
            val idx = line.indexOf("time=")
            if (idx >= 0) {
                val msStr = line.substring(idx + 5).trim().split(Regex("\\s+")).firstOrNull()
                val ms = msStr?.toDoubleOrNull()
                if (ms != null) samples.add(((ms * 10.0).roundToInt()) / 10.0)
            }
            if (line.contains("packet loss")) {
                line.split(Regex("\\s+")).forEach { tok ->
                    if (tok.endsWith('%')) {
                        tok.removeSuffix("%").toDoubleOrNull()?.let {
                            loss = it
                            sawLossLine = true
                        }
                    }
                }
            }
        }
        if (samples.isEmpty()) {
            val detail = if (sawLossLine) {
                "$loss% pérdida"
            } else {
                res.stderr.trim().take(120).ifBlank { "100% pérdida" }
            }
            return Result.failure(Exception("Sin respuesta de $h ($detail). Verifica tu conexión."))
        }
        val min = samples.minOrNull() ?: 0.0
        val max = samples.maxOrNull() ?: 0.0
        val avg = (((samples.sum() / samples.size) * 10.0).roundToInt()) / 10.0
        val jitter = if (samples.size > 1) {
            val diffs = samples.zipWithNext { a, b -> abs(b - a) }.sum()
            (((diffs / (samples.size - 1)) * 10.0).roundToInt()) / 10.0
        } else 0.0

        return Result.success(PingReport(h, min, avg, max, jitter, loss, samples))
    }

    fun scanSecurity(): List<SecurityFinding> {
        val raw = shell.exec("pm", "list", "packages", "-3", "-i").stdout
        val enabledAcc = shell.exec("settings", "get", "secure", "enabled_accessibility_services").stdout
        val findings = mutableListOf<SecurityFinding>()

        val watched = listOf(
            "android.permission.SYSTEM_ALERT_WINDOW" to "Dibujar sobre otras apps",
            "android.permission.BIND_ACCESSIBILITY_SERVICE" to "Control de Accesibilidad",
            "android.permission.READ_SMS" to "Leer SMS / códigos",
            "android.permission.RECEIVE_SMS" to "Interceptar SMS",
            "android.permission.REQUEST_INSTALL_PACKAGES" to "Instalar otras apps",
            "android.permission.READ_CALL_LOG" to "Historial de llamadas",
        )

        val targets = mutableListOf<Triple<String, String, Boolean>>()
        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("package:")) continue
            val parts = trimmed.removePrefix("package:").split(Regex("\\s+"))
            val pkg = parts.firstOrNull() ?: continue
            if (!Safety.isValidPackageName(pkg) || pkg == context.packageName) continue
            val rawInstaller = parts.firstOrNull { it.startsWith("installer=") }?.removePrefix("installer=") ?: "null"
            val isSideloaded = rawInstaller !in Safety.KNOWN_STORES
            val displayInstaller = if (rawInstaller == "null" || rawInstaller.isBlank()) "Sin tienda (APK manual)" else rawInstaller
            targets.add(Triple(pkg, displayInstaller, isSideloaded))
        }

        // Batch 6 packages per shell call filtered to watched permissions to avoid Binder truncation.
        for (chunk in targets.chunked(6)) {
            val script = buildString {
                for ((pkg, _, _) in chunk) {
                    append("echo '===DP_PKG:$pkg==='; ")
                    append("dumpsys package $pkg | grep -E 'SYSTEM_ALERT_WINDOW|REQUEST_INSTALL_PACKAGES|READ_SMS|RECEIVE_SMS|READ_CALL_LOG|BIND_ACCESSIBILITY_SERVICE'; ")
                    append("echo '===DP_OV==='; cmd appops get $pkg SYSTEM_ALERT_WINDOW; ")
                    append("echo '===DP_IN==='; cmd appops get $pkg REQUEST_INSTALL_PACKAGES; ")
                }
            }
            val combined = shell.execShell(script).stdout
            for ((pkg, displayInstaller, isSideloaded) in chunk) {
                val marker = "===DP_PKG:$pkg==="
                val afterPkg = combined.substringAfter(marker, "")
                val pkgBlock = afterPkg.substringBefore("===DP_PKG:")
                val permDump = pkgBlock.substringBefore("===DP_OV===")
                val rest = pkgBlock.substringAfter("===DP_OV===", "")
                val ovOp = rest.substringBefore("===DP_IN===")
                val inOp = rest.substringAfter("===DP_IN===", "")

                val perms = mutableListOf<String>()
                for ((perm, label) in watched) {
                    val granted = when (perm) {
                        "android.permission.SYSTEM_ALERT_WINDOW" -> hasAppOpsAllow(ovOp) || permDump.contains("$perm: granted=true")
                        "android.permission.REQUEST_INSTALL_PACKAGES" -> hasAppOpsAllow(inOp) || permDump.contains("$perm: granted=true")
                        "android.permission.BIND_ACCESSIBILITY_SERVICE" -> enabledAcc.split(':').any { it.trim().startsWith("$pkg/") }
                        else -> permDump.contains("$perm: granted=true")
                    }
                    if (granted) perms.add(label)
                }

                if (perms.isNotEmpty() && (isSideloaded || perms.size >= 2)) {
                    val risk = if (isSideloaded && perms.size >= 2) "high" else "medium"
                    val summary = if (isSideloaded) "Origen externo ($displayInstaller) con permisos sensibles." else "Acumula múltiples permisos de alto privilegio."
                    findings.add(SecurityFinding(pkg, displayInstaller, isSideloaded, risk, perms, summary))
                }
            }
        }
        return findings.sortedBy { if (it.riskLevel == "high") 0 else 1 }
    }

    fun uninstallRiskyApp(pkg: String): String {
        val protected = getDynamicProtected()
        val err = Safety.assertSafeToModify(pkg, protected)
        if (err != null) return err
        val res = shell.exec("pm", "uninstall", pkg)
        return if (res.ok && res.stdout.lowercase().contains("success")) {
            "Desinstalada: $pkg"
        } else {
            "No se pudo desinstalar $pkg: ${res.bestMessage}"
        }
    }

    private fun prettyName(pkg: String): String {
        return pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    companion object {
        fun parsePsRssMap(stdout: String): Map<String, Double> {
            val map = mutableMapOf<String, Double>()
            for (line in stdout.lines().drop(1)) {
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val rssKb = parts[0].toDoubleOrNull() ?: continue
                    val name = parts[1].substringBefore(':')
                    if (name.contains('.') && rssKb > 1024.0) {
                        map[name] = (map[name] ?: 0.0) + (rssKb / 1024.0)
                    }
                }
            }
            return map.mapValues { ((it.value * 10.0).roundToInt()) / 10.0 }
        }

        fun parseDumpsysMeminfoPss(stdout: String): Map<String, Double> {
            val map = mutableMapOf<String, Double>()
            var inPssSection = false
            val lineRegex = Regex("""^\s*([\d,]+)\s*[Kk]:\s*([a-zA-Z0-9._-]+)""")
            for (line in stdout.lines()) {
                if (line.contains("Total PSS by process")) {
                    inPssSection = true
                    continue
                }
                if (inPssSection && line.isBlank() && map.isNotEmpty()) break
                if (!inPssSection) continue
                val m = lineRegex.find(line) ?: continue
                val kb = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
                val pkg = m.groupValues[2].substringBefore(':')
                if (pkg.contains('.') && kb > 1024.0) {
                    map[pkg] = (map[pkg] ?: 0.0) + (kb / 1024.0)
                }
            }
            return map.mapValues { ((it.value * 10.0).roundToInt()) / 10.0 }
        }

        fun hasAppOpsAllow(raw: String): Boolean {
            return raw.lines().any { line ->
                val low = line.trim().lowercase()
                !low.contains("disallow") &&
                    !low.contains("not allowed") &&
                    Regex("""(^|[:\s=])allow($|[\s;])""").containsMatchIn(low)
            }
        }

        fun parseSizePairStatic(raw: String, preferOverride: Boolean): Pair<Int, Int>? {
            val tag = if (preferOverride) "Override size" else "Physical size"
            val fallback = if (!preferOverride) raw.lines().firstOrNull { it.contains("x") && it.contains(":") } else null
            val line = raw.lines().firstOrNull { it.contains(tag) } ?: fallback ?: return null
            val dim = line.substringAfter(':').trim().split('x')
            if (dim.size != 2) return null
            val w = dim[0].trim().toIntOrNull() ?: return null
            val h = dim[1].trim().toIntOrNull() ?: return null
            return w to h
        }

        fun parseDensityStatic(raw: String, preferOverride: Boolean): Int? {
            val tag = if (preferOverride) "Override density" else "Physical density"
            val fallback = if (!preferOverride) raw.lines().firstOrNull { it.contains(":") } else null
            val line = raw.lines().firstOrNull { it.contains(tag) } ?: fallback ?: return null
            return line.substringAfter(':').trim().toIntOrNull()
        }

        /** Aligns scaled width and height to multiples of 8 pixels for GPU/HWC framebuffer stride safety. */
        fun alignResolutionSafe(width: Int, height: Int, pct: Int): Pair<Int, Int> {
            val nw = (((width * pct) / 100) and 7.inv()).coerceAtLeast(320)
            val nh = (((height * pct) / 100) and 7.inv()).coerceAtLeast(320)
            return nw to nh
        }

        fun downscaleFactorForPercent(pct: Int): String = when {
            pct >= 90 -> "0.9"
            pct >= 80 -> "0.85"
            pct >= 72 -> "0.75"
            pct >= 68 -> "0.7"
            else -> "0.65"
        }

        fun fallbackFactorForPercent(pct: Int): String = when {
            pct >= 90 -> "0.9"
            pct >= 80 -> "0.8"
            pct >= 70 -> "0.7"
            else -> "0.6"
        }

        fun formatAgeLabel(ageDays: Int): String = when {
            ageDays < 0 -> "Sin abrir registrada"
            ageDays == 0 -> "Abierta hoy"
            ageDays == 1 -> "Hace 1 día"
            else -> "Hace $ageDays días"
        }

        /**
         * Parses `dumpsys usagestats` supporting both Android 9-15 quoted dates
         * (`lastTimeUsed="2026-12-28 14:22:10"`) and raw epoch ms (`lastTimeUsed=1735400000000`).
         * Ignores timestamps at or before year 2000 (sentinel "never used").
         */
        fun parseUsageStatsLastUsed(stdout: String): Map<String, Long> {
            val map = mutableMapOf<String, Long>()
            val pkgRegex = Regex("""package=([a-zA-Z0-9._-]+)""")
            val quotedDateRegex = Regex("""lastTimeUsed="(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})"""")
            val epochRegex = Regex("""lastTimeUsed=(\d{10,})""")
            val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val minValidEpochMs = 946_684_800_000L // 2000-01-01

            for (line in stdout.lines()) {
                if (!line.contains("package=") || !line.contains("lastTimeUsed=")) continue
                val pkg = pkgRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
                if (!Safety.isValidPackageName(pkg)) continue
                val ts = epochRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: quotedDateRegex.find(line)?.groupValues?.getOrNull(1)?.let { dStr ->
                        try { dateFmt.parse(dStr)?.time } catch (_: Throwable) { null }
                    }
                    ?: continue
                if (ts <= minValidEpochMs) continue
                val prev = map[pkg] ?: 0L
                if (ts > prev) map[pkg] = ts
            }
            return map
        }

        fun formatSizeLabel(sizeMb: Double): String = when {
            sizeMb <= 0.0 -> "Tamaño no disponible"
            sizeMb >= 1024.0 -> String.format(Locale.US, "%.1f GB", sizeMb / 1024.0)
            else -> String.format(Locale.US, "%.0f MB", sizeMb)
        }

        fun parseApkSizesOutput(stdout: String): Map<String, Double> {
            val map = mutableMapOf<String, Double>()
            for (line in stdout.lines()) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("DP_SZ:")) continue
                val parts = trimmed.removePrefix("DP_SZ:").split(':')
                if (parts.size < 2) continue
                val pkg = parts[0].trim()
                val kb = parts[1].trim().toDoubleOrNull() ?: continue
                if (Safety.isValidPackageName(pkg) && kb > 0.0) {
                    map[pkg] = ((kb / 1024.0) * 10.0).roundToInt() / 10.0
                }
            }
            return map
        }

        fun filterUnusedApps(items: List<UnusedAppInfo>, filterKey: String): List<UnusedAppInfo> {
            return when (filterKey) {
                "30" -> items.filter { it.ageDays >= 30 }
                "60" -> items.filter { it.ageDays >= 60 }
                "90" -> items.filter { it.ageDays >= 90 }
                "never" -> items.filter { it.ageDays < 0 }
                else -> items
            }
        }

        fun isVirtualRamExcessive(ramTotalMb: Double, swapTotalMb: Double): Boolean {
            if (ramTotalMb <= 0.0 || swapTotalMb <= 0.0) return false
            return ramTotalMb <= 6500.0 && swapTotalMb >= (ramTotalMb * 0.65)
        }

        fun parseWakeupAlarms(stdout: String): List<WakeupAppInfo> {
            val counts = mutableMapOf<String, Int>()
            val pkgRegex = Regex("""([a-zA-Z][a-zA-Z0-9_]*\.[a-zA-Z0-9._-]+)""")
            val wakeRegex = Regex("""(\d+)\s+wakeups?""", RegexOption.IGNORE_CASE)
            val headerRegex = Regex("""^(u\d+a\d+|\d+):""")
            var lastPkg: String? = null
            for (line in stdout.lines()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val isHeader = headerRegex.containsMatchIn(trimmed)
                val mWake = wakeRegex.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val mPkg = pkgRegex.find(trimmed)?.groupValues?.getOrNull(1)
                if (isHeader) {
                    val excluded = mPkg == null ||
                        !Safety.isValidPackageName(mPkg) ||
                        mPkg.startsWith("android.") ||
                        mPkg == "com.android.systemui" ||
                        mPkg == "com.droidpulse.mobile"
                    if (excluded) {
                        lastPkg = null
                        continue
                    }
                    lastPkg = mPkg
                    if (mWake != null && mWake > 0) {
                        counts[mPkg] = (counts[mPkg] ?: 0) + mWake
                    } else if (trimmed.contains("alarm", ignoreCase = true)) {
                        counts[mPkg] = (counts[mPkg] ?: 0) + 1
                    }
                    continue
                }
                if (mPkg != null && Safety.isValidPackageName(mPkg) && !mPkg.startsWith("android.")) {
                    lastPkg = mPkg
                    if (mWake != null && mWake > 0) {
                        counts[mPkg] = (counts[mPkg] ?: 0) + mWake
                    } else if (trimmed.contains("alarm", ignoreCase = true)) {
                        counts[mPkg] = (counts[mPkg] ?: 0) + 1
                    }
                } else if (mWake != null && mWake > 0 && lastPkg != null) {
                    val prev = lastPkg
                    if (prev != null) counts[prev] = (counts[prev] ?: 0) + mWake
                }
            }
            return counts.entries
                .filter { it.value >= 2 && it.key != "com.android.systemui" && it.key != "com.droidpulse.mobile" }
                .sortedByDescending { it.value }
                .take(10)
                .map { (pkg, count) ->
                    WakeupAppInfo(
                        pkg = pkg,
                        label = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
                        count = count,
                        detail = "$count activaciones en segundo plano",
                    )
                }
        }

        fun evaluateAuditIssues(
            forceMsaa: String,
            alwaysFinishActivities: String,
            animWindow: String,
            animTransition: String,
            animAnimator: String,
            maxCachedProcesses: String,
            maxPhantomProcesses: String,
            logBufferSize: String,
            ramTotalMb: Double,
            swapTotalMb: Double,
        ): List<AuditIssue> {
            val issues = mutableListOf<AuditIssue>()
            if (forceMsaa == "1" || forceMsaa.equals("true", ignoreCase = true)) {
                issues.add(AuditIssue(
                    id = "msaa",
                    title = "Tienes activado 4x MSAA",
                    detail = "En celulares gama baja esto baja los FPS y calienta más el equipo.",
                    severity = "high",
                    canFix = true,
                ))
            }
            if (alwaysFinishActivities == "1") {
                issues.add(AuditIssue(
                    id = "always_finish",
                    title = "'No mantener actividades' está encendido",
                    detail = "Cierra tus juegos y apps apenas cambias de ventana por un segundo.",
                    severity = "high",
                    canFix = true,
                ))
            }
            val slowAnim = listOf(animWindow, animTransition, animAnimator)
                .mapNotNull { it.toFloatOrNull() }
                .any { it > 1.05f }
            if (slowAnim) {
                issues.add(AuditIssue(
                    id = "slow_animations",
                    title = "Animaciones más lentas de lo normal",
                    detail = "Hacen que el celular se sienta pesado al abrir y cerrar apps.",
                    severity = "warn",
                    canFix = true,
                ))
            }
            val cachedNum = maxCachedProcesses.toIntOrNull()
            if (cachedNum != null && cachedNum in 0..2) {
                issues.add(AuditIssue(
                    id = "low_cached_limit",
                    title = "Límite de procesos demasiado bajo ($cachedNum)",
                    detail = "Puede cerrar WhatsApp o Shizuku constantemente y gastar más batería.",
                    severity = "high",
                    canFix = true,
                ))
            }
            val phantomNum = maxPhantomProcesses.toIntOrNull()
            if (phantomNum != null && phantomNum < 32) {
                issues.add(AuditIssue(
                    id = "low_phantom",
                    title = "Límite de procesos auxiliares bajo ($phantomNum)",
                    detail = "Algunos fabricantes lo bajan demasiado y cortan Shizuku o emuladores. Recomendado: no reducirlo.",
                    severity = "warn",
                    canFix = false,
                ))
            }
            val logLow = logBufferSize.lowercase()
            if (logLow.endsWith("m") && (logLow.removeSuffix("m").toIntOrNull() ?: 0) >= 4) {
                issues.add(AuditIssue(
                    id = "log_buffer",
                    title = "Registro interno muy grande ($logBufferSize)",
                    detail = "Escribe datos extra en el almacenamiento constantemente. Si no eres programador, déjalo en tamaño normal en Opciones de desarrollador.",
                    severity = "info",
                    canFix = false,
                ))
            }
            if (isVirtualRamExcessive(ramTotalMb, swapTotalMb)) {
                val swapGb = String.format(Locale.US, "%.1f", swapTotalMb / 1024.0)
                issues.add(AuditIssue(
                    id = "virtual_ram",
                    title = "Memoria virtual alta (~$swapGb GB)",
                    detail = "En celulares económicos (RAM Plus / MemFusion), usar el almacenamiento como RAM suele dar más tirones que velocidad. Si notas lag, prueba apagarla en Ajustes.",
                    severity = "warn",
                    canFix = false,
                ))
            }
            return issues
        }

        fun refreshRateValuesForPreset(preset: String): Pair<String?, String?> = when (preset) {
            "60" -> "60.0" to "60.0"
            "90" -> "90.0" to "60.0"
            else -> null to null
        }

        fun parseLowEndTweaksStatus(
            blurs: String,
            wifiScan: String,
            bleScan: String,
            mobileAlways: String,
            peakHz: String,
            stayAwake: String,
            autoDnd: Boolean,
            fixedBrightness: Boolean,
        ): LowEndTweaksStatus {
            val hzNorm = when {
                peakHz.startsWith("60") -> "60"
                peakHz.startsWith("90") -> "90"
                else -> "auto"
            }
            return LowEndTweaksStatus(
                blursDisabled = blurs == "1",
                hiddenScansOff = wifiScan == "0" && bleScan == "0",
                mobileDataAlwaysOnOff = mobileAlways == "0",
                peakRefreshRate = hzNorm,
                stayAwakeCharging = stayAwake != "0" && stayAwake != "null" && stayAwake.isNotBlank(),
                autoDndInGame = autoDnd,
                fixedBrightnessInGame = fixedBrightness,
            )
        }
    }
}
