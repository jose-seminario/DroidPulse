package com.droidpulse.mobile

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val REQ_SHIZUKU = 4201
    private val bg = Executors.newSingleThreadExecutor()
    private val netBg = Executors.newSingleThreadExecutor()

    private lateinit var shell: ShizukuShell
    private lateinit var engine: OptimizerEngine
    private lateinit var updater: UpdateManager

    private var mainScroll: ScrollView? = null
    private var contentContainer: LinearLayout? = null
    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var loadingBar: ProgressBar? = null
    private var loadingStatusText: TextView? = null
    private val tabButtons = mutableMapOf<String, TextView>()

    @Volatile
    private var uiReady = false
    private var listenersRegistered = false
    private var safeMode = false

    @Volatile private var activeTab = "radio"
    @Volatile private var busy = false
    @Volatile private var progressMessage: String = ""
    @Volatile private var lastReport: Radiography? = null
    @Volatile private var lastUnused: List<Pair<String, String>> = emptyList()
    @Volatile private var lastFindings: List<SecurityFinding> = emptyList()
    @Volatile private var lastPing: PingReport? = null
    @Volatile private var lastNet: NetworkStatus? = null
    @Volatile private var xiaomiSecMissing = false
    @Volatile private var displayOverrideActive = false
    @Volatile private var activeTurboBackup: BackupSnapshot? = null
    @Volatile private var pendingUpdate: UpdateManifest? = null
    @Volatile private var dismissUpdateBanner = false
    @Volatile private var dismissBatteryBanner = false
    @Volatile private var checkingUpdates = false
    @Volatile private var cleanerQuery: String = ""
    private val selectedYellow = mutableSetOf<String>()
    @Volatile private var selectedGamePkg: String = ""
    @Volatile private var selectedScalePct: Int = 75
    @Volatile private var selectedDns = "cloudflare"
    @Volatile private var selectedBrandGuide = "xiaomi"

    private val cBg = Color.parseColor("#0A0C10")
    private val cSurface = Color.parseColor("#11151C")
    private val cDark = Color.parseColor("#0B0E13")
    private val cBorder = Color.parseColor("#222834")
    private val cEmerald = Color.parseColor("#10B981")
    private val cSky = Color.parseColor("#38BDF8")
    private val cAmber = Color.parseColor("#F59E0B")
    private val cRose = Color.parseColor("#EF4444")
    private val cText = Color.parseColor("#E6EDF3")
    private val cMuted = Color.parseColor("#94A3B8")

    private val permListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        safeUi {
            if (code == REQ_SHIZUKU && result == PackageManager.PERMISSION_GRANTED) {
                toast("Shizuku autorizado. Cargando datos reales...")
                refreshAll()
            } else {
                toast("Se necesita permiso de Shizuku para optimizar sin Root.")
                updateStatusBar()
                render()
            }
        }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        safeUi {
            updateStatusBar()
            if (shell.status() == ShizukuStatus.READY) {
                if (lastReport == null && !busy) refreshAll() else render()
            } else {
                render()
            }
        }
    }

    private val deadListener = Shizuku.OnBinderDeadListener {
        safeUi {
            updateStatusBar()
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticsLog.crumb("main.onCreate.start")
        safeMode = intent?.getBooleanExtra(EXTRA_SAFE_MODE, false) == true
        try {
            shell = ShizukuShell(this)
            engine = OptimizerEngine(this, shell)
            updater = UpdateManager(this)
            activeTurboBackup = engine.loadActiveTurboSnapshot()
            selectedBrandGuide = engine.oemFamily().guideId

            // CRITICAL: Build all views BEFORE registering sticky Shizuku listeners,
            // because addBinderReceivedListenerSticky invokes binderListener synchronously
            // on the current thread whenever Shizuku is already active!
            buildRootUi()
            uiReady = true
            updateStatusBar()
            render()

            checkAndShowPreviousCrash()
            registerShizukuListenersSafely()

            if (!safeMode) {
                checkUpdatesAsync(force = false)
                if (shell.status() == ShizukuStatus.READY && lastReport == null && !busy) {
                    refreshAll()
                }
            } else {
                DiagnosticsLog.crumb("main.safeMode.active")
            }
            DiagnosticsLog.crumb("main.onCreate.done", "oem=${engine.oemFamily().name} safeMode=$safeMode")
        } catch (t: Throwable) {
            val (title, reason) = Diagnostics.classifyCrashReason("${t.javaClass.name}: ${t.message}", Diagnostics.detectOem())
            val report = DiagnosticsLog.buildReport(this, title, reason, t)
            DiagnosticsLog.saveCrashReport(this, report)
            showFatalFallback(t, report)
        }
    }

    private fun registerShizukuListenersSafely() {
        if (listenersRegistered) return
        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(deadListener)
            listenersRegistered = true
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        safeUi {
            updateStatusBar()
            if (shell.status() == ShizukuStatus.READY && lastReport == null && !busy) {
                refreshAll()
            } else {
                render()
            }
        }
    }

    override fun onDestroy() {
        uiReady = false
        if (listenersRegistered) {
            try {
                Shizuku.removeRequestPermissionResultListener(permListener)
            } catch (_: Throwable) {
            }
            try {
                Shizuku.removeBinderReceivedListener(binderListener)
            } catch (_: Throwable) {
            }
            try {
                Shizuku.removeBinderDeadListener(deadListener)
            } catch (_: Throwable) {
            }
            listenersRegistered = false
        }
        try {
            if (::shell.isInitialized) shell.unbind()
        } catch (_: Throwable) {
        }
        try {
            bg.shutdownNow()
        } catch (_: Throwable) {
        }
        try {
            netBg.shutdownNow()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun isAlive(): Boolean = uiReady && !isFinishing && !isDestroyed

    private fun safeUi(block: () -> Unit) {
        runOnUiThread {
            if (!isAlive()) return@runOnUiThread
            try {
                block()
            } catch (t: Throwable) {
                toast("Aviso: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    private fun safeStartActivity(intent: Intent, fallbackMsg: String = "No se encontró una aplicación para abrir este enlace.") {
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            toast(fallbackMsg)
        }
    }

    private fun showFatalFallback(t: Throwable, prebuiltReport: String? = null) {
        try {
            val detail = prebuiltReport
                ?: DiagnosticsLog.buildReport(
                    context = this,
                    title = "DroidPulse — Error al iniciar",
                    reason = "Se evitó un cierre inesperado en tu dispositivo.",
                    throwable = t,
                )
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cBg)
                setPadding(dp(18), dp(24), dp(18), dp(24))
                setOnApplyWindowInsetsListener { v, insets ->
                    v.setPadding(dp(18), insets.systemWindowInsetTop + dp(18), dp(18), insets.systemWindowInsetBottom + dp(18))
                    insets
                }
            }
            box.addView(sectionTitle("DroidPulse — Diagnóstico de inicio", cAmber))
            box.addView(bodyText("Se evitó un cierre inesperado en tu sistema. Envía o copia este reporte para ayudarte a solucionarlo:"))
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, dp(8))
            }
            btnRow.addView(makeButton("Enviar error", cEmerald, cBg) {
                shareTextReport("Error DroidPulse v${BuildConfig.VERSION_NAME}", detail)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            btnRow.addView(makeButton("Copiar detalle", cDark, cSky, cSky) {
                copyTextReport(detail)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            box.addView(btnRow)
            box.addView(TextView(this).apply {
                text = detail
                setTextColor(cText)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, dp(10), 0, dp(12))
            })
            setContentView(ScrollView(this).apply {
                setBackgroundColor(cBg)
                addView(box)
            })
        } catch (_: Throwable) {
        }
    }

    private fun shareTextReport(subject: String, text: String) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(send, "Enviar reporte de diagnóstico"))
        } catch (_: Throwable) {
            copyTextReport(text)
        }
    }

    private fun copyTextReport(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DroidPulse Reporte", text))
            toast("Reporte copiado al portapapeles.")
        } catch (_: Throwable) {
            toast("No se pudo copiar automáticamente.")
        }
    }

    private fun sendCurrentDiagnosticReport(reason: String = "Reporte manual desde la app") {
        val report = DiagnosticsLog.buildReport(
            context = this,
            title = "Diagnóstico DroidPulse",
            reason = reason,
            extraDetail = "Tab=$activeTab safeMode=$safeMode hasReport=${lastReport != null}",
        )
        shareTextReport("Diagnóstico DroidPulse v${BuildConfig.VERSION_NAME}", report)
    }

    private fun openBatterySettings() {
        val opened = try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            true
        } catch (_: Throwable) {
            false
        }
        if (!opened) openAppDetailsSettings()
    }

    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Throwable) {
            safeStartActivity(Intent(Settings.ACTION_SETTINGS), "Abre Ajustes → Aplicaciones → DroidPulse → Batería.")
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun boxBg(fill: Int, stroke: Int = cBorder, radiusDp: Int = 8): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }
    }

    private fun buildRootUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setOnApplyWindowInsetsListener { v, insets ->
                val top = insets.systemWindowInsetTop
                val bottom = insets.systemWindowInsetBottom
                v.setPadding(0, top, 0, bottom)
                insets
            }
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cSurface)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "DroidPulse"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        })
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cAmber) }
        }
        val stText = TextView(this).apply {
            text = "Verificando Shizuku..."
            setTextColor(cMuted)
            textSize = 11f
        }
        statusDot = dot
        statusText = stText
        statusRow.addView(dot)
        statusRow.addView(stText)
        titleCol.addView(statusRow)
        topBar.addView(titleCol)

        val guideBtn = makeButton("GUÍA", cAmber, cBg) { showGuideDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                rightMargin = dp(8)
            }
            setPadding(dp(12), 0, dp(12), 0)
            textSize = 11f
        }
        topBar.addView(guideBtn)

        val restoreBtn = makeButton("Restaurar", cDark, cRose, cRose) { showRestoreDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            setPadding(dp(10), 0, dp(10), 0)
            textSize = 11f
        }
        topBar.addView(restoreBtn)
        root.addView(topBar)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
            if (Build.VERSION.SDK_INT >= 21) {
                indeterminateTintList = ColorStateList.valueOf(cEmerald)
            }
        }
        loadingBar = bar
        root.addView(bar)

        val lText = TextView(this).apply {
            text = ""
            setTextColor(cSky)
            textSize = 11.5f
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0D131D"))
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
        }
        loadingStatusText = lText
        root.addView(lText)

        // Scrollable Body
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        mainScroll = scroll
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(20))
        }
        contentContainer = container
        scroll.addView(container)
        root.addView(scroll)

        // Bottom Navigation
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(cSurface)
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        val tabs = listOf(
            "radio" to "Inicio",
            "cleaner" to "Semáforo",
            "turbo" to "Turbo",
            "network" to "Red",
            "security" to "Seguridad",
        )
        tabs.forEach { (id, label) ->
            val tv = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    activeTab = id
                    updateTabStyles()
                    render()
                }
            }
            tabButtons[id] = tv
            nav.addView(tv)
        }
        root.addView(nav)
        updateTabStyles()
        setContentView(root)
    }

    private fun updateTabStyles() {
        tabButtons.forEach { (id, tv) ->
            val active = id == activeTab
            tv.setTextColor(if (active) cEmerald else cMuted)
            tv.background = if (active) boxBg(Color.parseColor("#171C26"), cEmerald, 6) else null
        }
    }

    private fun updateStatusBar() {
        val st = shell.status()
        val (color, label) = when (st) {
            ShizukuStatus.READY -> cEmerald to "LISTO • Shizuku conectado (sin Root)"
            ShizukuStatus.PERMISSION_REQUIRED -> cAmber to "Falta autorizar DroidPulse en Shizuku"
            ShizukuStatus.NOT_RUNNING -> cAmber to "Abre Shizuku y actívalo por Depuración inalámbrica"
            ShizukuStatus.NOT_INSTALLED -> cRose to "Instala Shizuku para optimizar sin Root"
        }
        (statusDot?.background as? GradientDrawable)?.setColor(color)
        statusText?.text = label
    }

    private fun setProgressText(msg: String) {
        progressMessage = msg
        runOnUiThread {
            if (!isAlive()) return@runOnUiThread
            loadingStatusText?.apply {
                text = msg
                visibility = if (busy && msg.isNotBlank()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun checkUpdatesAsync(force: Boolean) {
        if (checkingUpdates) return
        if (!force && !updater.shouldAutoCheck()) return
        checkingUpdates = true
        if (force) toast("Buscando actualizaciones y reglas nuevas...")
        try {
            netBg.execute {
                try {
                    val res = updater.checkForUpdates(force)
                    safeUi {
                        if (res.rulesUpdatedTo != null) {
                            toast("Catálogo de bloatware actualizado a v${res.rulesUpdatedTo}.")
                            if (shell.status() == ShizukuStatus.READY && !busy) {
                                refreshAll()
                            }
                        }
                        if (res.updateAvailable && res.manifest != null) {
                            pendingUpdate = res.manifest
                            dismissUpdateBanner = false
                            render()
                        } else if (force) {
                            if (res.error != null) {
                                toast(res.error)
                            } else if (res.rulesUpdatedTo == null) {
                                toast("Ya tienes la última versión (v${BuildConfig.VERSION_NAME}).")
                            }
                        }
                    }
                } catch (t: Throwable) {
                    DiagnosticsLog.recordError("update.async", "${t.javaClass.simpleName}: ${t.message}")
                    if (force) safeUi { toast("No se pudo comprobar actualizaciones: ${t.message}") }
                } finally {
                    checkingUpdates = false
                }
            }
        } catch (_: Throwable) {
            checkingUpdates = false
        }
    }

    private fun checkAndShowPreviousCrash() {
        try {
            val detail = DiagnosticsLog.readAndClearCrashReport(this) ?: return
            newDialogBuilder()
                .setTitle("Se detectó un cierre anterior")
                .setMessage("La última vez la app se cerró inesperadamente. Puedes enviarnos el reporte para corregirlo:\n\n${detail.take(900)}")
                .setPositiveButton("Enviar reporte") { _, _ ->
                    shareTextReport("Crash DroidPulse v${BuildConfig.VERSION_NAME}", detail)
                }
                .setNeutralButton("Copiar") { _, _ -> copyTextReport(detail) }
                .setNegativeButton("Cerrar", null)
                .show()
        } catch (_: Throwable) {
        }
    }

    private fun runDiagnosticAction(action: DiagnosticAction) {
        when (action) {
            DiagnosticAction.OPEN_DEV_SETTINGS -> openDevSettings()
            DiagnosticAction.OPEN_BATTERY_SETTINGS -> openBatterySettings()
            DiagnosticAction.OPEN_APP_DETAILS -> openAppDetailsSettings()
            DiagnosticAction.SHARE_REPORT -> sendCurrentDiagnosticReport("Reporte enviado desde aviso de error")
            DiagnosticAction.OPEN_SHIZUKU -> {
                val launch = try {
                    packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                } catch (_: Throwable) {
                    null
                }
                if (launch != null) {
                    safeStartActivity(launch)
                } else {
                    safeStartActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                        "Busca 'Shizuku' en Google Play Store."
                    )
                }
            }
            DiagnosticAction.DOWNLOAD_SHIZUKU -> safeStartActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                "Busca 'Shizuku' en Google Play Store."
            )
            DiagnosticAction.REQUEST_PERMISSION -> {
                val err = shell.requestPermission(REQ_SHIZUKU)
                if (err != null) showErrorOrPopup(err) else if (shell.status() == ShizukuStatus.READY) refreshAll()
            }
            DiagnosticAction.RECHECK -> {
                updateStatusBar()
                if (shell.status() == ShizukuStatus.READY) refreshAll() else render()
            }
            DiagnosticAction.NONE -> {}
        }
    }

    private fun showIssuePopup(issue: DiagnosticIssue) {
        if (!isAlive()) return
        try {
            val builder = newDialogBuilder()
                .setTitle(issue.title)
                .setMessage(issue.message)
            if (issue.action != DiagnosticAction.NONE && !issue.actionLabel.isNullOrBlank()) {
                builder.setPositiveButton(issue.actionLabel) { _, _ -> runDiagnosticAction(issue.action) }
                builder.setNeutralButton("Enviar error") { _, _ ->
                    val report = DiagnosticsLog.buildReport(
                        context = this,
                        title = issue.title,
                        reason = issue.message,
                        extraDetail = issue.detailCode,
                    )
                    shareTextReport("Reporte DroidPulse v${BuildConfig.VERSION_NAME}", report)
                }
                builder.setNegativeButton("Cerrar", null)
            } else {
                builder.setPositiveButton("Entendido", null)
                builder.setNeutralButton("Enviar error") { _, _ ->
                    val report = DiagnosticsLog.buildReport(
                        context = this,
                        title = issue.title,
                        reason = issue.message,
                        extraDetail = issue.detailCode,
                    )
                    shareTextReport("Reporte DroidPulse v${BuildConfig.VERSION_NAME}", report)
                }
            }
            builder.show()
        } catch (_: Throwable) {
            toast("${issue.title}: ${issue.message}")
        }
    }

    private fun showErrorOrPopup(raw: String) {
        DiagnosticsLog.recordError("ui", raw)
        val oem = try {
            engine.oemFamily()
        } catch (_: Throwable) {
            Diagnostics.detectOem()
        }
        val issue = Diagnostics.classifyShellErrorForOem(raw, oem)
        if (issue != null) {
            showIssuePopup(issue)
        } else if (raw.isNotBlank()) {
            showIssuePopup(
                DiagnosticIssue(
                    title = "No se pudo completar",
                    message = raw.take(600),
                    detailCode = raw.take(600),
                )
            )
        }
    }

    private fun runTask(initialStatus: String = "Procesando...", task: () -> Unit) {
        if (busy) return
        val st = shell.status()
        if (st != ShizukuStatus.READY) {
            showIssuePopup(Diagnostics.forShizukuStatus(st))
            updateStatusBar()
            render()
            return
        }
        busy = true
        progressMessage = initialStatus
        loadingBar?.visibility = View.VISIBLE
        loadingStatusText?.apply {
            text = initialStatus
            visibility = View.VISIBLE
        }
        try {
            bg.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    DiagnosticsLog.recordError("task", "${t.javaClass.simpleName}: ${t.message}")
                    safeUi { showErrorOrPopup(t.message ?: t.javaClass.simpleName) }
                } finally {
                    runOnUiThread {
                        busy = false
                        progressMessage = ""
                        if (!isAlive()) return@runOnUiThread
                        try {
                            loadingBar?.visibility = View.GONE
                            loadingStatusText?.visibility = View.GONE
                            updateStatusBar()
                            render()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            busy = false
            loadingBar?.visibility = View.GONE
            loadingStatusText?.visibility = View.GONE
            showErrorOrPopup(t.message ?: "No se pudo iniciar la tarea.")
        }
    }

    private fun refreshAll() {
        runTask("Conectando con Shizuku...") {
            if (!shell.ensureBound()) {
                safeUi { showIssuePopup(Diagnostics.forBindFailed(engine.oemFamily(), shell.lastBindError)) }
                return@runTask
            }
            val rep = engine.generateRadiography { step -> setProgressText(step) }
            setProgressText("Verificando red y permisos...")
            val net = engine.getNetworkStatus()
            xiaomiSecMissing = engine.checkXiaomiSecurityMissing()
            displayOverrideActive = engine.hasDisplayOverrideActive()
            if (activeTurboBackup == null) {
                activeTurboBackup = engine.loadActiveTurboSnapshot()
            }
            lastReport = rep
            lastNet = net
            if (selectedGamePkg.isBlank() && rep.games.isNotEmpty()) {
                selectedGamePkg = rep.games.first().pkg
            }
        }
    }

    private fun brandGuideSteps(brandId: String): Triple<String, List<String>, String> {
        return when (brandId) {
            "transsion" -> Triple(
                "Tecno / Infinix / Itel (HiOS / XOS)",
                listOf(
                    "1. Abre Ajustes → Mi teléfono y toca 7 veces 'Número de compilación' hasta activar Opciones de desarrollador.",
                    "2. Ajustes → Batería / Power Marathon → selecciona Shizuku y DroidPulse → 'Sin restricciones' (permite inicio automático).",
                    "3. Abre Phone Master → Gestión de apps / Inicio automático → permite segundo plano para Shizuku y DroidPulse.",
                    "4. Entra a Sistema → Opciones de desarrollador → activa 'Depuración inalámbrica' (con Wi-Fi). Si ves 'Desactivar monitoreo de permisos', actívalo.",
                    "5. Abre Shizuku → 'Emparejamiento' → pon el código de 6 dígitos en la notificación y pulsa 'Iniciar'.",
                    "6. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "MUY IMPORTANTE Tecno / Infinix: el error de conexión casi siempre se debe a Power Marathon o Phone Master cerrando Shizuku en segundo plano."
            )
            "coloros" -> Triple(
                "Realme / Oppo / OnePlus (ColorOS)",
                listOf(
                    "1. Abre Ajustes → Acerca del dispositivo → Versión y toca 7 veces 'Número de compilación'.",
                    "2. Ajustes → Batería → Shizuku y DroidPulse → 'Permitir actividad en segundo plano' / sin optimizar.",
                    "3. Ajustes adicionales → Opciones de desarrollador → activa 'Depuración inalámbrica' y 'Desactivar monitoreo de permisos'.",
                    "4. Abre Shizuku → 'Emparejamiento' → ingresa el código de 6 dígitos y pulsa 'Iniciar'.",
                    "5. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "En Realme/Oppo es obligatorio activar 'Desactivar monitoreo de permisos' para modificar DNS o pausar apps en segundo plano."
            )
            "vivo" -> Triple(
                "Vivo / iQOO (FuntouchOS / OriginOS)",
                listOf(
                    "1. Abre Ajustes → Acerca del teléfono → Información de software y toca 7 veces 'Número de compilación'.",
                    "2. Ajustes → Batería → Consumo de energía en segundo plano → Shizuku y DroidPulse → 'Sin restricciones'.",
                    "3. Sistema → Opciones de desarrollador → activa 'Depuración inalámbrica' (con Wi-Fi).",
                    "4. Abre Shizuku → 'Emparejamiento' → vincula con el código de 6 dígitos y pulsa 'Iniciar'.",
                    "5. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "Consejo Vivo: activa también el inicio automático en iManager para que Shizuku no se cierre."
            )
            "samsung" -> Triple(
                "Samsung Galaxy (One UI)",
                listOf(
                    "1. Abre Ajustes → Acerca del teléfono → Información de software.",
                    "2. Toca 7 veces seguidas en 'Número de compilación' hasta activar Opciones de desarrollador.",
                    "3. Regresa a Ajustes → Opciones de desarrollador.",
                    "4. Activa 'Depuración inalámbrica' (necesitas estar en Wi-Fi para vincular).",
                    "5. Abre Shizuku → 'Emparejamiento' → 'Opciones de desarrollador' → 'Vincular con código de emparejamiento'.",
                    "6. Escribe el código de 6 dígitos en la notificación de Shizuku y pulsa 'Iniciar'.",
                    "7. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "Consejo Samsung: no hace falta cable ni PC. Si reinicias el teléfono, solo vuelve a abrir Shizuku y pulsa 'Iniciar'."
            )
            "motorola" -> Triple(
                "Motorola (MyUX / Android Puro)",
                listOf(
                    "1. Abre Configuración → Acerca del teléfono y toca 7 veces 'Número de compilación'.",
                    "2. Entra a Sistema → Opciones para desarrolladores.",
                    "3. Activa 'Depuración inalámbrica' conectado a Wi-Fi.",
                    "4. Abre Shizuku → 'Emparejamiento' → ingresa el código de 6 dígitos en la notificación.",
                    "5. Pulsa 'Iniciar' en Shizuku.",
                    "6. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "Consejo Motorola: usa Wi-Fi durante la vinculación inicial de Shizuku (después funciona sin PC ni Root)."
            )
            "generic" -> Triple(
                "Otro Android",
                listOf(
                    "1. Abre Ajustes → Acerca del dispositivo y toca 7 veces 'Número de compilación'.",
                    "2. Ve a Sistema o Ajustes adicionales → Opciones de desarrollador.",
                    "3. Activa 'Depuración inalámbrica' (si existe, activa también 'Desactivar monitoreo de permisos').",
                    "4. Pon Shizuku y DroidPulse en Batería → Sin restricciones.",
                    "5. Abre Shizuku → 'Emparejamiento' → vincula con el código de 6 dígitos y pulsa 'Iniciar'.",
                    "6. Vuelve a DroidPulse y pulsa 'Autorizar DroidPulse'.",
                ),
                "Si tu Android es 10 o anterior, Shizuku necesita activarse una vez conectándolo a una PC con el comando ADB que muestra Shizuku."
            )
            else -> Triple(
                "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
                listOf(
                    "1. Abre Ajustes → Sobre el teléfono y toca 7 veces 'Versión de MIUI / HyperOS'.",
                    "2. Ve a Ajustes adicionales → Opciones de desarrollador.",
                    "3. Activa 'Depuración USB' Y TAMBIÉN 'Depuración USB (Ajustes de seguridad)' (necesita cuenta Mi y datos/SIM).",
                    "4. Ajustes → Batería → Shizuku y DroidPulse → 'Sin restricciones'.",
                    "5. Activa 'Depuración inalámbrica' conectado a Wi-Fi.",
                    "6. Abre Shizuku → 'Emparejamiento' → 'Vincular dispositivo con código' y pon los 6 dígitos en la notificación de Shizuku.",
                    "7. Pulsa 'Iniciar' en Shizuku y vuelve a DroidPulse para autorizar.",
                ),
                "IMPORTANTE Xiaomi: sin el segundo interruptor 'Depuración USB (Ajustes de seguridad)', Android bloquea el Modo Juego Turbo y los cambios de Red/DNS."
            )
        }
    }

    private fun buildBrandSelector(onPicked: (String) -> Unit): LinearLayout {
        val row1 = listOf("xiaomi" to "Xiaomi", "transsion" to "Tecno/Infinix", "samsung" to "Samsung")
        val row2 = listOf("motorola" to "Moto", "coloros" to "Realme/Oppo", "vivo" to "Vivo", "generic" to "Otro")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            listOf(row1, row2).forEachIndexed { rowIdx, brands ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (rowIdx > 0) topMargin = dp(5) }
                }
                brands.forEachIndexed { idx, (id, label) ->
                    val active = selectedBrandGuide == id
                    val tv = TextView(this@MainActivity).apply {
                        text = label
                        gravity = Gravity.CENTER
                        textSize = 10.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (active) cBg else cMuted)
                        background = boxBg(if (active) cEmerald else cDark, if (active) cEmerald else cBorder, 6)
                        setPadding(dp(4), dp(7), dp(4), dp(7))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < brands.lastIndex) rightMargin = dp(5)
                        }
                        setOnClickListener {
                            selectedBrandGuide = id
                            onPicked(id)
                        }
                    }
                    row.addView(tv)
                }
                addView(row)
            }
        }
    }

    private fun checklistRow(stepNum: String, title: String, ok: Boolean, active: Boolean): LinearLayout {
        val badgeColor = when {
            ok -> cEmerald
            active -> cAmber
            else -> cMuted
        }
        val badgeText = when {
            ok -> "OK"
            active -> "AHORA"
            else -> "PEND."
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = boxBg(cDark, if (ok) cEmerald else if (active) cAmber else cBorder, 7)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }

            addView(TextView(this@MainActivity).apply {
                text = stepNum
                gravity = Gravity.CENTER
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cBg)
                background = boxBg(badgeColor, badgeColor, 5)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(9) }
            })
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(if (ok) cEmerald else if (active) Color.WHITE else cMuted)
                textSize = 12f
                typeface = if (active || ok) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = badgeText
                setTextColor(badgeColor)
                textSize = 10f
                typeface = Typeface.MONOSPACE
            })
        }
    }

    private fun requireShizukuCard(): View {
        val st = shell.status()
        val installed = shell.isShizukuInstalled()
        val running = st == ShizukuStatus.PERMISSION_REQUIRED || st == ShizukuStatus.READY
        val permitted = st == ShizukuStatus.READY
        val (brandTitle, steps, tip) = brandGuideSteps(selectedBrandGuide)

        return makeCard(cAmber).apply {
            addView(sectionTitle("Configuración rápida en 3 pasos (sin Root)", cAmber))
            addView(bodyText("Completa estos 3 pasos para optimizar tu celular de forma segura:"))
            addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8))
            })
            addView(checklistRow("1", "Instalar Shizuku (gratis, ~2 MB)", installed, !installed))
            addView(checklistRow("2", "Iniciar Shizuku por Depuración inalámbrica", running, installed && !running))
            addView(checklistRow("3", "Autorizar DroidPulse en Shizuku", permitted, running && !permitted))

            if (st != ShizukuStatus.PERMISSION_REQUIRED) {
                addView(TextView(this@MainActivity).apply {
                    text = "Pasos exactos para tu marca (${engine.oemFamily().displayName}):"
                    setTextColor(cText)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(8), 0, dp(2))
                })
                addView(buildBrandSelector { render() })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = boxBg(cDark, cBorder, 8)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    addView(TextView(this@MainActivity).apply {
                        text = brandTitle
                        setTextColor(cEmerald)
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, 0, 0, dp(4))
                    })
                    steps.forEach { step ->
                        addView(TextView(this@MainActivity).apply {
                            text = step
                            setTextColor(cText)
                            textSize = 11.5f
                            setPadding(0, dp(2), 0, dp(2))
                        })
                    }
                    addView(TextView(this@MainActivity).apply {
                        text = tip
                        setTextColor(cAmber)
                        textSize = 11f
                        setPadding(0, dp(6), 0, 0)
                    })
                })
            }

            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            when (st) {
                ShizukuStatus.NOT_INSTALLED -> {
                    btnRow.addView(makeButton("1. Descargar Shizuku", cEmerald, cBg) {
                        safeStartActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                            "Busca 'Shizuku' en Google Play Store."
                        )
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
                    })
                    btnRow.addView(makeButton("2. Opc. desarrollador", cDark, cText, cBorder) {
                        openDevSettings()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    })
                }
                ShizukuStatus.NOT_RUNNING -> {
                    btnRow.addView(makeButton("1. Abrir Shizuku", cEmerald, cBg) {
                        val launch = try {
                            packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        } catch (_: Throwable) {
                            null
                        }
                        if (launch != null) safeStartActivity(launch) else toast("Abre la app Shizuku desde tu pantalla de inicio.")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
                    })
                    btnRow.addView(makeButton("2. Opc. desarrollador", cDark, cText, cBorder) {
                        openDevSettings()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    })
                }
                else -> {
                    btnRow.addView(makeButton("Autorizar DroidPulse", cEmerald, cBg) {
                        val err = shell.requestPermission(REQ_SHIZUKU)
                        if (err != null) {
                            showErrorOrPopup(err)
                        } else if (shell.status() == ShizukuStatus.READY) {
                            refreshAll()
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
                    })
                }
            }
            addView(btnRow)

            val helpRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            helpRow.addView(makeButton("Ver guía completa", cDark, cSky, cSky) {
                showGuideDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
            })
            helpRow.addView(makeButton("Reportar error", cDark, cMuted, cBorder) {
                sendCurrentDiagnosticReport("Ayuda desde pantalla de configuración")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            })
            addView(helpRow)
        }
    }

    private fun openDevSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Throwable) {
            safeStartActivity(
                Intent(Settings.ACTION_SETTINGS),
                "Abre Ajustes → Opciones de desarrollador manualmente."
            )
        }
    }

    private fun makeUpdateBanner(manifest: UpdateManifest): LinearLayout {
        val accent = if (manifest.criticalUpdate) cRose else cSky
        return makeCard(accent).apply {
            addView(sectionTitle(
                if (manifest.criticalUpdate) "Actualización importante v${manifest.latestVersion}"
                else "Nueva versión disponible: v${manifest.latestVersion}",
                accent
            ))
            val notes = if (manifest.changelog.isNotEmpty()) {
                manifest.changelog.take(3).joinToString("\n") { "• $it" }
            } else {
                "Incluye mejoras de estabilidad, optimización y compatibilidad."
            }
            addView(bodyText(notes))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(makeButton("Descargar v${manifest.latestVersion}", accent, cBg) {
                safeStartActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(manifest.apkUrl)),
                    "Abre GitHub Releases para descargar el APK actualizado."
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) }
            })
            if (!manifest.criticalUpdate) {
                row.addView(makeButton("Más tarde", cDark, cMuted, cBorder) {
                    dismissUpdateBanner = true
                    render()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
                    setPadding(dp(14), 0, dp(14), 0)
                })
            }
            addView(row)
        }
    }

    private fun makeBatteryBanner(): LinearLayout {
        val oem = engine.oemFamily()
        val tip = if (oem == OemFamily.TRANSSION) {
            "Tu equipo ${oem.displayName} tiene ahorro de batería activo sobre DroidPulse (Power Marathon / Phone Master). Esto causa cierres o timeouts con Shizuku."
        } else {
            "Android tiene activo el ahorro de batería sobre DroidPulse. Ponlo en 'Sin restricciones' para evitar cortes de Shizuku."
        }
        return makeCard(cAmber).apply {
            addView(sectionTitle("Evita cierres: quita el ahorro de batería", cAmber))
            addView(bodyText(tip))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(makeButton("Ajustes de batería", cAmber, cBg) { openBatterySettings() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Ocultar", cDark, cMuted, cBorder) {
                dismissBatteryBanner = true
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38))
                setPadding(dp(14), 0, dp(14), 0)
            })
            addView(row)
        }
    }

    private fun render() {
        val container = contentContainer ?: return
        val prevScrollY = mainScroll?.scrollY ?: 0
        try {
            container.removeAllViews()

            if (safeMode) {
                container.addView(makeCard(cSky).apply {
                    addView(sectionTitle("Modo seguro activo", cSky))
                    addView(bodyText("Se desactivó la conexión automática para evitar cierres. Puedes enviar el reporte o pulsar 'Conectar y actualizar' cuando quieras."))
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    row.addView(makeButton("Conectar ahora", cEmerald, cBg) {
                        safeMode = false
                        refreshAll()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
                    })
                    row.addView(makeButton("Enviar error", cDark, cSky, cSky) {
                        sendCurrentDiagnosticReport("Abierto en modo seguro")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                    })
                    addView(row)
                })
            }

            pendingUpdate?.takeIf { !dismissUpdateBanner }?.let { upd ->
                container.addView(makeUpdateBanner(upd))
            }

            if (!dismissBatteryBanner &&
                Diagnostics.isAggressiveBatteryOem(engine.oemFamily()) &&
                !engine.isBatteryOptimizationIgnored()
            ) {
                container.addView(makeBatteryBanner())
            }

            val ready = shell.status() == ShizukuStatus.READY

            if (!ready) {
                container.addView(requireShizukuCard())
                val m = engine.readLocalMetrics()
                container.addView(
                    makeMetricsCard(
                        Build.BRAND ?: "Android",
                        Build.MODEL ?: "Dispositivo",
                        Build.VERSION.RELEASE ?: "?",
                        m
                    )
                )
                return
            }

            if (xiaomiSecMissing) {
                container.addView(makeCard(cAmber).apply {
                    addView(sectionTitle("Xiaomi / HyperOS: falta permiso de seguridad", cAmber))
                    addView(bodyText("Activa 'Opciones de desarrollador → Depuración USB (Ajustes de seguridad)' para usar Modo Juego Turbo y Red/DNS sin bloqueos."))
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    row.addView(makeButton("Abrir Ajustes dev", cAmber, cBg) { openDevSettings() }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
                    })
                    row.addView(makeButton("Reverificar", cDark, cText, cBorder) { refreshAll() }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                    })
                    addView(row)
                })
            }

            when (activeTab) {
                "radio" -> renderRadiography(container)
                "cleaner" -> renderCleaner(container)
                "turbo" -> renderTurbo(container)
                "network" -> renderNetwork(container)
                "security" -> renderSecurity(container)
            }

            mainScroll?.post {
                try {
                    mainScroll?.scrollTo(0, prevScrollY)
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            DiagnosticsLog.recordError("render", "${t.javaClass.simpleName}: ${t.message}")
            container.addView(makeCard(cRose).apply {
                addView(sectionTitle("Error mostrando vista", cRose))
                addView(bodyText("${t.javaClass.simpleName}: ${t.message}"))
                addView(makeButton("Enviar reporte", cRose, Color.WHITE) {
                    sendCurrentDiagnosticReport("Error render tab=$activeTab: ${t.message}")
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                        topMargin = dp(8)
                    }
                })
            })
        }
    }

    private fun makeMetricBarRow(label: String, valueText: String, percent: Int, barColor: Int): LinearLayout {
        val clamped = percent.coerceIn(0, 100)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))

            val header = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = label
                    setTextColor(cText)
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(TextView(this@MainActivity).apply {
                    text = valueText
                    setTextColor(barColor)
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                })
            }
            addView(header)

            val track = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                background = boxBg(Color.parseColor("#1B2230"), Color.parseColor("#1B2230"), 4)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(4)
                }
                weightSum = 100f
                val fill = View(this@MainActivity).apply {
                    background = boxBg(barColor, barColor, 4)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, clamped.toFloat())
                }
                addView(fill)
            }
            addView(track)
        }
    }

    private fun makeMetricsCard(brand: String, model: String, ver: String, m: LiveMetrics): LinearLayout {
        val ramPct = if (m.ramTotalMb > 0) (((m.ramTotalMb - m.ramAvailableMb) / m.ramTotalMb) * 100).roundToInt() else 0
        val stoPct = if (m.storageTotalGb > 0) (((m.storageTotalGb - m.storageFreeGb) / m.storageTotalGb) * 100).roundToInt() else 0
        val tempPct = ((m.temperatureC / 50.0) * 100).roundToInt().coerceIn(0, 100)
        val freeRamGb = String.format(Locale.US, "%.2f", m.ramAvailableMb / 1024.0)
        val totalRamGb = String.format(Locale.US, "%.1f", m.ramTotalMb / 1024.0)

        val ramColor = when {
            ramPct >= 82 -> cRose
            ramPct >= 68 -> cAmber
            else -> cEmerald
        }
        val stoColor = when {
            stoPct >= 88 -> cRose
            stoPct >= 75 -> cAmber
            else -> cSky
        }
        val tempColor = when {
            m.temperatureC >= 41.0 -> cRose
            m.temperatureC >= 38.0 -> cAmber
            else -> cEmerald
        }

        return makeCard().apply {
            addView(sectionTitle("$brand $model • Android $ver", cEmerald))
            addView(makeMetricBarRow("Memoria RAM ($ramPct% en uso)", "$freeRamGb / $totalRamGb GB libres", ramPct, ramColor))
            addView(makeMetricBarRow("Almacenamiento ($stoPct% en uso)", "${m.storageFreeGb} / ${m.storageTotalGb} GB libres", stoPct, stoColor))
            addView(makeMetricBarRow("Temperatura • Batería ${m.batteryLevel}%", "${m.temperatureC} °C", tempPct, tempColor))
        }
    }

    private fun renderRadiography(container: LinearLayout) {
        val rep = lastReport
        if (rep == null) {
            container.addView(makeCard().apply {
                addView(bodyText("Pulsa Actualizar para leer los datos reales de tu equipo."))
                addView(makeButton("Actualizar datos", cEmerald, cBg) { refreshAll() }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(8)
                    }
                })
            })
            return
        }

        container.addView(makeMetricsCard(rep.brand, rep.model, rep.androidVersion, rep.metrics))

        // Smart "What to do next" recommendation card
        val rec = when {
            rep.greenCount > 0 -> Triple(
                "Recomendado: limpiar ${rep.greenCount} apps de basura segura",
                "Son anuncios/telemetría verificada del catálogo v${rep.dbVersion}. 100% reversible.",
                "Ir a Semáforo" to {
                    activeTab = "cleaner"
                    updateTabStyles()
                    render()
                }
            )
            rep.metrics.storageTotalGb > 0 && (rep.metrics.storageFreeGb / rep.metrics.storageTotalGb) < 0.15 -> Triple(
                "Poco espacio libre (${rep.metrics.storageFreeGb} GB)",
                "Con menos de 15% libre el celular da tirones. Recorta caché y revisa apps antiguas sin usar.",
                "Limpiar caché" to {
                    runTask("Recortando caché del sistema...") {
                        val msg = engine.trimCaches()
                        lastReport = engine.generateRadiography { s -> setProgressText(s) }
                        safeUi { toast(msg) }
                    }
                }
            )
            rep.metrics.ramAvailableMb < 1100.0 -> Triple(
                "RAM baja disponible (${rep.metrics.ramAvailableMb.roundToInt()} MB)",
                "Cierra apps en segundo plano para ganar fluidez antes de abrir tu juego.",
                "Liberar RAM" to {
                    val targets = rep.apps.filter { !it.isSystem && it.level != "red" }.map { it.pkg }
                    runTask("Liberando memoria RAM...") {
                        val msg = engine.boostRam(targets)
                        lastReport = engine.generateRadiography { s -> setProgressText(s) }
                        safeUi { toast(msg) }
                    }
                }
            )
            else -> Triple(
                "Equipo estable • Listo para jugar",
                "Puedes activar Modo Juego Turbo o estabilizar tu Ping desde la pestaña Red.",
                "Abrir Turbo" to {
                    activeTab = "turbo"
                    updateTabStyles()
                    render()
                }
            )
        }
        container.addView(makeCard(cEmerald).apply {
            addView(sectionTitle(rec.first, cEmerald))
            addView(bodyText(rec.second))
            addView(makeButton(rec.third.first, cEmerald, cBg) { rec.third.second() }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                    topMargin = dp(8)
                }
            })
        })

        val actions = makeCard().apply {
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeButton("Liberar RAM", cEmerald, cBg) {
                val targets = rep.apps.filter { !it.isSystem && it.level != "red" }.map { it.pkg }
                runTask("Liberando memoria RAM...") {
                    val msg = engine.boostRam(targets)
                    lastReport = engine.generateRadiography { s -> setProgressText(s) }
                    safeUi { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Limpiar caché", cDark, cSky, cSky) {
                runTask("Recortando caché del sistema...") {
                    val msg = engine.trimCaches()
                    lastReport = engine.generateRadiography { s -> setProgressText(s) }
                    safeUi { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Actualizar", cDark, cText, cBorder) { refreshAll() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        }
        container.addView(actions)

        if (rep.games.isNotEmpty()) {
            container.addView(makeCard().apply {
                addView(sectionTitle("Juegos detectados (${rep.games.size})", cEmerald))
                rep.games.forEach { g ->
                    addView(makeButton("${g.icon}  ${g.name} — Configurar Turbo", cDark, cText, cBorder) {
                        selectedGamePkg = g.pkg
                        activeTab = "turbo"
                        updateTabStyles()
                        render()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                            topMargin = dp(6)
                        }
                    })
                }
            })
        }

        container.addView(makeCard().apply {
            addView(sectionTitle("Procesos activos en RAM (ps real)", cSky))
            if (rep.metrics.topProcesses.isEmpty()) {
                addView(bodyText("No se pudieron leer procesos."))
            } else {
                rep.metrics.topProcesses.take(10).forEach { p ->
                    val tag = if (p.isProtected) " [PROTEGIDO]" else ""
                    addView(metricRow(p.pkg.substringAfterLast('.') + tag, "${p.ramMb} MB"))
                }
            }
        })
    }

    private fun renderCleaner(container: LinearLayout) {
        val rep = lastReport ?: return renderRadiography(container)
        val greens = rep.apps.filter { it.level == "green" }
        val yellows = rep.apps.filter { it.level == "yellow" || it.level == "orange" }
        val reds = rep.apps.filter { it.level == "red" }

        container.addView(makeCard(cEmerald).apply {
            addView(sectionTitle("Basura segura (${greens.size})", cEmerald))
            addView(bodyText("Se crea respaldo automático antes de limpiar. Si te arrepientes, pulsa Restaurar arriba."))
            greens.forEach { app ->
                val ramInfo = if (app.liveRamMb > 0) "${app.liveRamMb} MB en uso" else "en catálogo"
                addView(metricRow(app.label, ramInfo))
            }
            if (greens.isNotEmpty() || selectedYellow.isNotEmpty()) {
                val chosen = (greens.map { it.pkg } + selectedYellow).distinct()
                addView(makeButton("Limpiar ${chosen.size} apps ahora", cEmerald, cBg) {
                    runTask {
                        val msg = engine.applyCleanup(chosen)
                        selectedYellow.clear()
                        lastReport = engine.generateRadiography()
                        safeUi {
                            if (msg.contains("Fallaron") || msg.contains("BLOQUEADO") || msg.contains("No hay apps")) {
                                val issue = Diagnostics.classifyShellError(msg, engine.isXiaomiDevice())
                                if (issue != null) showIssuePopup(issue) else showInfo("Resultado de limpieza", msg)
                            } else {
                                showInfo("Resultado de limpieza", msg)
                            }
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                        topMargin = dp(10)
                    }
                })
            } else {
                addView(bodyText("No hay basura segura pendiente en este equipo."))
            }
        })

        container.addView(makeCard(cAmber).apply {
            val filteredYellows = if (cleanerQuery.isBlank()) {
                yellows
            } else {
                val q = cleanerQuery.trim().lowercase()
                yellows.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
            }
            val limit = 40
            val suffix = if (filteredYellows.size > limit) " (mostrando top $limit por RAM)" else ""
            addView(sectionTitle("Opcionales — tú decides (${filteredYellows.size})$suffix", cAmber))

            val listHolder = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            fun populateYellows(query: String) {
                listHolder.removeAllViews()
                val q = query.trim().lowercase()
                val matches = if (q.isBlank()) yellows else yellows.filter {
                    it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q)
                }
                if (matches.isEmpty()) {
                    listHolder.addView(bodyText("Ninguna app coincide con \"$query\"."))
                    return
                }
                matches.take(limit).forEach { app ->
                    val cb = CheckBox(this@MainActivity).apply {
                        text = if (app.liveRamMb > 0) "${app.label} (${app.liveRamMb} MB en uso)" else app.label
                        setTextColor(cText)
                        textSize = 12.5f
                        isChecked = app.pkg in selectedYellow
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) selectedYellow.add(app.pkg) else selectedYellow.remove(app.pkg)
                        }
                    }
                    listHolder.addView(cb)
                }
            }

            val searchInput = EditText(this@MainActivity).apply {
                hint = "Buscar app (ej. TikTok, Facebook, browser...)"
                setHintTextColor(cMuted)
                setTextColor(cText)
                textSize = 12f
                isSingleLine = true
                background = boxBg(cDark, cBorder, 7)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setText(cleanerQuery)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6); bottomMargin = dp(6) }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        val next = s?.toString().orEmpty()
                        cleanerQuery = next
                        populateYellows(next)
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            addView(searchInput)
            populateYellows(cleanerQuery)
            addView(listHolder)
        })

        if (rep.disabledPackages.isNotEmpty()) {
            container.addView(makeCard(cSky).apply {
                addView(sectionTitle("Apps deshabilitadas (${rep.disabledPackages.size})", cSky))
                rep.disabledPackages.forEach { pkg ->
                    addView(makeButton("Reactivar: $pkg", cDark, cEmerald, cEmerald) {
                        runTask {
                            val msg = engine.enableApp(pkg)
                            lastReport = engine.generateRadiography()
                            safeUi {
                                if (msg.startsWith("No se pudo")) showErrorOrPopup(msg) else toast(msg)
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                            topMargin = dp(6)
                        }
                    })
                }
            })
        }

        container.addView(makeCard(cSky).apply {
            addView(sectionTitle("Apps viejas / sin usar (datos reales)", cSky))
            addView(bodyText("Lee las fechas reales de uso de Android (usagestats) para detectar apps que casi nunca abres."))
            addView(makeButton("Buscar apps viejas / sin usar", cDark, cSky, cSky) {
                runTask {
                    lastUnused = engine.listUnusedApps(rep.userPackages)
                    safeUi {
                        val hasHistory = lastUnused.any { it.second != "Sin uso registrado" }
                        if (lastUnused.isEmpty()) {
                            showIssuePopup(
                                DiagnosticIssue(
                                    title = "No se detectaron apps de usuario",
                                    message = "Tu sistema no reportó apps instaladas por el usuario en este momento.",
                                )
                            )
                        } else if (!hasHistory) {
                            showIssuePopup(
                                DiagnosticIssue(
                                    title = "Sin historial de uso disponible",
                                    message = "No es un fallo de DroidPulse: Android aún no guardó fechas de uso recientes (pasa tras reiniciar o en algunas ROMs). Igual te listamos tus apps para que revises cuáles ya no usas.",
                                )
                            )
                        } else {
                            toast("Analizadas ${lastUnused.size} apps de usuario.")
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                    topMargin = dp(8)
                }
            })
            lastUnused.take(15).forEach { (pkg, age) ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(2))
                }
                val infoCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                infoCol.addView(TextView(this@MainActivity).apply {
                    text = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                    setTextColor(cText)
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                })
                infoCol.addView(TextView(this@MainActivity).apply {
                    text = age
                    setTextColor(cAmber)
                    textSize = 11f
                })
                row.addView(infoCol)
                row.addView(makeButton("Desinstalar", cDark, cRose, cRose) {
                    runTask {
                        val msg = engine.uninstallRiskyApp(pkg)
                        lastUnused = lastUnused.filter { it.first != pkg }
                        lastReport = engine.generateRadiography()
                        safeUi {
                            if (msg.startsWith("No se pudo") || msg.startsWith("BLOQUEADO")) showErrorOrPopup(msg) else toast(msg)
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                    setPadding(dp(10), 0, dp(10), 0)
                    textSize = 11f
                })
                addView(row)
            }
        })

        container.addView(makeCard(cRose).apply {
            addView(sectionTitle("Protegidas (${reds.size})", cRose))
            addView(bodyText("Bloqueadas desde código (SystemUI, teclado, launcher, Google Play, telefonía, Shizuku)."))
        })
    }

    private fun renderTurbo(container: LinearLayout) {
        val rep = lastReport ?: return renderRadiography(container)

        activeTurboBackup?.let { bkp ->
            container.addView(makeCard(cEmerald).apply {
                addView(sectionTitle("Modo Juego Turbo ACTIVO", cEmerald))
                addView(bodyText("Respaldo activo: ${bkp.id}"))
                addView(makeButton("Volver a la normalidad", Color.WHITE, cBg) {
                    runTask {
                        val msg = engine.deactivateGameTurbo(bkp)
                        activeTurboBackup = null
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        lastReport = engine.generateRadiography()
                        safeUi { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(8)
                    }
                })
            })
        }

        if (displayOverrideActive && activeTurboBackup == null) {
            container.addView(makeCard(cAmber).apply {
                addView(sectionTitle("Resolución modificada detectada en tu pantalla", cAmber))
                addView(bodyText("Si tu pantalla quedó escalada por una sesión anterior, pulsa aquí para restaurarla al 100% nativo al instante."))
                addView(makeButton("Restaurar pantalla original (100%)", cAmber, cBg) {
                    runTask {
                        val msg = engine.emergencyResetDisplayAndAnimations(rep.games.map { it.pkg })
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        safeUi { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(8)
                    }
                })
            })
        }

        val gameOptions = mutableListOf<Pair<String, String>>()
        rep.games.forEach { gameOptions.add("${it.icon} ${it.name}" to it.pkg) }
        rep.userPackages.filter { pkg -> rep.games.none { it.pkg == pkg } }.forEach { pkg ->
            gameOptions.add(pkg to pkg)
        }
        gameOptions.add("Solo bloquear 2do plano y animaciones (sin juego específico)" to "")

        container.addView(makeCard().apply {
            addView(sectionTitle("1. Elige tu juego", cEmerald))
            val spinner = makeDarkSpinner(gameOptions.map { it.first }).apply {
                val idx = gameOptions.indexOfFirst { it.second == selectedGamePkg }.coerceAtLeast(0)
                setSelection(idx)
            }
            addView(spinner)

            addView(sectionTitle("2. Escalado interno del juego (Seguro)", cSky).apply {
                setPadding(0, dp(12), 0, dp(2))
            })
            addView(bodyText("En Android 12+ escala SOLO el juego (Game Mode) sin encoger tu pantalla, teclado, huella ni apagar Shizuku."))
            val scales = listOf(100 to "100% Nativa", 85 to "85% Balanceado", 75 to "75% Recomendado", 65 to "65% Máximo FPS")
            val scaleSpinner = makeDarkSpinner(scales.map { it.second }).apply {
                val sIdx = scales.indexOfFirst { it.first == selectedScalePct }
                setSelection(if (sIdx >= 0) sIdx else 2)
            }
            addView(scaleSpinner)

            addView(makeButton("Activar Modo Juego Turbo", cEmerald, cBg) {
                val chosenGame = gameOptions.getOrNull(spinner.selectedItemPosition)?.second ?: ""
                val chosenScale = scales.getOrNull(scaleSpinner.selectedItemPosition)?.first ?: 75
                if (chosenGame.isBlank() && chosenScale < 100) {
                    showIssuePopup(
                        DiagnosticIssue(
                            title = "Falta elegir un juego",
                            message = "Para bajar la resolución al $chosenScale% de forma segura (sin encoger la pantalla del celular ni desconectar Shizuku), primero selecciona un juego en el paso 1.\n\nSi solo quieres bloquear apps en segundo plano y animaciones, elige '100% Nativa'.",
                        )
                    )
                    return@makeButton
                }
                selectedGamePkg = chosenGame
                selectedScalePct = chosenScale
                val pauseApps = rep.apps.filter { !it.isSystem && it.level != "red" && it.pkg != chosenGame }.map { it.pkg }
                runTask {
                    val (bkp, msg) = engine.activateGameTurbo(chosenGame, chosenScale, pauseApps, false)
                    activeTurboBackup = bkp
                    displayOverrideActive = engine.hasDisplayOverrideActive()
                    safeUi { showInfo("Modo Juego Turbo", msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                    topMargin = dp(14)
                }
            })

            addView(makeButton("Restaurar pantalla y animaciones (100%)", cDark, cMuted, cBorder) {
                runTask {
                    val bkp = activeTurboBackup
                    val msg = if (bkp != null) {
                        engine.deactivateGameTurbo(bkp)
                    } else {
                        engine.emergencyResetDisplayAndAnimations(rep.games.map { it.pkg })
                    }
                    activeTurboBackup = null
                    displayOverrideActive = engine.hasDisplayOverrideActive()
                    safeUi { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                    topMargin = dp(8)
                }
            })
        })
    }

    private fun renderNetwork(container: LinearLayout) {
        val net = lastNet
        container.addView(makeCard().apply {
            addView(sectionTitle("DNS Privado + Prioridad de Red", cSky))
            if (net != null) {
                addView(bodyText("Estado actual: DNS=${if (net.privateDnsMode == "hostname") net.privateDnsHost else "automático"} • Ahorro datos fondo=${if (net.restrictBackground) "ON" else "OFF"}"))
            }

            val dnsList = listOf("cloudflare" to "Cloudflare (1.1.1.1)", "adguard" to "AdGuard Anti-Ads", "google" to "Google DNS", "auto" to "Automático (Operadora)")
            val dnsSpinner = makeDarkSpinner(dnsList.map { it.second }).apply {
                setSelection(dnsList.indexOfFirst { it.first == selectedDns }.coerceAtLeast(0))
            }
            addView(dnsSpinner)

            val cbRestrict = CheckBox(this@MainActivity).apply {
                text = "Restringir tráfico de fondo (netpolicy, datos medidos)"
                setTextColor(cText)
                isChecked = true
            }
            val cbWifi = CheckBox(this@MainActivity).apply {
                text = "Evitar ahorro de energía en Wi-Fi"
                setTextColor(cText)
                isChecked = true
            }
            addView(cbRestrict)
            addView(cbWifi)

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(makeButton("Aplicar Red", cEmerald, cBg) {
                selectedDns = dnsList.getOrNull(dnsSpinner.selectedItemPosition)?.first ?: "cloudflare"
                runTask {
                    val msg = engine.applyNetworkBoost(selectedDns, selectedGamePkg.ifBlank { null }, cbRestrict.isChecked, cbWifi.isChecked)
                    lastNet = engine.getNetworkStatus()
                    safeUi {
                        if (msg.contains("No se pudo") || msg.contains("avisos")) {
                            showErrorOrPopup(msg)
                        } else {
                            toast(msg)
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Restaurar", cDark, cText, cBorder) {
                runTask {
                    val msg = engine.resetNetwork()
                    lastNet = engine.getNetworkStatus()
                    safeUi { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        })

        container.addView(makeCard().apply {
            addView(sectionTitle("Medidor real de Ping y Jitter", cSky))
            val hosts = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")
            val hostSpinner = makeDarkSpinner(hosts)
            addView(hostSpinner)
            addView(makeButton("Medir Ping (6 paquetes reales)", cDark, cSky, cSky) {
                val h = hosts.getOrNull(hostSpinner.selectedItemPosition) ?: "1.1.1.1"
                runTask {
                    val res = engine.measurePing(h)
                    res.onSuccess { lastPing = it }
                    res.onFailure { err -> safeUi { showErrorOrPopup(err.message ?: "Error en ping") } }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(8)
                }
            })

            lastPing?.let { p ->
                addView(metricRow("Host", p.targetHost))
                addView(metricRow("Mín / Prom / Máx", "${p.minMs} / ${p.avgMs} / ${p.maxMs} ms"))
                addView(metricRow("Jitter / Pérdida", "${p.jitterMs} ms • ${p.packetLossPct}%"))
                addView(bodyText("Muestras: ${p.samples.joinToString(" • ") { "$it ms" }}"))
            }
        })
    }

    private fun renderSecurity(container: LinearLayout) {
        container.addView(makeCard().apply {
            addView(sectionTitle("Escáner de Permisos Peligrosos", cAmber))
            addView(bodyText("Analiza APKs instalados fuera de tiendas oficiales (incluye APK manual / null) con permisos de Accesibilidad, SMS, Overlay o instalar otras apps."))
            addView(makeButton("Escanear equipo ahora", cAmber, cBg) {
                runTask {
                    lastFindings = engine.scanSecurity()
                    safeUi {
                        toast(
                            if (lastFindings.isEmpty()) "Sin alertas detectadas."
                            else "Detectadas ${lastFindings.size} apps con permisos sensibles."
                        )
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(8)
                }
            })
        })

        if (lastFindings.isNotEmpty()) {
            lastFindings.forEach { f ->
                val color = if (f.riskLevel == "high") cRose else cAmber
                container.addView(makeCard(color).apply {
                    addView(sectionTitle("${if (f.riskLevel == "high") "RIESGO ALTO" else "PRECAUCIÓN"} • ${f.pkg}", color))
                    addView(bodyText("${f.summary}\nPermisos: ${f.permissions.joinToString(", ")}"))
                    addView(makeButton("Desinstalar app", cRose, Color.WHITE) {
                        runTask {
                            val msg = engine.uninstallRiskyApp(f.pkg)
                            lastFindings = lastFindings.filter { it.pkg != f.pkg }
                            safeUi {
                                if (msg.startsWith("No se pudo") || msg.startsWith("BLOQUEADO")) showErrorOrPopup(msg) else toast(msg)
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                            topMargin = dp(8)
                        }
                    })
                })
            }
        }
    }

    private fun newDialogBuilder(): AlertDialog.Builder {
        return try {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        } catch (_: Throwable) {
            AlertDialog.Builder(this)
        }
    }

    private fun showRestoreDialog() {
        if (!isAlive()) return
        val backups = engine.listBackups()
        if (backups.isEmpty()) {
            toast("Aún no hay respaldos guardados.")
            return
        }
        val labels = backups.map { "${it.label} (${it.modifiedPackages.size} apps)" }.toTypedArray()
        try {
            newDialogBuilder()
                .setTitle("Me arrepentí — Elegir respaldo")
                .setItems(labels) { _, which ->
                    val chosen = backups.getOrNull(which) ?: return@setItems
                    runTask {
                        val msg = engine.restoreBackup(chosen.id)
                        if (chosen.id == activeTurboBackup?.id || chosen.restoreDisplay) {
                            activeTurboBackup = null
                            engine.saveActiveTurboId(null)
                        }
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        lastReport = engine.generateRadiography()
                        safeUi { showInfo("Restauración", msg) }
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        } catch (t: Throwable) {
            toast("No se pudo abrir restaurador: ${t.message}")
        }
    }

    private fun showGuideDialog() {
        if (!isAlive()) return
        try {
            val scroll = ScrollView(this)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cBg)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            var dialogRef: AlertDialog? = null

            fun rebuildGuide() {
                box.removeAllViews()
                val (brandTitle, steps, tip) = brandGuideSteps(selectedBrandGuide)

                box.addView(sectionTitle("Cómo activar DroidPulse (sin Root ni PC)", cEmerald))
                box.addView(bodyText(
                    "DroidPulse Android tiene las mismas funciones reales que la versión de Windows. " +
                        "Solo necesita activarse una vez mediante Shizuku y la Depuración inalámbrica de Android."
                ))

                box.addView(TextView(this).apply {
                    text = "1. Elige la marca de tu celular"
                    setTextColor(cSky)
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(12), 0, dp(2))
                })
                box.addView(buildBrandSelector { rebuildGuide() })

                box.addView(makeCard(cEmerald).apply {
                    addView(sectionTitle(brandTitle, cEmerald))
                    steps.forEach { s ->
                        addView(TextView(this@MainActivity).apply {
                            text = s
                            setTextColor(cText)
                            textSize = 12f
                            setPadding(0, dp(3), 0, dp(3))
                        })
                    }
                    addView(TextView(this@MainActivity).apply {
                        text = tip
                        setTextColor(cAmber)
                        textSize = 11.5f
                        setPadding(0, dp(6), 0, 0)
                    })
                })

                box.addView(makeCard(cSky).apply {
                    addView(sectionTitle("2. Qué hace cada pestaña", cSky))
                    val items = listOf(
                        "Inicio" to "Lee RAM, almacenamiento, temperatura y procesos reales en vivo. Incluye 'Liberar RAM' y 'Limpiar caché'.",
                        "Semáforo" to "Verde: basura segura. Amarillo: apps opcionales que tú marcas. Abajo: busca apps viejas que casi no abres. Rojo: sistema vital bloqueado.",
                        "Turbo" to "Baja temporalmente la resolución (ej. 75%), bloquea procesos de fondo dando prioridad exclusiva al juego y se restaura en 1 clic.",
                        "Red" to "Activa DNS privado (Cloudflare / AdGuard / Google), restringe datos de fondo en redes medidas y mide tu Ping y Jitter reales.",
                        "Seguridad" to "Escanea APKs instalados fuera de tiendas oficiales (incluye APK manual) con permisos peligrosos.",
                        "Restaurar" to "Botón rojo arriba a la derecha. Recupera apps limpiadas y pantalla usando el respaldo guardado en tu teléfono.",
                    )
                    items.forEach { (title, desc) ->
                        addView(TextView(this@MainActivity).apply {
                            text = "• $title: $desc"
                            setTextColor(cText)
                            textSize = 11.5f
                            setPadding(0, dp(3), 0, dp(3))
                        })
                    }
                })

                box.addView(makeCard(cBorder).apply {
                    addView(sectionTitle("3. Dudas frecuentes", cAmber))
                    addView(bodyText(
                        "• ¿Necesito Root? NO. Todo funciona sin Root y sin perder garantía.\n" +
                            "• ¿Necesito PC? NO en Android 11+ (se activa con Depuración inalámbrica).\n" +
                            "• ¿Qué pasa si reinicio el celular? Solo abre Shizuku y vuelve a pulsar 'Iniciar'.\n" +
                            "• ¿Dónde se guardan los respaldos? En el almacenamiento interno de DroidPulse (si desinstalas la app, se borran)."
                    ))
                })

                box.addView(makeCard(cBorder).apply {
                    addView(sectionTitle("4. Actualizaciones y diagnóstico", cEmerald))
                    val rulesVer = lastReport?.dbVersion ?: engine.loadDatabase().version
                    addView(bodyText(
                        "• Versión instalada: DroidPulse v${BuildConfig.VERSION_NAME} (Reglas v$rulesVer)\n" +
                            "• Equipo detectado: ${Build.BRAND} ${Build.MODEL} (${engine.oemFamily().displayName})\n" +
                            "• ROM: ${DiagnosticsLog.detectRomSummary()}"
                    ))
                    val toolRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(8), 0, 0)
                    }
                    toolRow.addView(makeButton("Buscar actualizaciones", cDark, cEmerald, cEmerald) {
                        checkUpdatesAsync(force = true)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
                    })
                    toolRow.addView(makeButton("Enviar diagnóstico", cDark, cAmber, cAmber) {
                        sendCurrentDiagnosticReport("Diagnóstico enviado desde la Guía")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                    })
                    addView(toolRow)
                })

                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, dp(8))
                }
                actions.addView(makeButton("Opciones dev", cDark, cText, cBorder) { openDevSettings() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) }
                })
                actions.addView(makeButton("Descargar Shizuku", cDark, cSky, cSky) {
                    safeStartActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                        "Busca 'Shizuku' en Google Play Store."
                    )
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                })
                box.addView(actions)

                box.addView(makeButton("Entendido", cEmerald, cBg) { dialogRef?.dismiss() }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
                })
            }

            scroll.addView(box)
            val dlg = newDialogBuilder()
                .setTitle("Guía — DroidPulse Android")
                .setView(scroll)
                .create()
            dialogRef = dlg
            rebuildGuide()
            dlg.show()
        } catch (t: Throwable) {
            toast("Error abriendo guía: ${t.message}")
        }
    }

    private fun showInfo(title: String, msg: String) {
        if (!isAlive()) return
        try {
            newDialogBuilder()
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show()
        } catch (_: Throwable) {
            toast(msg)
        }
    }

    private fun makeDarkSpinner(items: List<String>): Spinner {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (super.getView(position, convertView, parent) as? TextView) ?: TextView(this@MainActivity)
                tv.setTextColor(cText)
                tv.textSize = 12.5f
                tv.setPadding(dp(10), dp(10), dp(10), dp(10))
                return tv
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (super.getDropDownView(position, convertView, parent) as? TextView) ?: TextView(this@MainActivity)
                tv.setTextColor(cText)
                tv.setBackgroundColor(cSurface)
                tv.textSize = 13f
                tv.setPadding(dp(14), dp(12), dp(14), dp(12))
                return tv
            }
        }
        return Spinner(this).apply {
            this.adapter = adapter
            background = boxBg(cDark, cBorder, 8)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
    }

    private fun makeCard(borderColor: Int = cBorder): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBg(cSurface, borderColor, 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun sectionTitle(text: String, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
    }

    private fun bodyText(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(cMuted)
            textSize = 12f
            setLineSpacing(dp(2).toFloat(), 1f)
        }
    }

    private fun metricRow(label: String, value: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(cText)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(10) }
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                gravity = Gravity.END
                setTextColor(cEmerald)
                textSize = 12f
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
    }

    private fun makeButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        strokeColor: Int = bgColor,
        onClick: () -> Unit,
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(fgColor)
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            background = boxBg(bgColor, strokeColor, 8)
            setOnClickListener {
                try {
                    onClick()
                } catch (t: Throwable) {
                    toast("Error: ${t.message}")
                }
            }
        }
    }

    private fun toast(msg: String) {
        if (!isAlive()) return
        try {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val EXTRA_SAFE_MODE = "extra_safe_mode"
    }
}
