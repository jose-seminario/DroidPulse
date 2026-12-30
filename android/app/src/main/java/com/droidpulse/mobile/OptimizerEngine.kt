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
        shell.exec("wm", "size", "reset")
        shell.exec("wm", "density", "reset")
        shell.exec("settings", "put", "global", "window_animation_scale", "1.0")
        shell.exec("settings", "put", "global", "transition_animation_scale", "1.0")
        shell.exec("settings", "put", "global", "animator_duration_scale", "1.0")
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
                rules.add(
                    BloatRule(
                        pkg = pkg,
                        label = r.optString("label", pkg),
                        level = r.optString("level", "yellow"),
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
        val mem = shell.execShell("dumpsys meminfo | head -n 90")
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
        val sysSet = shell.exec("pm", "list", "packages", "-s").stdout.lines()
            .mapNotNull { line ->
                if (line.startsWith("package:")) line.removePrefix("package:").trim().takeIf { it.isNotEmpty() } else null
            }
            .toSet()

        val enabledSet = shell.exec("pm", "list", "packages", "-e").stdout.lines()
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
        val arr = obj.optJSONArray("modifiedPackages") ?: JSONArray()
        var restored = 0
        val failed = mutableListOf<String>()

        for (i in 0 until arr.length()) {
            val pkg = arr.optString(i, "")
            if (!Safety.isValidPackageName(pkg)) continue
            var ok = false
            val ins = shell.exec("cmd", "package", "install-existing", pkg)
            if (ins.ok && ins.stdout.lowercase().contains("installed") && !ins.stdout.lowercase().contains("doesn't exist")) {
                ok = true
            }
            val en = shell.exec("pm", "enable", pkg)
            if (en.ok && en.stdout.lowercase().contains("enabled")) ok = true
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
        }

        return if (failed.isEmpty()) {
            "Restauradas $restored app(s) correctamente."
        } else {
            "Restauradas $restored app(s). Fallaron: ${failed.joinToString(", ")}"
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

        createBackup("Respaldo automático antes de limpieza", safe, false)
        val thirdParty = shell.exec("pm", "list", "packages", "-3").stdout.lines()
            .mapNotNull { line ->
                if (line.startsWith("package:")) line.removePrefix("package:").trim().takeIf { it.isNotEmpty() } else null
            }
            .toSet()

        val removed = mutableListOf<String>()
        for (pkg in safe) {
            val res = if (pkg in thirdParty) {
                shell.exec("pm", "disable-user", "--user", "0", pkg)
            } else {
                shell.exec("pm", "uninstall", "-k", "--user", "0", pkg)
            }
            val msg = res.stdout.lowercase()
            if (res.ok && (msg.contains("success") || msg.contains("disabled"))) {
                removed.add(pkg)
            } else {
                failed.add("$pkg: ${res.bestMessage}")
            }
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
        return if (res.ok && res.stdout.lowercase().contains("enabled")) {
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
     * Reads real last-used timestamps from Android's `dumpsys usagestats`.
     * Filters inside the shell first so multi-MB usagestats dumps never overflow Binder.
     */
    fun listUnusedApps(userPackages: List<String>): List<Pair<String, String>> {
        val filtered = shell.execShell("dumpsys usagestats | grep -E 'package=.*lastTimeUsed='")
        val out = if (filtered.stdout.isNotBlank()) {
            filtered.stdout
        } else {
            shell.exec("dumpsys", "usagestats").stdout
        }
        val lastUsedMap = mutableMapOf<String, Long>()
        val pkgRegex = Regex("""package=([a-zA-Z0-9._-]+)""")
        val timeRegex = Regex("""lastTimeUsed=(\d+)""")

        for (line in out.lines()) {
            if (!line.contains("package=") || !line.contains("lastTimeUsed=")) continue
            val pkg = pkgRegex.find(line)?.groupValues?.getOrNull(1) ?: continue
            val ts = timeRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: continue
            val prev = lastUsedMap[pkg] ?: 0L
            if (ts > prev) lastUsedMap[pkg] = ts
        }

        val now = System.currentTimeMillis()
        val dayMs = 86_400_000L
        return userPackages
            .filter { it != context.packageName && !it.startsWith("moe.shizuku") }
            .map { pkg ->
                val ts = lastUsedMap[pkg] ?: 0L
                val ageDays = if (ts in 1..now) ((now - ts) / dayMs).toInt() else -1
                Triple(pkg, ts, ageDays)
            }
            .sortedBy { it.second }
            .map { (pkg, _, ageDays) ->
                val label = when {
                    ageDays < 0 -> "Sin uso registrado"
                    ageDays == 0 -> "Usada hoy"
                    ageDays == 1 -> "Hace 1 día"
                    else -> "Hace $ageDays días"
                }
                pkg to label
            }
    }

    private fun applyPerGameDownscale(gamePkg: String, clampedPct: Int): String? {
        if (Build.VERSION.SDK_INT < 31 || gamePkg.isBlank() || !Safety.isValidPackageName(gamePkg)) {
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

        val finalBackup = if (usedGlobalWm != backup.restoreDisplay) {
            backup.copy(restoreDisplay = true)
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
            shell.exec("settings", "put", "global", "window_animation_scale", "1.0")
            shell.exec("settings", "put", "global", "transition_animation_scale", "1.0")
            shell.exec("settings", "put", "global", "animator_duration_scale", "1.0")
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
                        tok.removeSuffix("%").toDoubleOrNull()?.let { loss = it }
                    }
                }
            }
        }
        if (samples.isEmpty()) {
            return Result.failure(Exception("Sin respuesta de $h ($loss% pérdida). Verifica tu conexión."))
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

        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("package:")) continue
            val parts = trimmed.removePrefix("package:").split(Regex("\\s+"))
            val pkg = parts.firstOrNull() ?: continue
            if (!Safety.isValidPackageName(pkg) || pkg == context.packageName) continue

            val rawInstaller = parts.firstOrNull { it.startsWith("installer=") }?.removePrefix("installer=") ?: "null"
            val isSideloaded = rawInstaller !in Safety.KNOWN_STORES
            val displayInstaller = if (rawInstaller == "null" || rawInstaller.isBlank()) "Sin tienda (APK manual)" else rawInstaller

            val batch = "dumpsys package $pkg | grep -E 'granted=true'; echo '===DP_OV==='; cmd appops get $pkg SYSTEM_ALERT_WINDOW; echo '===DP_IN==='; cmd appops get $pkg REQUEST_INSTALL_PACKAGES"
            val combined = shell.execShell(batch).stdout
            val permDump = combined.substringBefore("===DP_OV===")
            val rest = combined.substringAfter("===DP_OV===", "")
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
    }
}
