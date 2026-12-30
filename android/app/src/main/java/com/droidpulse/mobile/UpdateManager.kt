package com.droidpulse.mobile

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateManifest(
    val latestVersion: String,
    val versionCode: Int,
    val minSupportedVersionCode: Int,
    val rolloutPercent: Int,
    val criticalUpdate: Boolean,
    val apkUrl: String,
    val releasePageUrl: String,
    val rulesUrl: String,
    val changelog: List<String>,
    val disabledFeatures: Set<String>,
)

data class UpdateCheckResult(
    val manifest: UpdateManifest?,
    val updateAvailable: Boolean,
    val rulesUpdatedTo: String? = null,
    val error: String? = null,
)

/**
 * Dependency-free HTTPS updater supporting:
 * 1. Progressive app rollouts via `rolloutPercent` (0..100) using a stable anonymous bucket.
 * 2. Hot-reloaded `bloatware_db.json` rules validated with `Safety.isValidPackageName`.
 * 3. Remote feature kill-switch (`disabledFeatures`) for emergencies.
 *
 * Uses safe browser download links (never requests `REQUEST_INSTALL_PACKAGES`).
 */
class UpdateManager(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun shouldAutoCheck(): Boolean {
        val last = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        return (System.currentTimeMillis() - last) >= AUTO_CHECK_INTERVAL_MS
    }

    fun isFeatureDisabled(feature: String): Boolean {
        val f = feature.trim()
        if (f.isEmpty()) return false
        val raw = prefs.getString(KEY_DISABLED_FEATURES, "").orEmpty()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.contains(f)
    }

    fun checkForUpdates(force: Boolean = false): UpdateCheckResult {
        if (!force && !shouldAutoCheck()) {
            return UpdateCheckResult(manifest = null, updateAvailable = false)
        }
        DiagnosticsLog.crumb("update.check.start", "force=$force")
        prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()

        var manifest: UpdateManifest? = null
        var lastError: String? = null

        val rawManifest = httpGetHttps(MANIFEST_URL)
        if (rawManifest != null) {
            manifest = parseManifest(rawManifest)
            if (manifest == null) {
                lastError = "El manifiesto de actualización tiene formato inválido."
            }
        } else {
            // Fallback to GitHub Releases API when update_manifest.json is not yet published.
            val ghRaw = httpGetHttps(GITHUB_RELEASES_API)
            if (ghRaw != null) {
                manifest = parseGitHubReleaseFallback(ghRaw)
            } else {
                lastError = "Sin conexión a Internet o servidor temporalmente no disponible."
            }
        }

        if (manifest != null) {
            prefs.edit()
                .putString(KEY_DISABLED_FEATURES, manifest.disabledFeatures.joinToString(","))
                .apply()
        }

        val rulesUrl = manifest?.rulesUrl?.takeIf { isSafeHttpsUrl(it) } ?: DEFAULT_RULES_URL
        var updatedRulesVersion: String? = null
        val rulesJson = httpGetHttps(rulesUrl)
        if (rulesJson != null) {
            val saved = validateAndSaveRules(rulesJson)
            if (saved != null) {
                updatedRulesVersion = saved
                DiagnosticsLog.crumb("update.rules.ok", "v$saved")
            }
        }

        val bucket = DiagnosticsLog.installRolloutBucket(context)
        val eligible = if (manifest != null) {
            isUpdateEligible(
                currentVersionCode = BuildConfig.VERSION_CODE,
                currentVersionName = BuildConfig.VERSION_NAME,
                manifest = manifest,
                deviceBucket = bucket,
            )
        } else {
            false
        }

        DiagnosticsLog.crumb(
            "update.check.done",
            "eligible=$eligible latest=${manifest?.latestVersion ?: "?"} rules=${updatedRulesVersion ?: "sin cambios"}"
        )
        return UpdateCheckResult(
            manifest = manifest,
            updateAvailable = eligible,
            rulesUpdatedTo = updatedRulesVersion,
            error = if (manifest == null && updatedRulesVersion == null) lastError else null,
        )
    }

    fun validateAndSaveRules(rawJson: String): String? {
        val remoteVersion = validateRulesJson(rawJson) ?: return null
        return try {
            val target = File(context.filesDir, RULES_CACHE_FILE)
            val tmp = File(context.filesDir, "$RULES_CACHE_FILE.tmp")
            val activeVersion = currentActiveRulesVersion()
            if (activeVersion != null && !isRulesVersionNewer(remoteVersion, activeVersion)) {
                return null
            }
            tmp.writeText(rawJson, Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (tmp.renameTo(target)) remoteVersion else {
                target.writeText(rawJson, Charsets.UTF_8)
                tmp.delete()
                remoteVersion
            }
        } catch (t: Throwable) {
            DiagnosticsLog.recordError("update.rules.save", "${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun currentActiveRulesVersion(): String? {
        val cached = readCachedRulesVersion()
        val bundled = readBundledRulesVersion()
        return when {
            cached == null -> bundled
            bundled == null -> cached
            isRulesVersionNewer(cached, bundled) -> cached
            else -> bundled
        }
    }

    private fun readBundledRulesVersion(): String? {
        return try {
            val raw = context.assets.open(RULES_CACHE_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(raw).optString("version", "").takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readCachedRulesVersion(): String? {
        return try {
            val file = File(context.filesDir, RULES_CACHE_FILE)
            if (!file.exists()) return null
            JSONObject(file.readText(Charsets.UTF_8)).optString("version", "").takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun httpGetHttps(urlString: String): String? {
        if (!isSafeHttpsUrl(urlString)) return null
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            conn = (url.openConnection() as? HttpURLConnection) ?: return null
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "DroidPulse-Android/${BuildConfig.VERSION_NAME}")
            val code = conn.responseCode
            if (code !in 200..299) {
                DiagnosticsLog.crumb("update.http", "HTTP $code $urlString")
                return null
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toString(Charsets.UTF_8.name())
            }
        } catch (t: Throwable) {
            DiagnosticsLog.crumb("update.http.err", "${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        const val PREFS_NAME = "dp_update_prefs"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val KEY_DISABLED_FEATURES = "disabled_features"
        private const val AUTO_CHECK_INTERVAL_MS = 60L * 60L * 1000L // 1 hour
        private const val CONNECT_TIMEOUT_MS = 5000
        private const val READ_TIMEOUT_MS = 6000
        private const val MAX_RESPONSE_BYTES = 512 * 1024
        const val RULES_CACHE_FILE = "bloatware_db.json"

        const val MANIFEST_URL =
            "https://raw.githubusercontent.com/jose-seminario/DroidPulse/main/update_manifest.json"
        const val DEFAULT_RULES_URL =
            "https://raw.githubusercontent.com/jose-seminario/DroidPulse/main/src-tauri/resources/bloatware_db.json"
        const val GITHUB_RELEASES_API =
            "https://api.github.com/repos/jose-seminario/DroidPulse/releases/latest"
        const val DEFAULT_RELEASE_PAGE =
            "https://github.com/jose-seminario/DroidPulse/releases/latest"

        private val ALLOWED_HOSTS = setOf(
            "raw.githubusercontent.com",
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
        )

        fun isSafeHttpsUrl(raw: String): Boolean {
            if (!raw.startsWith("https://") || raw.contains(' ') || raw.length > 512) return false
            return try {
                val host = URL(raw).host.lowercase()
                host in ALLOWED_HOSTS
            } catch (_: Throwable) {
                false
            }
        }

        /** Returns true iff dotted numeric version `candidate` (e.g. 2026.12.2) is strictly newer than `current`. */
        fun isRulesVersionNewer(candidate: String, current: String): Boolean {
            val a = candidate.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val b = current.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(a.size, b.size)
            for (i in 0 until maxLen) {
                val av = a.getOrElse(i) { 0 }
                val bv = b.getOrElse(i) { 0 }
                if (av != bv) return av > bv
            }
            return false
        }

        fun parseManifest(rawJson: String): UpdateManifest? {
            return try {
                val obj = JSONObject(rawJson)
                val latestVersion = obj.optString("latestVersion", "").trim().removePrefix("v")
                val versionCode = obj.optInt("versionCode", 0)
                if (latestVersion.isBlank() || versionCode <= 0) return null

                val rawApk = obj.optString("apkUrl", "").trim()
                val rawPage = obj.optString("releasePageUrl", DEFAULT_RELEASE_PAGE).trim()
                val rawRules = obj.optString("rulesUrl", DEFAULT_RULES_URL).trim()

                val changelogArr = obj.optJSONArray("changelog")
                val notes = mutableListOf<String>()
                if (changelogArr != null) {
                    for (i in 0 until changelogArr.length()) {
                        val line = changelogArr.optString(i, "").trim()
                        if (line.isNotBlank()) notes.add(line)
                    }
                }

                val disabledArr = obj.optJSONArray("disabledFeatures")
                val disabled = mutableSetOf<String>()
                if (disabledArr != null) {
                    for (i in 0 until disabledArr.length()) {
                        val feat = disabledArr.optString(i, "").trim()
                        if (feat.isNotBlank()) disabled.add(feat)
                    }
                }

                UpdateManifest(
                    latestVersion = latestVersion,
                    versionCode = versionCode,
                    minSupportedVersionCode = obj.optInt("minSupportedVersionCode", 0),
                    rolloutPercent = obj.optInt("rolloutPercent", 100).coerceIn(0, 100),
                    criticalUpdate = obj.optBoolean("criticalUpdate", false),
                    apkUrl = if (isSafeHttpsUrl(rawApk)) rawApk else rawPage,
                    releasePageUrl = if (isSafeHttpsUrl(rawPage)) rawPage else DEFAULT_RELEASE_PAGE,
                    rulesUrl = if (isSafeHttpsUrl(rawRules)) rawRules else DEFAULT_RULES_URL,
                    changelog = notes,
                    disabledFeatures = disabled,
                )
            } catch (_: Throwable) {
                null
            }
        }

        fun parseGitHubReleaseFallback(rawJson: String): UpdateManifest? {
            return try {
                val obj = JSONObject(rawJson)
                val tag = obj.optString("tag_name", "").trim().removePrefix("v")
                if (tag.isBlank()) return null
                val code = versionNameToCode(tag)
                val htmlUrl = obj.optString("html_url", DEFAULT_RELEASE_PAGE).trim()
                var apkUrl = htmlUrl
                val assets = obj.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "").lowercase()
                        val dl = asset.optString("browser_download_url", "").trim()
                        if (name.endsWith(".apk") && isSafeHttpsUrl(dl)) {
                            apkUrl = dl
                            break
                        }
                    }
                }
                val body = obj.optString("body", "").lines()
                    .map { it.trim().removePrefix("- ").removePrefix("* ") }
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .take(4)

                UpdateManifest(
                    latestVersion = tag,
                    versionCode = code,
                    minSupportedVersionCode = 0,
                    rolloutPercent = 100,
                    criticalUpdate = false,
                    apkUrl = if (isSafeHttpsUrl(apkUrl)) apkUrl else DEFAULT_RELEASE_PAGE,
                    releasePageUrl = if (isSafeHttpsUrl(htmlUrl)) htmlUrl else DEFAULT_RELEASE_PAGE,
                    rulesUrl = DEFAULT_RULES_URL,
                    changelog = body,
                    disabledFeatures = emptySet(),
                )
            } catch (_: Throwable) {
                null
            }
        }

        /** Converts semver like "1.1.6" -> 116 (matching app versionCode convention). */
        fun versionNameToCode(version: String): Int {
            val clean = version.trim().removePrefix("v").substringBefore('-')
            val parts = clean.split('.')
            val major = parts.getOrNull(0)?.toIntOrNull() ?: return 0
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return major * 100 + minor * 10 + patch
        }

        fun isUpdateEligible(
            currentVersionCode: Int,
            currentVersionName: String,
            manifest: UpdateManifest,
            deviceBucket: Int,
        ): Boolean {
            val newer = manifest.versionCode > currentVersionCode ||
                versionNameToCode(manifest.latestVersion) > versionNameToCode(currentVersionName)
            if (!newer) return false
            if (manifest.criticalUpdate) return true
            if (currentVersionCode < manifest.minSupportedVersionCode) return true
            return deviceBucket.coerceIn(0, 99) < manifest.rolloutPercent.coerceIn(0, 100)
        }

        /** Validates remote bloatware_db.json before atomically saving it. Returns version or null. */
        fun validateRulesJson(rawJson: String): String? {
            return try {
                val obj = JSONObject(rawJson)
                val version = obj.optString("version", "").trim()
                val rules = obj.optJSONArray("rules") ?: return null
                if (version.isBlank() || rules.length() == 0) return null
                for (i in 0 until rules.length()) {
                    val r = rules.optJSONObject(i) ?: return null
                    val pkg = r.optString("package", "").trim()
                    if (!Safety.isValidPackageName(pkg)) return null
                }
                val games = obj.optJSONArray("games")
                if (games != null) {
                    for (i in 0 until games.length()) {
                        val g = games.optJSONObject(i) ?: return null
                        val pkg = g.optString("package", "").trim()
                        if (!Safety.isValidPackageName(pkg)) return null
                    }
                }
                version
            } catch (_: Throwable) {
                null
            }
        }
    }
}
