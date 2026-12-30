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
import android.view.WindowInsetsController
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
    private val tabButtons = mutableMapOf<String, LinearLayout>()
    private val tabLabels = mutableMapOf<String, TextView>()
    private val tabIcons = mutableMapOf<String, TextView>()

    @Volatile private var uiReady = false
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

    // Warm Alabaster + Wine Red palette
    private val cBg = Color.parseColor("#F7F3F4")
    private val cSurface = Color.parseColor("#FFFFFF")
    private val cSoft = Color.parseColor("#F1EAEC")
    private val cBorder = Color.parseColor("#E9DFE2")
    private val cWine = Color.parseColor("#7C1D35")
    private val cWineLight = Color.parseColor("#A42848")
    private val cWineDark = Color.parseColor("#541122")
    private val cWineSoft = Color.parseColor("#F8E9ED")
    private val cObsidian = Color.parseColor("#231418")
    private val cGood = Color.parseColor("#1F8A5B")
    private val cGoodSoft = Color.parseColor("#E6F5EE")
    private val cAmber = Color.parseColor("#B46914")
    private val cAmberSoft = Color.parseColor("#FDF2E4")
    private val cDanger = Color.parseColor("#B91C1C")
    private val cDangerSoft = Color.parseColor("#FDECEC")
    private val cText = Color.parseColor("#1E1316")
    private val cMuted = Color.parseColor("#6E5A60")
    private val cSubtle = Color.parseColor("#9B898E")

    private val permListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        safeUi {
            if (code == REQ_SHIZUKU && result == PackageManager.PERMISSION_GRANTED) {
                toast("¡Listo! Revisando tu celular...")
                refreshAll()
            } else {
                toast("Necesitamos ese permiso para ayudarte sin Root.")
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
        applyLightSystemBars()
        DiagnosticsLog.crumb("main.onCreate.start")
        safeMode = intent?.getBooleanExtra(EXTRA_SAFE_MODE, false) == true
        try {
            shell = ShizukuShell(this)
            engine = OptimizerEngine(this, shell)
            updater = UpdateManager(this)
            activeTurboBackup = engine.loadActiveTurboSnapshot()
            selectedBrandGuide = engine.oemFamily().guideId

            // Build all views BEFORE registering sticky Shizuku listeners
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

    private fun applyLightSystemBars() {
        try {
            window.statusBarColor = cBg
            window.navigationBarColor = cBg
            if (Build.VERSION.SDK_INT >= 30) {
                window.insetsController?.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            } else {
                @Suppress("DEPRECATION")
                var flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                if (Build.VERSION.SDK_INT >= 26) {
                    @Suppress("DEPRECATION")
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = flags
            }
        } catch (_: Throwable) {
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
            try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
            try { Shizuku.removeBinderReceivedListener(binderListener) } catch (_: Throwable) {}
            try { Shizuku.removeBinderDeadListener(deadListener) } catch (_: Throwable) {}
            listenersRegistered = false
        }
        try { if (::shell.isInitialized) shell.unbind() } catch (_: Throwable) {}
        try { bg.shutdownNow() } catch (_: Throwable) {}
        try { netBg.shutdownNow() } catch (_: Throwable) {}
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

    private fun safeStartActivity(intent: Intent, fallbackMsg: String = "No encontramos una app para abrir esto.") {
        try {
            startActivity(intent)
        } catch (_: Throwable) {
            toast(fallbackMsg)
        }
    }

    private fun showFatalFallback(t: Throwable, prebuiltReport: String? = null) {
        try {
            val detail = prebuiltReport ?: DiagnosticsLog.buildReport(
                context = this,
                title = "DroidPulse no pudo iniciar",
                reason = "Evitamos que la app se cerrara en silencio.",
                throwable = t,
            )
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(cBg)
                setPadding(dp(18), dp(24), dp(18), dp(24))
                setOnApplyWindowInsetsListener { v, insets ->
                    @Suppress("DEPRECATION")
                    v.setPadding(dp(18), insets.systemWindowInsetTop + dp(18), dp(18), insets.systemWindowInsetBottom + dp(18))
                    insets
                }
            }
            box.addView(makeHeroCard("Algo impidió abrir la app", "Envíanos este detalle para solucionarlo rápido.", "Enviar ahora") {
                shareTextReport("Aviso DroidPulse v${BuildConfig.VERSION_NAME}", detail)
            })
            box.addView(makeCard().apply {
                addView(makePillButton("Copiar detalle", cWine, Color.WHITE) { copyTextReport(detail) })
                addView(TextView(this@MainActivity).apply {
                    text = detail
                    setTextColor(cText)
                    textSize = 10.5f
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    setPadding(0, dp(12), 0, 0)
                })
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
            startActivity(Intent.createChooser(send, "Enviar detalle"))
        } catch (_: Throwable) {
            copyTextReport(text)
        }
    }

    private fun copyTextReport(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DroidPulse Reporte", text))
            toast("Copiado. Ya puedes pegarlo y enviarlo.")
        } catch (_: Throwable) {
            toast("No se pudo copiar automáticamente.")
        }
    }

    private fun sendCurrentDiagnosticReport(reason: String = "Reporte enviado desde la app") {
        val report = DiagnosticsLog.buildReport(
            context = this,
            title = "Diagnóstico DroidPulse",
            reason = reason,
            extraDetail = "Seccion=$activeTab modoSeguro=$safeMode tieneDatos=${lastReport != null}",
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
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (_: Throwable) {
            safeStartActivity(Intent(Settings.ACTION_SETTINGS), "Abre Ajustes → Aplicaciones → DroidPulse → Batería.")
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun roundedBg(fill: Int, stroke: Int = fill, radiusDp: Int = 20, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
        }
    }

    private fun wineGradientBg(radiusDp: Int = 22): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(cWineLight, cWineDark)
        ).apply { cornerRadius = dp(radiusDp).toFloat() }
    }

    private fun circleBg(fill: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
        }
    }

    private fun buildRootUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                v.setPadding(0, top, 0, bottom)
                insets
            }
        }

        // Clean, airy top header inspired by reference image
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }

        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(TextView(this).apply {
            text = "DroidPulse"
            setTextColor(cText)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
        })
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }
            background = circleBg(cAmber)
        }
        val stText = TextView(this).apply {
            text = "Revisando estado..."
            setTextColor(cMuted)
            textSize = 12f
        }
        statusDot = dot
        statusText = stText
        statusRow.addView(dot)
        statusRow.addView(stText)
        brandCol.addView(statusRow)
        topBar.addView(brandCol)

        // Friendly rounded pill actions (Guía & Deshacer)
        val guideBtn = makeSmallChip("Guía", cWineSoft, cWine) { showGuideDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                rightMargin = dp(8)
            }
        }
        topBar.addView(guideBtn)

        val undoBtn = makeSmallChip("↺ Deshacer", cSurface, cText, cBorder) { showRestoreDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
            elevation = dp(2).toFloat()
        }
        topBar.addView(undoBtn)
        root.addView(topBar)

        // Soft loading indicator + friendly step text
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
            indeterminateTintList = ColorStateList.valueOf(cWine)
        }
        loadingBar = bar
        root.addView(bar)

        val lText = TextView(this).apply {
            text = ""
            setTextColor(cWine)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundedBg(cWineSoft, cBorder, 16)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(18), dp(2), dp(18), dp(6)) }
            visibility = View.GONE
        }
        loadingStatusText = lText
        root.addView(lText)

        // Scrollable Body
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
            clipToPadding = false
        }
        mainScroll = scroll
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(16))
        }
        contentContainer = container
        scroll.addView(container)
        root.addView(scroll)

        // Floating pill bottom navigation bar (signature reference detail)
        val navWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(14), dp(6), dp(14), dp(12))
        }
        val navPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cSurface, cBorder, 30)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(6).toFloat()
        }
        val tabs = listOf(
            Triple("radio", "Inicio", "●"),
            Triple("cleaner", "Limpiar", "✦"),
            Triple("turbo", "Juegos", "▶"),
            Triple("network", "Red", "◈"),
            Triple("security", "Cuidar", "✓"),
        )
        tabs.forEach { (id, label, iconChar) ->
            val tabBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    activeTab = id
                    updateTabStyles()
                    render()
                }
            }
            val iconTv = TextView(this).apply {
                text = iconChar
                textSize = 11f
                setPadding(0, 0, dp(4), 0)
            }
            val labelTv = TextView(this).apply {
                text = label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
            }
            tabBox.addView(iconTv)
            tabBox.addView(labelTv)
            tabButtons[id] = tabBox
            tabIcons[id] = iconTv
            tabLabels[id] = labelTv
            navPill.addView(tabBox)
        }
        navWrapper.addView(navPill)
        root.addView(navWrapper)

        updateTabStyles()
        setContentView(root)
    }

    private fun updateTabStyles() {
        tabButtons.forEach { (id, box) ->
            val active = id == activeTab
            val lp = box.layoutParams as LinearLayout.LayoutParams
            lp.weight = if (active) 1.35f else 0.9f
            box.layoutParams = lp
            box.background = if (active) roundedBg(cObsidian, cObsidian, 24, 0) else null
            tabIcons[id]?.apply {
                setTextColor(if (active) Color.parseColor("#F3B7C7") else cSubtle)
                visibility = if (active) View.VISIBLE else View.GONE
            }
            tabLabels[id]?.apply {
                setTextColor(if (active) Color.WHITE else cMuted)
                textSize = if (active) 11.5f else 10.5f
            }
        }
    }

    private fun updateStatusBar() {
        val st = shell.status()
        val (color, label) = when (st) {
            ShizukuStatus.READY -> cGood to "Tu celular está listo"
            ShizukuStatus.PERMISSION_REQUIRED -> cAmber to "Un toque más para empezar"
            ShizukuStatus.NOT_RUNNING -> cAmber to "Falta encender Shizuku"
            ShizukuStatus.NOT_INSTALLED -> cWine to "Falta instalar Shizuku"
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
        if (force) toast("Buscando novedades...")
        try {
            netBg.execute {
                try {
                    val res = updater.checkForUpdates(force)
                    safeUi {
                        if (res.rulesUpdatedTo != null) {
                            toast("Lista de limpieza al día (v${res.rulesUpdatedTo}).")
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
                                toast("Ya tienes la versión más reciente (v${BuildConfig.VERSION_NAME}).")
                            }
                        }
                    }
                } catch (t: Throwable) {
                    DiagnosticsLog.recordError("update.async", "${t.javaClass.simpleName}: ${t.message}")
                    if (force) safeUi { toast("No pudimos revisar ahora: ${t.message}") }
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
                .setTitle("La última vez se cerró la app")
                .setMessage("Guardamos lo que pasó para poder ayudarte. ¿Quieres enviarnos el reporte?")
                .setPositiveButton("Enviar reporte") { _, _ ->
                    shareTextReport("Aviso DroidPulse v${BuildConfig.VERSION_NAME}", detail)
                }
                .setNeutralButton("Copiar") { _, _ -> copyTextReport(detail) }
                .setNegativeButton("Ahora no", null)
                .show()
        } catch (_: Throwable) {
        }
    }

    private fun runDiagnosticAction(action: DiagnosticAction) {
        when (action) {
            DiagnosticAction.OPEN_DEV_SETTINGS -> openDevSettings()
            DiagnosticAction.OPEN_BATTERY_SETTINGS -> openBatterySettings()
            DiagnosticAction.OPEN_APP_DETAILS -> openAppDetailsSettings()
            DiagnosticAction.SHARE_REPORT -> sendCurrentDiagnosticReport("Reporte enviado desde aviso")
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
                        "Busca 'Shizuku' en Play Store."
                    )
                }
            }
            DiagnosticAction.DOWNLOAD_SHIZUKU -> safeStartActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                "Busca 'Shizuku' en Play Store."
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
            } else {
                builder.setPositiveButton("Entendido", null)
            }
            builder.setNeutralButton("Enviar error") { _, _ ->
                val report = DiagnosticsLog.buildReport(
                    context = this,
                    title = issue.title,
                    reason = issue.message,
                    extraDetail = issue.detailCode,
                )
                shareTextReport("Reporte DroidPulse v${BuildConfig.VERSION_NAME}", report)
            }
            if (issue.action != DiagnosticAction.NONE && !issue.actionLabel.isNullOrBlank()) {
                builder.setNegativeButton("Cerrar", null)
            }
            builder.show()
        } catch (_: Throwable) {
            toast("${issue.title}: ${issue.message}")
        }
    }

    private fun showErrorOrPopup(raw: String) {
        DiagnosticsLog.recordError("ui", raw)
        val oem = try { engine.oemFamily() } catch (_: Throwable) { Diagnostics.detectOem() }
        val issue = Diagnostics.classifyShellErrorForOem(raw, oem)
        if (issue != null) {
            showIssuePopup(issue)
        } else if (raw.isNotBlank()) {
            showIssuePopup(
                DiagnosticIssue(
                    title = "No se pudo terminar",
                    message = raw.take(600),
                    detailCode = raw.take(600),
                )
            )
        }
    }

    private fun runTask(initialStatus: String = "Un momento...", task: () -> Unit) {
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
            showErrorOrPopup(t.message ?: "No se pudo iniciar esta acción.")
        }
    }

    private fun refreshAll() {
        runTask("Conectando con tu celular...") {
            if (!shell.ensureBound()) {
                safeUi { showIssuePopup(Diagnostics.forBindFailed(engine.oemFamily(), shell.lastBindError)) }
                return@runTask
            }
            val rep = engine.generateRadiography { step -> setProgressText(friendlyStep(step)) }
            setProgressText("Revisando tu conexión...")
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

    private fun friendlyStep(raw: String): String {
        val low = raw.lowercase()
        return when {
            low.contains("catálogo") -> "Cargando lista de limpieza..."
            low.contains("ram") -> "Midiendo memoria y batería..."
            low.contains("teclado") -> "Protegiendo tus apps importantes..."
            low.contains("consumo") -> "Viendo qué apps gastan memoria..."
            low.contains("listando") -> "Revisando tus apps instaladas..."
            low.contains("clasificando") -> "Preparando recomendaciones..."
            else -> raw
        }
    }

    private fun brandGuideSteps(brandId: String): Triple<String, List<String>, String> {
        return when (brandId) {
            "transsion" -> Triple(
                "Tecno / Infinix / Itel",
                listOf(
                    "1. Ve a Ajustes → Mi teléfono y toca 7 veces 'Número de compilación'.",
                    "2. En Ajustes → Batería / Power Marathon, deja Shizuku y DroidPulse en 'Sin restricciones'.",
                    "3. Abre Phone Master → Gestión de apps y permite que funcionen en segundo plano.",
                    "4. Ve a Sistema → Opciones de desarrollador → activa 'Depuración inalámbrica' (con Wi-Fi). Si ves 'Desactivar monitoreo de permisos', actívalo.",
                    "5. Abre Shizuku → Emparejamiento → escribe el código de 6 dígitos en la notificación y pulsa 'Iniciar'.",
                    "6. Vuelve aquí y toca 'Permitir'.",
                ),
                "En Tecno e Infinix casi siempre falla cuando el ahorro de batería cierra Shizuku."
            )
            "coloros" -> Triple(
                "Realme / Oppo / OnePlus",
                listOf(
                    "1. Ve a Ajustes → Acerca del dispositivo → Versión y toca 7 veces 'Número de compilación'.",
                    "2. En Batería, permite segundo plano para Shizuku y DroidPulse.",
                    "3. En Opciones de desarrollador, activa 'Depuración inalámbrica' y 'Desactivar monitoreo de permisos'.",
                    "4. Abre Shizuku → Emparejamiento → pon el código de 6 dígitos y pulsa 'Iniciar'.",
                    "5. Vuelve aquí y toca 'Permitir'.",
                ),
                "En Realme/Oppo es clave activar 'Desactivar monitoreo de permisos'."
            )
            "vivo" -> Triple(
                "Vivo / iQOO",
                listOf(
                    "1. Ve a Ajustes → Acerca del teléfono → Información de software y toca 7 veces 'Número de compilación'.",
                    "2. En Batería → segundo plano, pon Shizuku y DroidPulse 'Sin restricciones'.",
                    "3. En Opciones de desarrollador, activa 'Depuración inalámbrica' (con Wi-Fi).",
                    "4. Abre Shizuku → Emparejamiento → vincula con el código y pulsa 'Iniciar'.",
                    "5. Vuelve aquí y toca 'Permitir'.",
                ),
                "Activa también inicio automático en iManager para evitar cierres."
            )
            "samsung" -> Triple(
                "Samsung Galaxy",
                listOf(
                    "1. Ve a Ajustes → Acerca del teléfono → Información de software.",
                    "2. Toca 7 veces en 'Número de compilación'.",
                    "3. Regresa a Ajustes → Opciones de desarrollador y activa 'Depuración inalámbrica' (con Wi-Fi).",
                    "4. Abre Shizuku → Emparejamiento → escribe el código de 6 dígitos en la notificación y pulsa 'Iniciar'.",
                    "5. Vuelve aquí y toca 'Permitir'.",
                ),
                "No necesitas cable ni computadora. Si reinicias, solo vuelve a tocar 'Iniciar' en Shizuku."
            )
            "motorola" -> Triple(
                "Motorola",
                listOf(
                    "1. Ve a Configuración → Acerca del teléfono y toca 7 veces 'Número de compilación'.",
                    "2. Entra a Sistema → Opciones para desarrolladores y activa 'Depuración inalámbrica' (con Wi-Fi).",
                    "3. Abre Shizuku → Emparejamiento → pon el código de 6 dígitos y pulsa 'Iniciar'.",
                    "4. Vuelve aquí y toca 'Permitir'.",
                ),
                "Solo necesitas Wi-Fi la primera vez; después funciona sin PC y sin Root."
            )
            "generic" -> Triple(
                "Otro Android",
                listOf(
                    "1. Ve a Ajustes → Acerca del dispositivo y toca 7 veces 'Número de compilación'.",
                    "2. En Opciones de desarrollador, activa 'Depuración inalámbrica' (y 'Desactivar monitoreo de permisos' si sale).",
                    "3. En Batería, deja Shizuku y DroidPulse en 'Sin restricciones'.",
                    "4. Abre Shizuku → vincula con el código de 6 dígitos y pulsa 'Iniciar'.",
                    "5. Vuelve aquí y toca 'Permitir'.",
                ),
                "En Android 10 o anterior, Shizuku se activa una vez con PC."
            )
            else -> Triple(
                "Xiaomi / Redmi / POCO",
                listOf(
                    "1. Ve a Ajustes → Sobre el teléfono y toca 7 veces 'Versión de MIUI / HyperOS'.",
                    "2. Entra a Ajustes adicionales → Opciones de desarrollador.",
                    "3. Activa 'Depuración USB' Y 'Depuración USB (Ajustes de seguridad)' (pide cuenta Mi y SIM/datos).",
                    "4. En Batería, pon Shizuku y DroidPulse en 'Sin restricciones'.",
                    "5. Activa 'Depuración inalámbrica' (con Wi-Fi), vincula en Shizuku con los 6 dígitos y pulsa 'Iniciar'.",
                    "6. Vuelve aquí y toca 'Permitir'.",
                ),
                "Sin el interruptor 'Ajustes de seguridad', Xiaomi bloquea Modo Juego y Red."
            )
        }
    }

    private fun buildBrandSelector(onPicked: (String) -> Unit): LinearLayout {
        val row1 = listOf("xiaomi" to "Xiaomi", "transsion" to "Tecno / Infinix", "samsung" to "Samsung")
        val row2 = listOf("motorola" to "Moto", "coloros" to "Realme / Oppo", "vivo" to "Vivo", "generic" to "Otro")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(8))
            listOf(row1, row2).forEachIndexed { rowIdx, brands ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (rowIdx > 0) topMargin = dp(6) }
                }
                brands.forEachIndexed { idx, (id, label) ->
                    val active = selectedBrandGuide == id
                    val tv = TextView(this@MainActivity).apply {
                        text = label
                        gravity = Gravity.CENTER
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (active) Color.WHITE else cMuted)
                        background = roundedBg(if (active) cObsidian else cSoft, if (active) cObsidian else cBorder, 18)
                        setPadding(dp(4), dp(8), dp(4), dp(8))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < brands.lastIndex) rightMargin = dp(6)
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
            ok -> cGood
            active -> cWine
            else -> cSubtle
        }
        val rowFill = when {
            ok -> cGoodSoft
            active -> cWineSoft
            else -> cSoft
        }
        val badgeText = when {
            ok -> "Listo"
            active -> "Toca"
            else -> "Luego"
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(rowFill, rowFill, 16, 0)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }

            addView(TextView(this@MainActivity).apply {
                text = if (ok) "✓" else stepNum
                gravity = Gravity.CENTER
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = circleBg(badgeColor)
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(10) }
            })
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(cText)
                textSize = 12.5f
                typeface = if (active || ok) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = badgeText
                setTextColor(badgeColor)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
            })
        }
    }

    private fun requireShizukuCard(): View {
        val st = shell.status()
        val installed = shell.isShizukuInstalled()
        val running = st == ShizukuStatus.PERMISSION_REQUIRED || st == ShizukuStatus.READY
        val permitted = st == ShizukuStatus.READY
        val (brandTitle, steps, tip) = brandGuideSteps(selectedBrandGuide)

        val ctaText = when (st) {
            ShizukuStatus.NOT_INSTALLED -> "Instalar Shizuku"
            ShizukuStatus.NOT_RUNNING -> "Abrir Shizuku"
            else -> "Permitir"
        }

        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Wine gradient hero banner matching reference design
        wrapper.addView(
            makeHeroCard(
                title = when (st) {
                    ShizukuStatus.NOT_INSTALLED -> "Empecemos en 3 pasos"
                    ShizukuStatus.NOT_RUNNING -> "Solo falta encenderlo"
                    else -> "¡Ya casi terminamos!"
                },
                subtitle = when (st) {
                    ShizukuStatus.NOT_INSTALLED -> "Para cuidar tu celular sin Root, usamos la app gratuita Shizuku."
                    ShizukuStatus.NOT_RUNNING -> "Abre Shizuku y actívalo con Depuración inalámbrica."
                    else -> "Toca 'Permitir' para ver tu memoria, apps y juegos."
                },
                ctaLabel = ctaText,
                onCta = {
                    when (st) {
                        ShizukuStatus.NOT_INSTALLED -> safeStartActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")),
                            "Busca 'Shizuku' en Google Play Store."
                        )
                        ShizukuStatus.NOT_RUNNING -> {
                            val launch = try {
                                packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            } catch (_: Throwable) { null }
                            if (launch != null) safeStartActivity(launch)
                            else toast("Abre Shizuku desde tu pantalla de inicio.")
                        }
                        else -> {
                            val err = shell.requestPermission(REQ_SHIZUKU)
                            if (err != null) showErrorOrPopup(err)
                            else if (shell.status() == ShizukuStatus.READY) refreshAll()
                        }
                    }
                }
            )
        )

        wrapper.addView(makeCard().apply {
            addView(sectionTitle("Tus 3 pasos", cText))
            addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8))
            })
            addView(checklistRow("1", "Instalar Shizuku (gratis, ~2 MB)", installed, !installed))
            addView(checklistRow("2", "Encender Shizuku por Wi-Fi", running, installed && !running))
            addView(checklistRow("3", "Dar permiso a DroidPulse", permitted, running && !permitted))

            if (st != ShizukuStatus.PERMISSION_REQUIRED) {
                addView(TextView(this@MainActivity).apply {
                    text = "Instrucciones para tu marca"
                    setTextColor(cText)
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(10), 0, dp(2))
                })
                addView(buildBrandSelector { render() })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(cSoft, cBorder, 16)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    addView(TextView(this@MainActivity).apply {
                        text = brandTitle
                        setTextColor(cWine)
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, 0, 0, dp(4))
                    })
                    steps.forEach { step ->
                        addView(TextView(this@MainActivity).apply {
                            text = step
                            setTextColor(cText)
                            textSize = 12f
                            setLineSpacing(dp(2).toFloat(), 1f)
                            setPadding(0, dp(3), 0, dp(3))
                        })
                    }
                    addView(TextView(this@MainActivity).apply {
                        text = "Tip: $tip"
                        setTextColor(cAmber)
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, dp(8), 0, 0)
                    })
                })
            }

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, 0)
            }
            row.addView(makePillButton("Ajustes dev", cSoft, cText) { openDevSettings() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            })
            row.addView(makePillButton("Pedir ayuda", cWineSoft, cWine) {
                sendCurrentDiagnosticReport("Ayuda en configuración inicial")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        })
        return wrapper
    }

    private fun openDevSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Throwable) {
            safeStartActivity(Intent(Settings.ACTION_SETTINGS), "Abre Ajustes → Opciones de desarrollador.")
        }
    }

    private fun makeUpdateBanner(manifest: UpdateManifest): LinearLayout {
        val accent = if (manifest.criticalUpdate) cDanger else cWine
        val soft = if (manifest.criticalUpdate) cDangerSoft else cWineSoft
        return makeCard().apply {
            addView(sectionTitle(
                if (manifest.criticalUpdate) "Actualización importante v${manifest.latestVersion}"
                else "¡Hay una nueva versión! (v${manifest.latestVersion})",
                accent
            ))
            val notes = if (manifest.changelog.isNotEmpty()) {
                manifest.changelog.take(3).joinToString("\n") { "• $it" }
            } else {
                "Trae mejoras para que tu celular vaya más fluido y estable."
            }
            addView(bodyText(notes))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makePillButton("Descargar v${manifest.latestVersion}", accent, Color.WHITE) {
                safeStartActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(manifest.apkUrl)),
                    "Abre el enlace de descarga en tu navegador."
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            })
            if (!manifest.criticalUpdate) {
                row.addView(makePillButton("Luego", soft, accent) {
                    dismissUpdateBanner = true
                    render()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42))
                    setPadding(dp(18), 0, dp(18), 0)
                })
            }
            addView(row)
        }
    }

    private fun makeBatteryBanner(): LinearLayout {
        val oem = engine.oemFamily()
        val tip = if (oem == OemFamily.TRANSSION) {
            "Tu celular ${oem.displayName} puede cerrar la app por el ahorro de batería. Déjala 'Sin restricciones' para evitar cortes."
        } else {
            "El ahorro de batería está activo sobre DroidPulse. Déjala 'Sin restricciones' para que no se corte."
        }
        return makeCard().apply {
            addView(sectionTitle("Para evitar cortes en tu celular", cAmber))
            addView(bodyText(tip))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makePillButton("Ajustar batería", cAmber, Color.WHITE) { openBatterySettings() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            })
            row.addView(makePillButton("Ocultar", cAmberSoft, cAmber) {
                dismissBatteryBanner = true
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42))
                setPadding(dp(18), 0, dp(18), 0)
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
                container.addView(makeCard().apply {
                    addView(sectionTitle("Abriste en modo tranquilo", cWine))
                    addView(bodyText("Pausamos la conexión automática para evitar cierres. Puedes enviarnos el error o volver a intentar."))
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(10), 0, 0)
                    }
                    row.addView(makePillButton("Conectar", cWine, Color.WHITE) {
                        safeMode = false
                        refreshAll()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
                    })
                    row.addView(makePillButton("Enviar error", cWineSoft, cWine) {
                        sendCurrentDiagnosticReport("Abierto en modo tranquilo")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    })
                    addView(row)
                })
            }

            pendingUpdate?.takeIf { !dismissUpdateBanner }?.let { container.addView(makeUpdateBanner(it)) }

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
                container.addView(makeMetricsOverview(Build.BRAND ?: "Android", Build.MODEL ?: "Tu celular", Build.VERSION.RELEASE ?: "?", m))
                return
            }

            if (xiaomiSecMissing) {
                container.addView(makeCard().apply {
                    addView(sectionTitle("Un paso extra en Xiaomi", cAmber))
                    addView(bodyText("Activa 'Depuración USB (Ajustes de seguridad)' en Opciones de desarrollador para usar Juegos y Red."))
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(10), 0, 0)
                    }
                    row.addView(makePillButton("Abrir ajustes", cAmber, Color.WHITE) { openDevSettings() }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) }
                    })
                    row.addView(makePillButton("Revisar", cAmberSoft, cAmber) { refreshAll() }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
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
                try { mainScroll?.scrollTo(0, prevScrollY) } catch (_: Throwable) {}
            }
        } catch (t: Throwable) {
            DiagnosticsLog.recordError("render", "${t.javaClass.simpleName}: ${t.message}")
            container.addView(makeCard().apply {
                addView(sectionTitle("Hubo un problema al mostrar esta pantalla", cDanger))
                addView(bodyText("${t.javaClass.simpleName}: ${t.message}"))
                addView(makePillButton("Enviar detalle", cDanger, Color.WHITE) {
                    sendCurrentDiagnosticReport("Error render tab=$activeTab: ${t.message}")
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(10)
                    }
                })
            })
        }
    }

    /** Signature 10-block segmented progress bar inspired by the reference image */
    private fun makeSegmentedBar(percent: Int, fillColor: Int): LinearLayout {
        val totalBlocks = 10
        val filled = ((percent.coerceIn(0, 100) / 100f) * totalBlocks).roundToInt().coerceIn(0, totalBlocks)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(26)
            ).apply { topMargin = dp(8) }
            for (i in 0 until totalBlocks) {
                val active = i < filled
                val block = View(this@MainActivity).apply {
                    background = roundedBg(if (active) fillColor else cSoft, if (active) fillColor else cSoft, 6, 0)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (i < totalBlocks - 1) rightMargin = dp(5)
                    }
                }
                addView(block)
            }
        }
    }

    private fun makeHeroCard(
        title: String,
        subtitle: String,
        ctaLabel: String? = null,
        barHint: String = "Toca para continuar",
        onCta: (() -> Unit)? = null,
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = wineGradientBg(22)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }

            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 19f
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                setTextColor(Color.parseColor("#F5DCE3"))
                textSize = 12.5f
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(4), 0, 0)
            })

            if (ctaLabel != null && onCta != null) {
                val bar = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(cObsidian, cObsidian, 16, 0)
                    setPadding(dp(14), dp(9), dp(9), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(14) }

                    addView(TextView(this@MainActivity).apply {
                        text = barHint
                        setTextColor(Color.WHITE)
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(makePillButton(ctaLabel, Color.WHITE, cWine) { onCta() }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
                        setPadding(dp(16), 0, dp(16), 0)
                    })
                }
                addView(bar)
            }
        }
    }

    private fun makeMetricsOverview(brand: String, model: String, ver: String, m: LiveMetrics): LinearLayout {
        val ramPct = if (m.ramTotalMb > 0) (((m.ramTotalMb - m.ramAvailableMb) / m.ramTotalMb) * 100).roundToInt() else 0
        val stoPct = if (m.storageTotalGb > 0) (((m.storageTotalGb - m.storageFreeGb) / m.storageTotalGb) * 100).roundToInt() else 0
        val freeRamGb = String.format(Locale.US, "%.1f", m.ramAvailableMb / 1024.0)
        val totalRamGb = String.format(Locale.US, "%.1f", m.ramTotalMb / 1024.0)

        val ramColor = when {
            ramPct >= 82 -> cDanger
            ramPct >= 68 -> cAmber
            else -> cWineLight
        }
        val tempColor = when {
            m.temperatureC >= 41.0 -> cDanger
            m.temperatureC >= 38.0 -> cAmber
            else -> cGood
        }
        val tempStatus = when {
            m.temperatureC >= 41.0 -> "Caliente"
            m.temperatureC >= 38.0 -> "Tibio"
            else -> "Normal"
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            // Main Memory Card with iconic segmented bar
            addView(makeCard().apply {
                val top = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val left = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(this@MainActivity).apply {
                            text = "$brand $model • Android $ver"
                            setTextColor(cMuted)
                            textSize = 11.5f
                        })
                        addView(TextView(this@MainActivity).apply {
                            text = "Memoria en uso"
                            setTextColor(cText)
                            textSize = 16f
                            typeface = Typeface.DEFAULT_BOLD
                            setPadding(0, dp(2), 0, 0)
                        })
                    }
                    addView(left)
                    val right = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.END
                        addView(TextView(this@MainActivity).apply {
                            text = "$ramPct%"
                            setTextColor(ramColor)
                            textSize = 22f
                            typeface = Typeface.DEFAULT_BOLD
                        })
                        addView(TextView(this@MainActivity).apply {
                            text = "$freeRamGb GB libres"
                            setTextColor(cMuted)
                            textSize = 11f
                        })
                    }
                    addView(right)
                }
                addView(top)
                addView(makeSegmentedBar(ramPct, ramColor))
                addView(TextView(this@MainActivity).apply {
                    text = "Tienes $freeRamGb GB libres de $totalRamGb GB totales."
                    setTextColor(cSubtle)
                    textSize = 11f
                    setPadding(0, dp(6), 0, 0)
                })
            })

            // 2-Column mini metric tiles matching reference bottom-left screen
            val pair = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            pair.addView(makeMiniMetricTile(
                icon = "💾",
                iconBg = cWineSoft,
                value = "${m.storageFreeGb} GB",
                title = "Espacio libre",
                subtitle = "$stoPct% ocupado",
                accent = if (stoPct >= 86) cDanger else cWine
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(6)
                }
            })
            pair.addView(makeMiniMetricTile(
                icon = "🌡",
                iconBg = if (m.temperatureC >= 41.0) cDangerSoft else cGoodSoft,
                value = "${m.temperatureC} °C",
                title = tempStatus,
                subtitle = "Batería ${m.batteryLevel}%",
                accent = tempColor
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(6)
                }
            })
            addView(pair)
        }
    }

    private fun makeMiniMetricTile(
        icon: String,
        iconBg: Int,
        value: String,
        title: String,
        subtitle: String,
        accent: Int,
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cSurface, cBorder, 20)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            elevation = dp(2).toFloat()

            addView(TextView(this@MainActivity).apply {
                text = icon
                gravity = Gravity.CENTER
                textSize = 15f
                background = circleBg(iconBg)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                setTextColor(accent)
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(1))
            })
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(cText)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                setTextColor(cMuted)
                textSize = 11f
            })
        }
    }

    private fun makeListItemCard(
        badgeText: String,
        badgeBg: Int,
        badgeColor: Int,
        title: String,
        subtitle: String,
        rightTop: String,
        rightBottom: String = "",
        rightColor: Int = cWine,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cSurface, cBorder, 18)
            setPadding(dp(13), dp(12), dp(14), dp(12))
            elevation = dp(1).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            if (onClick != null) setOnClickListener { onClick() }

            addView(TextView(this@MainActivity).apply {
                text = badgeText
                gravity = Gravity.CENTER
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(badgeColor)
                background = circleBg(badgeBg)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(12) }
            })
            val center = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@MainActivity).apply {
                    text = title
                    setTextColor(cText)
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                })
                if (subtitle.isNotBlank()) {
                    addView(TextView(this@MainActivity).apply {
                        text = subtitle
                        setTextColor(cMuted)
                        textSize = 11.5f
                    })
                }
            }
            addView(center)
            val right = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                addView(TextView(this@MainActivity).apply {
                    text = rightTop
                    setTextColor(rightColor)
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                })
                if (rightBottom.isNotBlank()) {
                    addView(TextView(this@MainActivity).apply {
                        text = rightBottom
                        setTextColor(cSubtle)
                        textSize = 10.5f
                    })
                }
            }
            addView(right)
        }
    }

    private fun renderRadiography(container: LinearLayout) {
        val rep = lastReport
        if (rep == null) {
            container.addView(makeHeroCard("¡Hola!", "Toca el botón para revisar tu celular ahora.", "Revisar", "Diagnóstico rápido") {
                refreshAll()
            })
            return
        }

        // Dynamic Hero Recommendation Card
        val heroData = when {
            rep.greenCount > 0 -> arrayOf("¡Hora de limpiar!", "Encontramos ${rep.greenCount} apps innecesarias que puedes quitar con seguridad.", "Limpiar", "Lista segura lista")
            rep.metrics.storageTotalGb > 0 && (rep.metrics.storageFreeGb / rep.metrics.storageTotalGb) < 0.15 ->
                arrayOf("Poco espacio libre", "Con poco espacio el celular se pone lento. Limpia archivos temporales.", "Liberar", "Queda ${rep.metrics.storageFreeGb} GB")
            rep.metrics.ramAvailableMb < 1100.0 ->
                arrayOf("Dale un respiro", "Tu memoria libre está baja. Cierra apps que no estás usando ahora.", "Liberar", "Solo ${rep.metrics.ramAvailableMb.roundToInt()} MB libres")
            else ->
                arrayOf("¡Tu celular va bien!", "Todo está en orden. Puedes activar el Modo Juego cuando quieras.", "Jugar", "Listo para partidas")
        }
        container.addView(makeHeroCard(heroData[0], heroData[1], heroData[2], heroData[3]) {
            when {
                rep.greenCount > 0 -> {
                    activeTab = "cleaner"
                    updateTabStyles()
                    render()
                }
                rep.metrics.storageTotalGb > 0 && (rep.metrics.storageFreeGb / rep.metrics.storageTotalGb) < 0.15 ->
                    runTask("Limpiando archivos temporales...") {
                        val msg = engine.trimCaches()
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi { toast(msg) }
                    }
                rep.metrics.ramAvailableMb < 1100.0 -> {
                    val targets = rep.apps.filter { !it.isSystem && it.level != "red" }.map { it.pkg }
                    runTask("Liberando memoria...") {
                        val msg = engine.boostRam(targets)
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi { toast(msg) }
                    }
                }
                else -> {
                    activeTab = "turbo"
                    updateTabStyles()
                    render()
                }
            }
        })

        container.addView(makeMetricsOverview(rep.brand, rep.model, rep.androidVersion, rep.metrics))

        // Quick rounded action row
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        actions.addView(makePillButton("Liberar memoria", cWine, Color.WHITE) {
            val targets = rep.apps.filter { !it.isSystem && it.level != "red" }.map { it.pkg }
            runTask("Liberando memoria...") {
                val msg = engine.boostRam(targets)
                lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                safeUi { toast(msg) }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) } })

        actions.addView(makePillButton("Limpiar caché", cWineSoft, cWine) {
            runTask("Limpiando archivos temporales...") {
                val msg = engine.trimCaches()
                lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                safeUi { toast(msg) }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) } })

        actions.addView(makePillButton("Actualizar", cSurface, cText, cBorder) { refreshAll() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44))
            setPadding(dp(14), 0, dp(14), 0)
        })
        container.addView(actions)

        if (rep.games.isNotEmpty()) {
            container.addView(makeListSectionHeader("Tus juegos", "${rep.games.size} encontrados"))
            rep.games.forEach { g ->
                container.addView(makeListItemCard(
                    badgeText = g.icon,
                    badgeBg = cWineSoft,
                    badgeColor = cWine,
                    title = g.name,
                    subtitle = "Toca para optimizar este juego",
                    rightTop = "Jugar →",
                    rightColor = cWine,
                    onClick = {
                        selectedGamePkg = g.pkg
                        activeTab = "turbo"
                        updateTabStyles()
                        render()
                    }
                ))
            }
        }

        container.addView(makeListSectionHeader("Apps usando memoria ahora", "En vivo"))
        if (rep.metrics.topProcesses.isEmpty()) {
            container.addView(makeCard().apply {
                addView(bodyText("No pudimos ver las apps activas en este momento."))
            })
        } else {
            rep.metrics.topProcesses.take(10).forEach { p ->
                val pretty = p.pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                container.addView(makeListItemCard(
                    badgeText = pretty.take(1),
                    badgeBg = if (p.isProtected) cDangerSoft else cSoft,
                    badgeColor = if (p.isProtected) cDanger else cWine,
                    title = pretty,
                    subtitle = if (p.isProtected) "Protegida por el sistema" else "En segundo plano",
                    rightTop = "${p.ramMb} MB",
                    rightColor = if (p.isProtected) cMuted else cWine,
                ))
            }
        }
    }

    private fun renderCleaner(container: LinearLayout) {
        val rep = lastReport ?: return renderRadiography(container)
        val greens = rep.apps.filter { it.level == "green" }
        val yellows = rep.apps.filter { it.level == "yellow" || it.level == "orange" }
        val reds = rep.apps.filter { it.level == "red" }
        val totalSelected = (greens.map { it.pkg } + selectedYellow).distinct()

        container.addView(makeHeroCard(
            title = if (greens.isEmpty()) "Todo limpio por aquí" else "${greens.size} apps innecesarias",
            subtitle = "Guardamos una copia antes de limpiar. Si te arrepientes, pulsa 'Deshacer' arriba.",
            ctaLabel = if (totalSelected.isNotEmpty()) "Limpiar (${totalSelected.size})" else null,
            barHint = "Limpieza segura y reversible",
            onCta = if (totalSelected.isNotEmpty()) {
                {
                    runTask("Limpiando apps seleccionadas...") {
                        val msg = engine.applyCleanup(totalSelected)
                        selectedYellow.clear()
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi {
                            if (msg.contains("Fallaron") || msg.contains("BLOQUEADO") || msg.contains("No hay apps")) {
                                val issue = Diagnostics.classifyShellError(msg, engine.isXiaomiDevice())
                                if (issue != null) showIssuePopup(issue) else showInfo("Resultado", msg)
                            } else {
                                showInfo("¡Limpieza lista!", msg)
                            }
                        }
                    }
                }
            } else null
        ))

        if (greens.isNotEmpty()) {
            container.addView(makeListSectionHeader("Basura segura", "${greens.size} apps"))
            greens.forEach { app ->
                val ramInfo = if (app.liveRamMb > 0) "${app.liveRamMb} MB" else "Sin uso"
                container.addView(makeListItemCard(
                    badgeText = "✓",
                    badgeBg = cGoodSoft,
                    badgeColor = cGood,
                    title = app.label,
                    subtitle = app.description.ifBlank { "Anuncios o app innecesaria de fábrica" },
                    rightTop = ramInfo,
                    rightBottom = "Segura",
                    rightColor = cGood,
                ))
            }
        }

        // Optional apps with soft rounded search bar
        container.addView(makeListSectionHeader("Tú decides", "${yellows.size} opcionales"))
        container.addView(makeCard().apply {
            val listHolder = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            val limit = 40
            fun populateYellows(query: String) {
                listHolder.removeAllViews()
                val q = query.trim().lowercase()
                val matches = if (q.isBlank()) yellows else yellows.filter {
                    it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q)
                }
                if (matches.isEmpty()) {
                    listHolder.addView(bodyText("No encontramos ninguna app con \"$query\"."))
                    return
                }
                matches.take(limit).forEach { app ->
                    val cb = CheckBox(this@MainActivity).apply {
                        text = if (app.liveRamMb > 0) "${app.label}  (${app.liveRamMb} MB)" else app.label
                        setTextColor(cText)
                        textSize = 13f
                        buttonTintList = ColorStateList.valueOf(cWine)
                        isChecked = app.pkg in selectedYellow
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) selectedYellow.add(app.pkg) else selectedYellow.remove(app.pkg)
                        }
                    }
                    listHolder.addView(cb)
                }
            }

            val searchInput = EditText(this@MainActivity).apply {
                hint = "Buscar app (ej. TikTok, Facebook...)"
                setHintTextColor(cSubtle)
                setTextColor(cText)
                textSize = 13f
                isSingleLine = true
                background = roundedBg(cSoft, cBorder, 18)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                setText(cleanerQuery)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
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
            container.addView(makeListSectionHeader("Apps pausadas", "${rep.disabledPackages.size}"))
            rep.disabledPackages.forEach { pkg ->
                val pretty = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                container.addView(makeListItemCard(
                    badgeText = "↺",
                    badgeBg = cGoodSoft,
                    badgeColor = cGood,
                    title = pretty,
                    subtitle = "Toca para volver a activarla",
                    rightTop = "Activar",
                    rightColor = cGood,
                    onClick = {
                        runTask("Reactivando $pretty...") {
                            val msg = engine.enableApp(pkg)
                            lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                            safeUi { if (msg.startsWith("No se pudo")) showErrorOrPopup(msg) else toast(msg) }
                        }
                    }
                ))
            }
        }

        // Old / unused apps
        container.addView(makeListSectionHeader("Apps que casi no usas", "Opcional"))
        container.addView(makeCard().apply {
            addView(bodyText("Revisamos hace cuánto tiempo no abres tus apps para ayudarte a liberar espacio."))
            addView(makePillButton("Buscar apps sin uso", cWineSoft, cWine) {
                runTask("Revisando cuándo usaste tus apps...") {
                    lastUnused = engine.listUnusedApps(rep.userPackages)
                    safeUi {
                        val hasHistory = lastUnused.any { it.second != "Sin uso registrado" }
                        if (lastUnused.isEmpty()) {
                            showInfo("Sin apps para revisar", "No encontramos apps extras instaladas por ahora.")
                        } else if (!hasHistory) {
                            showInfo("Sin historial aún", "Tu celular todavía no guardó fechas recientes de uso, pero igual te mostramos tus apps.")
                        } else {
                            toast("Listo: ${lastUnused.size} apps revisadas.")
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(10)
                }
            })
        })

        lastUnused.take(15).forEach { (pkg, age) ->
            val pretty = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            container.addView(makeListItemCard(
                badgeText = "⏱",
                badgeBg = cAmberSoft,
                badgeColor = cAmber,
                title = pretty,
                subtitle = age,
                rightTop = "Quitar",
                rightColor = cDanger,
                onClick = {
                    runTask("Quitando $pretty...") {
                        val msg = engine.uninstallRiskyApp(pkg)
                        lastUnused = lastUnused.filter { it.first != pkg }
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi { if (msg.startsWith("No se pudo") || msg.startsWith("BLOQUEADO")) showErrorOrPopup(msg) else toast(msg) }
                    }
                }
            ))
        }

        container.addView(makeListItemCard(
            badgeText = "🔒",
            badgeBg = cDangerSoft,
            badgeColor = cDanger,
            title = "Apps importantes protegidas",
            subtitle = "No las tocamos para que tu celular siempre funcione bien.",
            rightTop = "${reds.size}",
            rightColor = cMuted,
        ))
    }

    private fun renderTurbo(container: LinearLayout) {
        val rep = lastReport ?: return renderRadiography(container)

        val activeBkp = activeTurboBackup
        if (activeBkp != null) {
            container.addView(makeHeroCard(
                title = "Modo Juego encendido",
                subtitle = "Las apps pesadas están pausadas para que tu juego vaya más fluido.",
                ctaLabel = "Terminar",
                barHint = "Volver a la normalidad",
                onCta = {
                    runTask("Restaurando todo a la normalidad...") {
                        val msg = engine.deactivateGameTurbo(activeBkp)
                        activeTurboBackup = null
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi { toast(msg) }
                    }
                }
            ))
        } else {
            container.addView(makeHeroCard(
                title = "Modo Juego",
                subtitle = "Elige tu juego y pausa las apps pesadas mientras juegas. Después vuelve todo a la normalidad."
            ))
        }

        if (displayOverrideActive && activeBkp == null) {
            container.addView(makeCard().apply {
                addView(sectionTitle("Tu pantalla quedó ajustada", cAmber))
                addView(bodyText("Toca aquí si quieres devolverla a su tamaño original al instante."))
                addView(makePillButton("Volver al tamaño normal", cAmber, Color.WHITE) {
                    runTask("Restaurando pantalla...") {
                        val msg = engine.emergencyResetDisplayAndAnimations(rep.games.map { it.pkg })
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        safeUi { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(10)
                    }
                })
            })
        }

        val gameOptions = mutableListOf<Pair<String, String>>()
        rep.games.forEach { gameOptions.add("${it.icon}  ${it.name}" to it.pkg) }
        rep.userPackages.filter { pkg -> rep.games.none { it.pkg == pkg } }.forEach { pkg ->
            gameOptions.add(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } to pkg)
        }
        gameOptions.add("Solo pausar apps en segundo plano" to "")

        container.addView(makeCard().apply {
            addView(sectionTitle("1. ¿Qué vas a jugar?", cText))
            val spinner = makeLightSpinner(gameOptions.map { it.first }).apply {
                setSelection(gameOptions.indexOfFirst { it.second == selectedGamePkg }.coerceAtLeast(0))
            }
            addView(spinner)

            addView(sectionTitle("2. Fluidez del juego", cText).apply {
                setPadding(0, dp(14), 0, dp(2))
            })
            addView(bodyText("En Android 12 o nuevo, bajamos la carga solo dentro del juego (tu pantalla y teclado quedan intactos)."))
            val scales = listOf(100 to "Normal (100%)", 85 to "Equilibrado (85%)", 75 to "Recomendado (75%)", 65 to "Más fluidez (65%)")
            val scaleSpinner = makeLightSpinner(scales.map { it.second }).apply {
                val sIdx = scales.indexOfFirst { it.first == selectedScalePct }
                setSelection(if (sIdx >= 0) sIdx else 2)
            }
            addView(scaleSpinner)

            addView(makePillButton("Encender Modo Juego", cWine, Color.WHITE) {
                val chosenGame = gameOptions.getOrNull(spinner.selectedItemPosition)?.second ?: ""
                val chosenScale = scales.getOrNull(scaleSpinner.selectedItemPosition)?.first ?: 75
                if (chosenGame.isBlank() && chosenScale < 100) {
                    showInfo("Elige un juego primero", "Selecciona tu juego arriba para mejorar solo sus gráficos sin tocar tu pantalla.")
                    return@makePillButton
                }
                selectedGamePkg = chosenGame
                selectedScalePct = chosenScale
                val pauseApps = rep.apps.filter { !it.isSystem && it.level != "red" && it.pkg != chosenGame }.map { it.pkg }
                runTask("Preparando tu celular para jugar...") {
                    val (bkp, msg) = engine.activateGameTurbo(chosenGame, chosenScale, pauseApps, false)
                    activeTurboBackup = bkp
                    displayOverrideActive = engine.hasDisplayOverrideActive()
                    safeUi { showInfo("¡Listo para jugar!", msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
                    topMargin = dp(14)
                }
            })

            addView(makePillButton("Volver todo a la normalidad", cSoft, cMuted) {
                runTask("Restaurando pantalla y apps...") {
                    val bkp = activeTurboBackup
                    val msg = if (bkp != null) engine.deactivateGameTurbo(bkp)
                    else engine.emergencyResetDisplayAndAnimations(rep.games.map { it.pkg })
                    activeTurboBackup = null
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

    private fun renderNetwork(container: LinearLayout) {
        val net = lastNet
        val activeBoost = net != null && (net.privateDnsMode == "hostname" || net.restrictBackground)
        container.addView(makeHeroCard(
            title = if (activeBoost) "Internet optimizado" else "Internet y Ping",
            subtitle = if (activeBoost) "Prioridad activa para evitar subidas bruscas de ping mientras juegas."
            else "Evita que otras apps usen tu internet de fondo y mide qué tan estable está tu conexión."
        ))

        container.addView(makeCard().apply {
            addView(sectionTitle("Servidor rápido de internet", cText))
            if (net != null) {
                addView(bodyText("Ahora: ${if (net.privateDnsMode == "hostname") net.privateDnsHost else "Automático de tu operador"}"))
            }
            val dnsList = listOf("cloudflare" to "Rápido para juegos (Cloudflare)", "adguard" to "Sin anuncios molestos (AdGuard)", "google" to "Estable (Google)", "auto" to "Normal de tu operador")
            val dnsSpinner = makeLightSpinner(dnsList.map { it.second }).apply {
                setSelection(dnsList.indexOfFirst { it.first == selectedDns }.coerceAtLeast(0))
            }
            addView(dnsSpinner)

            val cbRestrict = CheckBox(this@MainActivity).apply {
                text = "Pausar datos de otras apps en el fondo"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = true
            }
            val cbWifi = CheckBox(this@MainActivity).apply {
                text = "Mantener el Wi-Fi despierto al jugar"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = true
            }
            addView(cbRestrict)
            addView(cbWifi)

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makePillButton("Aplicar", cWine, Color.WHITE) {
                selectedDns = dnsList.getOrNull(dnsSpinner.selectedItemPosition)?.first ?: "cloudflare"
                runTask("Aplicando mejora de internet...") {
                    val msg = engine.applyNetworkBoost(selectedDns, selectedGamePkg.ifBlank { null }, cbRestrict.isChecked, cbWifi.isChecked)
                    lastNet = engine.getNetworkStatus()
                    safeUi { if (msg.contains("No se pudo") || msg.contains("avisos")) showErrorOrPopup(msg) else toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) } })

            row.addView(makePillButton("Normal", cSoft, cText) {
                runTask("Volviendo a tu red normal...") {
                    val msg = engine.resetNetwork()
                    lastNet = engine.getNetworkStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f) })
            addView(row)
        })

        container.addView(makeCard().apply {
            addView(sectionTitle("Probar velocidad de respuesta (Ping)", cText))
            val hosts = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")
            val hostSpinner = makeLightSpinner(hosts)
            addView(hostSpinner)
            addView(makePillButton("Probar ahora", cWineSoft, cWine) {
                val h = hosts.getOrNull(hostSpinner.selectedItemPosition) ?: "1.1.1.1"
                runTask("Midiendo tu ping real...") {
                    val res = engine.measurePing(h)
                    res.onSuccess { lastPing = it }
                    res.onFailure { err -> safeUi { showErrorOrPopup(err.message ?: "No hubo respuesta") } }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                    topMargin = dp(10)
                }
            })

            lastPing?.let { p ->
                val stabilityColor = when {
                    p.jitterMs > 18 -> cDanger
                    p.jitterMs > 8 -> cAmber
                    else -> cGood
                }
                addView(View(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10))
                })
                addView(makeSegmentedBar(100 - (p.jitterMs * 3).roundToInt().coerceIn(0, 100), stabilityColor))
                addView(metricRow("Promedio", "${p.avgMs} ms", cText))
                addView(metricRow("Mínimo / Máximo", "${p.minMs} / ${p.maxMs} ms", cMuted))
                addView(metricRow("Estabilidad (saltos)", "${p.jitterMs} ms • ${p.packetLossPct}% pérdida", stabilityColor))
            }
        })
    }

    private fun renderSecurity(container: LinearLayout) {
        container.addView(makeHeroCard(
            title = if (lastFindings.isEmpty()) "Cuida tu celular" else "${lastFindings.size} apps para revisar",
            subtitle = "Buscamos apps instaladas fuera de Play Store que pidan permisos peligrosos.",
            ctaLabel = "Revisar",
            barHint = "Análisis rápido de seguridad",
            onCta = {
                runTask("Revisando permisos de tus apps...") {
                    lastFindings = engine.scanSecurity()
                    safeUi {
                        toast(
                            if (lastFindings.isEmpty()) "¡Todo tranquilo! No vimos apps de riesgo."
                            else "Encontramos ${lastFindings.size} apps para revisar."
                        )
                    }
                }
            }
        ))

        if (lastFindings.isEmpty()) {
            container.addView(makeListItemCard(
                badgeText = "✓",
                badgeBg = cGoodSoft,
                badgeColor = cGood,
                title = "Todo tranquilo por ahora",
                subtitle = "Pulsa 'Revisar' cuando instales alguna app nueva.",
                rightTop = "Bien",
                rightColor = cGood,
            ))
        } else {
            lastFindings.forEach { f ->
                val isHigh = f.riskLevel == "high"
                val accent = if (isHigh) cDanger else cAmber
                val soft = if (isHigh) cDangerSoft else cAmberSoft
                val pretty = f.pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                container.addView(makeCard().apply {
                    addView(makeListItemCard(
                        badgeText = "!",
                        badgeBg = soft,
                        badgeColor = accent,
                        title = pretty,
                        subtitle = f.summary,
                        rightTop = if (isHigh) "Alto" else "Atención",
                        rightColor = accent,
                    ))
                    addView(bodyText("Permisos activos: ${f.permissions.joinToString(", ")}"))
                    addView(makePillButton("Desinstalar app", cDanger, Color.WHITE) {
                        runTask("Desinstalando $pretty...") {
                            val msg = engine.uninstallRiskyApp(f.pkg)
                            lastFindings = lastFindings.filter { it.pkg != f.pkg }
                            safeUi { if (msg.startsWith("No se pudo") || msg.startsWith("BLOQUEADO")) showErrorOrPopup(msg) else toast(msg) }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                            topMargin = dp(8)
                        }
                    })
                })
            }
        }
    }

    private fun newDialogBuilder(): AlertDialog.Builder {
        return try {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
        } catch (_: Throwable) {
            AlertDialog.Builder(this)
        }
    }

    private fun showRestoreDialog() {
        if (!isAlive()) return
        val backups = engine.listBackups()
        if (backups.isEmpty()) {
            toast("Todavía no hiciste ningún cambio para deshacer.")
            return
        }
        val labels = backups.map { "${it.label} (${it.modifiedPackages.size} apps)" }.toTypedArray()
        try {
            newDialogBuilder()
                .setTitle("¿Te arrepentiste? Elige qué recuperar")
                .setItems(labels) { _, which ->
                    val chosen = backups.getOrNull(which) ?: return@setItems
                    runTask("Recuperando tus apps y ajustes...") {
                        val msg = engine.restoreBackup(chosen.id)
                        if (chosen.id == activeTurboBackup?.id || chosen.restoreDisplay) {
                            activeTurboBackup = null
                            engine.saveActiveTurboId(null)
                        }
                        displayOverrideActive = engine.hasDisplayOverrideActive()
                        lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                        safeUi { showInfo("¡Recuperado!", msg) }
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        } catch (t: Throwable) {
            toast("No se pudo abrir la lista: ${t.message}")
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

                box.addView(sectionTitle("Cómo usar DroidPulse (fácil y sin Root)", cWine))
                box.addView(bodyText("Todo lo que hace la app se puede deshacer con un toque. Elige tu marca para ver los pasos:"))
                box.addView(buildBrandSelector { rebuildGuide() })

                box.addView(makeCard().apply {
                    addView(sectionTitle(brandTitle, cWine))
                    steps.forEach { s ->
                        addView(TextView(this@MainActivity).apply {
                            text = s
                            setTextColor(cText)
                            textSize = 12.5f
                            setLineSpacing(dp(2).toFloat(), 1f)
                            setPadding(0, dp(3), 0, dp(3))
                        })
                    }
                    addView(TextView(this@MainActivity).apply {
                        text = "Tip: $tip"
                        setTextColor(cAmber)
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(0, dp(8), 0, 0)
                    })
                })

                box.addView(makeCard().apply {
                    addView(sectionTitle("¿Qué hace cada sección?", cText))
                    val items = listOf(
                        "Inicio" to "Te muestra cómo está tu memoria, espacio y temperatura de un vistazo.",
                        "Limpiar" to "Quita apps con anuncios innecesarios y busca las que ya casi no abres.",
                        "Juegos" to "Pausa apps pesadas mientras juegas para ganar fluidez y luego vuelve todo normal.",
                        "Red" to "Ayuda a bajar los saltos de ping y probar tu internet real.",
                        "Cuidar" to "Revisa si hay apps raras con permisos peligrosos.",
                        "Deshacer" to "Botón de arriba para recuperar lo que hayas limpiado.",
                    )
                    items.forEach { (t, d) ->
                        addView(TextView(this@MainActivity).apply {
                            text = "• $t: $d"
                            setTextColor(cMuted)
                            textSize = 12f
                            setLineSpacing(dp(2).toFloat(), 1f)
                            setPadding(0, dp(3), 0, dp(3))
                        })
                    }
                })

                box.addView(makeCard().apply {
                    addView(sectionTitle("Actualizaciones y ayuda", cWine))
                    val rulesVer = lastReport?.dbVersion ?: engine.loadDatabase().version
                    addView(bodyText("Versión: v${BuildConfig.VERSION_NAME} • Lista de limpieza: v$rulesVer\nEquipo: ${Build.BRAND} ${Build.MODEL}"))
                    val toolRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(10), 0, 0)
                    }
                    toolRow.addView(makePillButton("Buscar novedades", cWineSoft, cWine) {
                        checkUpdatesAsync(force = true)
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) } })
                    toolRow.addView(makePillButton("Enviar problema", cSoft, cText) {
                        sendCurrentDiagnosticReport("Ayuda desde la Guía")
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) })
                    addView(toolRow)
                })

                box.addView(makePillButton("Entendido", cWine, Color.WHITE) { dialogRef?.dismiss() }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46))
                })
            }

            scroll.addView(box)
            val dlg = newDialogBuilder()
                .setTitle("Guía rápida")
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

    private fun makeLightSpinner(items: List<String>): Spinner {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (super.getView(position, convertView, parent) as? TextView) ?: TextView(this@MainActivity)
                tv.setTextColor(cText)
                tv.textSize = 13f
                tv.typeface = Typeface.DEFAULT_BOLD
                tv.setPadding(dp(14), dp(12), dp(14), dp(12))
                return tv
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (super.getDropDownView(position, convertView, parent) as? TextView) ?: TextView(this@MainActivity)
                tv.setTextColor(cText)
                tv.setBackgroundColor(cSurface)
                tv.textSize = 13f
                tv.setPadding(dp(16), dp(13), dp(16), dp(13))
                return tv
            }
        }
        return Spinner(this).apply {
            this.adapter = adapter
            background = roundedBg(cSoft, cBorder, 16)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cSurface, cBorder, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
    }

    private fun makeListSectionHeader(title: String, rightMeta: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(8))
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(cText)
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = rightMeta
                setTextColor(cMuted)
                textSize = 11.5f
            })
        }
    }

    private fun sectionTitle(text: String, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        }
    }

    private fun bodyText(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(cMuted)
            textSize = 12.5f
            setLineSpacing(dp(2).toFloat(), 1f)
        }
    }

    private fun metricRow(label: String, value: String, valueColor: Int = cWine): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(4))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(cMuted)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                setTextColor(valueColor)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            })
        }
    }

    private fun makeSmallChip(
        label: String,
        bgColor: Int,
        fgColor: Int,
        strokeColor: Int = bgColor,
        onClick: () -> Unit,
    ): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(fgColor)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgColor, strokeColor, 20)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener {
                try { onClick() } catch (t: Throwable) { toast("Aviso: ${t.message}") }
            }
        }
    }

    private fun makePillButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        strokeColor: Int = bgColor,
        onClick: () -> Unit,
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            gravity = Gravity.CENTER
            setTextColor(fgColor)
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            stateListAnimator = null
            background = roundedBg(bgColor, strokeColor, 24)
            setOnClickListener {
                try { onClick() } catch (t: Throwable) { toast("Aviso: ${t.message}") }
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
