package com.droidpulse.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

enum class QuickProfile(
    val id: String,
    val label: String,
    val subtitle: String,
    val animScale: String,
    val disableBlurs: Boolean,
    val disableHiddenScans: Boolean,
    val cachedLimit: Int?,
    val wifiAwake: Boolean,
    val refreshPreset: String,
) {
    DAILY(
        id = "daily",
        label = "Diario",
        subtitle = "Ágil sin sacrificar batería",
        animScale = "0.5",
        disableBlurs = true,
        disableHiddenScans = true,
        cachedLimit = 16,
        wifiAwake = false,
        refreshPreset = "auto",
    ),
    GAMER(
        id = "gamer",
        label = "Gamer",
        subtitle = "Máxima fluidez y menos calor",
        animScale = "0.0",
        disableBlurs = true,
        disableHiddenScans = true,
        cachedLimit = 10,
        wifiAwake = true,
        refreshPreset = "60",
    ),
    BATTERY(
        id = "battery",
        label = "Batería",
        subtitle = "Reduce gastos ocultos en fondo",
        animScale = "0.5",
        disableBlurs = true,
        disableHiddenScans = true,
        cachedLimit = 12,
        wifiAwake = false,
        refreshPreset = "60",
    ),
}

data class GamePreset(
    val gamePkg: String,
    val scalePercent: Int,
    val dnsPreset: String,
    val pausedApps: Set<String>,
)

data class PerfSnapshot(
    val ramAvailableMb: Double,
    val avgPingMs: Double?,
    val jitterMs: Double?,
    val tempC: Double,
    val timestampMs: Long,
)

data class LagCause(
    val title: String,
    val detail: String,
    val severity: String, // "high" | "warn" | "good"
)

/**
 * Dependency-free preferences store for quick profiles, per-game presets,
 * Before/After benchmarks, onboarding, and Easy/Advanced display mode.
 */
class ProfileManager(context: Context) {

    private val prefs = context.getSharedPreferences("dp_profiles_prefs", Context.MODE_PRIVATE)

    fun isOnboardingDone(): Boolean = prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    fun isAdvancedMode(): Boolean = prefs.getBoolean(KEY_ADVANCED_MODE, false)

    fun setAdvancedMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ADVANCED_MODE, enabled).apply()
    }

    fun activeProfileId(): String? = prefs.getString(KEY_ACTIVE_PROFILE, null)

    fun setActiveProfileId(id: String?) {
        val editor = prefs.edit()
        if (id.isNullOrBlank()) editor.remove(KEY_ACTIVE_PROFILE) else editor.putString(KEY_ACTIVE_PROFILE, id)
        editor.apply()
    }

    fun saveGamePreset(preset: GamePreset) {
        if (preset.gamePkg.isBlank()) return
        try {
            val all = JSONObject(prefs.getString(KEY_GAME_PRESETS, "{}") ?: "{}")
            val arr = JSONArray()
            preset.pausedApps.forEach { arr.put(it) }
            val entry = JSONObject().apply {
                put("scalePercent", preset.scalePercent.coerceIn(65, 100))
                put("dnsPreset", preset.dnsPreset)
                put("pausedApps", arr)
            }
            all.put(preset.gamePkg, entry)
            prefs.edit().putString(KEY_GAME_PRESETS, all.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadGamePreset(gamePkg: String): GamePreset? {
        if (gamePkg.isBlank()) return null
        return try {
            val all = JSONObject(prefs.getString(KEY_GAME_PRESETS, "{}") ?: "{}")
            val entry = all.optJSONObject(gamePkg) ?: return null
            val arr = entry.optJSONArray("pausedApps")
            val paused = mutableSetOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "")
                    if (p.isNotBlank()) paused.add(p)
                }
            }
            GamePreset(
                gamePkg = gamePkg,
                scalePercent = entry.optInt("scalePercent", 75).coerceIn(65, 100),
                dnsPreset = entry.optString("dnsPreset", "cloudflare"),
                pausedApps = paused,
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun saveBeforeSnapshot(snap: PerfSnapshot) {
        try {
            val obj = JSONObject().apply {
                put("ram", snap.ramAvailableMb)
                if (snap.avgPingMs != null) put("ping", snap.avgPingMs)
                if (snap.jitterMs != null) put("jitter", snap.jitterMs)
                put("temp", snap.tempC)
                put("ts", snap.timestampMs)
            }
            prefs.edit().putString(KEY_BEFORE_SNAP, obj.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun loadBeforeSnapshot(): PerfSnapshot? {
        return try {
            val raw = prefs.getString(KEY_BEFORE_SNAP, null) ?: return null
            val obj = JSONObject(raw)
            PerfSnapshot(
                ramAvailableMb = obj.optDouble("ram", 0.0),
                avgPingMs = if (obj.has("ping")) obj.optDouble("ping") else null,
                jitterMs = if (obj.has("jitter")) obj.optDouble("jitter") else null,
                tempC = obj.optDouble("temp", 0.0),
                timestampMs = obj.optLong("ts", 0L),
            )
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_ADVANCED_MODE = "advanced_mode"
        private const val KEY_ACTIVE_PROFILE = "active_profile"
        private const val KEY_GAME_PRESETS = "game_presets"
        private const val KEY_BEFORE_SNAP = "before_perf_snap"

        /**
         * Honest bottleneck diagnosis strictly from real device metrics.
         */
        fun diagnoseLagCause(
            ramTotalMb: Double,
            ramAvailableMb: Double,
            storageTotalGb: Double,
            storageFreeGb: Double,
            tempC: Double,
            jitterMs: Double?,
        ): List<LagCause> {
            val causes = mutableListOf<LagCause>()
            if (ramTotalMb > 0.0 && (ramAvailableMb / ramTotalMb) < 0.22) {
                causes.add(LagCause(
                    title = "Memoria RAM muy llena",
                    detail = "Tienes poca memoria libre (${ramAvailableMb.roundToInt()} MB). Limpia apps o usa el perfil Gamer.",
                    severity = "high",
                ))
            }
            if (storageTotalGb > 0.0 && (storageFreeGb / storageTotalGb) < 0.15) {
                causes.add(LagCause(
                    title = "Poco espacio libre",
                    detail = "Quedan ${String.format(Locale.US, "%.1f", storageFreeGb)} GB. Cuando el almacenamiento pasa del 85%, el celular se traba.",
                    severity = "high",
                ))
            }
            if (tempC >= 40.5) {
                causes.add(LagCause(
                    title = "Celular caliente (${String.format(Locale.US, "%.1f", tempC)} °C)",
                    detail = "Cuando sube la temperatura, el equipo baja su potencia solo. Juega sin cargar y usa 60 Hz.",
                    severity = "warn",
                ))
            }
            if (jitterMs != null && jitterMs >= 15.0) {
                causes.add(LagCause(
                    title = "Internet con saltos (${String.format(Locale.US, "%.1f", jitterMs)} ms)",
                    detail = "Tu conexión varía mucho. Activa 'Pausar datos de otras apps' en la pestaña Red.",
                    severity = "warn",
                ))
            }
            if (causes.isEmpty()) {
                causes.add(LagCause(
                    title = "No se ve ningún cuello de botella fuerte",
                    detail = "Tu memoria, espacio y temperatura están bien. Si un juego se traba, prueba bajar la fluidez al 75% en Juegos.",
                    severity = "good",
                ))
            }
            return causes
        }

        fun formatComparisonDelta(before: PerfSnapshot, after: PerfSnapshot): String {
            val ramDelta = (after.ramAvailableMb - before.ramAvailableMb).roundToInt()
            val ramStr = if (ramDelta >= 0) "+$ramDelta MB libres" else "$ramDelta MB libres"
            val parts = mutableListOf("Memoria: $ramStr")
            if (before.avgPingMs != null && after.avgPingMs != null) {
                val pDelta = ((after.avgPingMs - before.avgPingMs) * 10.0).roundToInt() / 10.0
                val sign = if (pDelta > 0) "+" else ""
                parts.add("Ping: ${after.avgPingMs} ms ($sign$pDelta ms)")
            }
            if (before.jitterMs != null && after.jitterMs != null) {
                val jDelta = ((after.jitterMs - before.jitterMs) * 10.0).roundToInt() / 10.0
                val sign = if (jDelta > 0) "+" else ""
                parts.add("Saltos: ${after.jitterMs} ms ($sign$jDelta ms)")
            }
            if (before.tempC > 0 && after.tempC > 0) {
                val tDelta = ((after.tempC - before.tempC) * 10.0).roundToInt() / 10.0
                val sign = if (tDelta > 0) "+" else ""
                parts.add("Temp: ${after.tempC} °C ($sign$tDelta °C)")
            }
            return parts.joinToString("\n")
        }
    }
}
