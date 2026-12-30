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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.util.Collections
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
    private lateinit var profiles: ProfileManager

    private var mainScroll: ScrollView? = null
    private var contentContainer: LinearLayout? = null
    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var loadingBar: ProgressBar? = null
    private var loadingStatusText: TextView? = null
    private val tabButtons = mutableMapOf<String, LinearLayout>()
    private val tabLabels = mutableMapOf<String, TextView>()
    private val tabIcons = mutableMapOf<String, ImageView>()

    @Volatile private var uiReady = false
    private var listenersRegistered = false
    private var safeMode = false

    @Volatile private var activeTab = "radio"
    @Volatile private var busy = false
    @Volatile private var progressMessage: String = ""
    @Volatile private var lastReport: Radiography? = null
    @Volatile private var lastUnused: List<UnusedAppInfo> = emptyList()
    @Volatile private var unusedFilter: String = "all"
    private val selectedUnused: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    @Volatile private var lastWakeups: List<WakeupAppInfo> = emptyList()
    @Volatile private var lastLimits: ProcessLimitsStatus? = null
    @Volatile private var lastAudit: List<AuditIssue> = emptyList()
    @Volatile private var lastLowEnd: LowEndTweaksStatus? = null
    @Volatile private var lastLagCauses: List<LagCause> = emptyList()
    @Volatile private var lastComparisonText: String? = null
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
    private val selectedYellow: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    @Volatile private var selectedGamePkg: String = ""
    @Volatile private var selectedScalePct: Int = 75
    @Volatile private var manualScaleOverrideInSession = false
    @Volatile private var selectedDns = "cloudflare"
    @Volatile private var selectedPingHost = "1.1.1.1"
    @Volatile private var netRestrictBg = true
    @Volatile private var netKeepWifiAwake = true
    @Volatile private var selectedBrandGuide = "xiaomi"
    @Volatile private var lastKnownStatus: ShizukuStatus? = null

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
            val nowStatus = shell.status()
            val statusChanged = nowStatus != lastKnownStatus
            lastKnownStatus = nowStatus
            updateStatusBar()
            if (nowStatus == ShizukuStatus.READY && lastReport == null && !busy) {
                refreshAll()
            } else if (statusChanged && !busy) {
                render()
            }
        }
    }

    private val deadListener = Shizuku.OnBinderDeadListener {
        safeUi {
            lastKnownStatus = shell.status()
            updateStatusBar()
            if (!busy) render()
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
            profiles = ProfileManager(this)
            activeTurboBackup = engine.loadActiveTurboSnapshot()
            selectedBrandGuide = engine.oemFamily().guideId

            // Build all views BEFORE registering sticky Shizuku listeners
            buildRootUi()
            applyLightSystemBars()
            uiReady = true
            lastKnownStatus = shell.status()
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
            val nowStatus = shell.status()
            val statusChanged = nowStatus != lastKnownStatus
            lastKnownStatus = nowStatus
            updateStatusBar()
            if (nowStatus == ShizukuStatus.READY && lastReport == null && !busy) {
                refreshAll()
            } else if (statusChanged && !busy) {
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
                    v.setPadding(
                        insets.systemWindowInsetLeft + dp(18),
                        insets.systemWindowInsetTop + dp(18),
                        insets.systemWindowInsetRight + dp(18),
                        insets.systemWindowInsetBottom + dp(18),
                    )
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
            applyLightSystemBars()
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

    private fun openStorageSettings() {
        val opened = try {
            startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            true
        } catch (_: Throwable) {
            false
        }
        if (!opened) {
            safeStartActivity(Intent(Settings.ACTION_SETTINGS), "Abre Ajustes → Almacenamiento para liberar espacio extra.")
        }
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
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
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
            Triple("radio", "Inicio", R.drawable.ic_nav_home),
            Triple("cleaner", "Limpiar", R.drawable.ic_nav_clean),
            Triple("turbo", "Juegos", R.drawable.ic_nav_game),
            Triple("network", "Red", R.drawable.ic_nav_net),
            Triple("security", "Cuidar", R.drawable.ic_nav_shield),
        )
        tabs.forEach { (id, label, iconRes) ->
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
            val iconIv = ImageView(this).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(5) }
            }
            val labelTv = TextView(this).apply {
                text = label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
            }
            tabBox.addView(iconIv)
            tabBox.addView(labelTv)
            tabButtons[id] = tabBox
            tabIcons[id] = iconIv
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
                imageTintList = ColorStateList.valueOf(if (active) Color.WHITE else cMuted)
                val ilp = layoutParams as LinearLayout.LayoutParams
                ilp.rightMargin = if (active) dp(5) else 0
                layoutParams = ilp
            }
            tabLabels[id]?.apply {
                setTextColor(if (active) Color.WHITE else cMuted)
                textSize = if (active) 11.5f else 10.5f
                visibility = if (active) View.VISIBLE else View.GONE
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
                            if (shell.status() == ShizukuStatus.READY && lastReport == null && !busy) {
                                toast("Lista de limpieza al día (v${res.rulesUpdatedTo}).")
                                refreshAll()
                            } else {
                                toast("Lista de limpieza al día (v${res.rulesUpdatedTo}). Se aplicará al actualizar.")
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
            lastLimits = engine.readProcessLimitsStatus()
            lastLowEnd = engine.readLowEndTweaksStatus()
            if (activeTurboBackup == null) {
                activeTurboBackup = engine.loadActiveTurboSnapshot()
            }
            lastReport = rep
            lastNet = net
            if (selectedGamePkg.isBlank() && rep.games.isNotEmpty()) {
                syncPresetForGame(rep.games.first().pkg)
            }
        }
    }

    private fun syncPresetForGame(pkg: String) {
        selectedGamePkg = pkg
        if (pkg.isNotBlank()) {
            profiles.loadGamePreset(pkg)?.let { saved ->
                selectedScalePct = saved.scalePercent
                selectedDns = saved.dnsPreset
                manualScaleOverrideInSession = false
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

    private fun makeWelcomeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(makeHeroCard(
                title = "¡Bienvenido a DroidPulse!",
                subtitle = "Optimiza tu celular sin Root, sin promesas falsas y pudiendo deshacer cada cambio cuando quieras."
            ))
            addView(makeCard().apply {
                addView(sectionTitle("Todo en un solo lugar", cWine))
                listOf(
                    "Limpia apps innecesarias y recupera espacio real." to cGoodSoft,
                    "Impulsa tu juego en 1 toque y ábrelo al instante." to cWineSoft,
                    "Revisa ajustes que frenan tu celular y baja saltos de ping." to cAmberSoft,
                ).forEach { (text, tint) ->
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = roundedBg(tint, tint, 14, 0)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                        addView(TextView(this@MainActivity).apply {
                            this.text = "✓  $text"
                            setTextColor(cText)
                            textSize = 12.5f
                            typeface = Typeface.DEFAULT_BOLD
                        })
                    })
                }
                addView(makePillButton("Empezar ahora", cWine, Color.WHITE) {
                    profiles.setOnboardingDone(true)
                    if (shell.status() == ShizukuStatus.READY && lastReport == null && !busy) {
                        refreshAll()
                    } else {
                        render()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
                        topMargin = dp(6)
                    }
                })
            })
        }
    }

    private fun render() {
        val container = contentContainer ?: return
        val prevScrollY = mainScroll?.scrollY ?: 0
        try {
            container.removeAllViews()

            if (!safeMode && !profiles.isOnboardingDone()) {
                container.addView(makeWelcomeCard())
                return
            }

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
            rep.greenCount > 0 -> arrayOf("¡Hora de limpiar!", "Encontramos ${rep.greenCount} apps innecesarias que puedes quitar con seguridad.", "Limpiar", "Toca para ver qué limpiar")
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
                    val targets = rep.apps.filter {
                        !it.isSystem && it.level != "red" && rep.games.none { g -> g.pkg == it.pkg }
                    }.map { it.pkg }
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
            val targets = rep.apps.filter {
                !it.isSystem && it.level != "red" && rep.games.none { g -> g.pkg == it.pkg }
            }.map { it.pkg }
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

        // Bloque 4: 1-tap quick profiles (Diario / Gamer / Batería)
        val activeProf = profiles.activeProfileId()
        container.addView(makeListSectionHeader("Perfiles en 1 toque", if (activeProf == null) "Normal" else "Activo"))
        container.addView(makeCard().apply {
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            QuickProfile.entries.forEachIndexed { idx, prof ->
                val active = activeProf == prof.id
                row.addView(makePillButton(
                    prof.label,
                    if (active) cObsidian else cWineSoft,
                    if (active) Color.WHITE else cWine,
                ) {
                    if (updater.isFeatureDisabled("quick_profiles")) {
                        toast("Esta función está en mantenimiento temporal para tu modelo.")
                        return@makePillButton
                    }
                    if (active) {
                        runTask("Restaurando perfil normal...") {
                            val msg = engine.restoreQuickProfile()
                            profiles.setActiveProfileId(null)
                            lastLowEnd = engine.readLowEndTweaksStatus()
                            lastLimits = engine.readProcessLimitsStatus()
                            safeUi { toast(msg) }
                        }
                    } else {
                        runTask("Activando perfil ${prof.label}...") {
                            val msg = engine.applyQuickProfile(prof)
                            profiles.setActiveProfileId(prof.id)
                            lastLowEnd = engine.readLowEndTweaksStatus()
                            lastLimits = engine.readProcessLimitsStatus()
                            safeUi { toast(msg) }
                        }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        if (idx < QuickProfile.entries.lastIndex) rightMargin = dp(6)
                    }
                })
            }
            addView(row)
            if (activeProf != null) {
                addView(makePillButton("Volver a perfil normal", cSoft, cMuted) {
                    runTask("Restaurando perfil normal...") {
                        val msg = engine.restoreQuickProfile()
                        profiles.setActiveProfileId(null)
                        lastLowEnd = engine.readLowEndTweaksStatus()
                        lastLimits = engine.readProcessLimitsStatus()
                        safeUi { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                        topMargin = dp(8)
                    }
                })
            }
        })

        // Bloque 4: Real bottleneck detector ("¿Por qué se traba?")
        container.addView(makeCard().apply {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "¿Por qué se traba mi celular?"
                    setTextColor(cText)
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(makeSmallChip("Analizar", cWineSoft, cWine) {
                    val live = engine.readLocalMetrics()
                    lastLagCauses = ProfileManager.diagnoseLagCause(
                        ramTotalMb = live.ramTotalMb,
                        ramAvailableMb = live.ramAvailableMb,
                        storageTotalGb = live.storageTotalGb,
                        storageFreeGb = live.storageFreeGb,
                        tempC = live.temperatureC,
                        jitterMs = lastPing?.jitterMs,
                    )
                    render()
                }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)) })
            }
            addView(row)
            if (lastLagCauses.isNotEmpty()) {
                lastLagCauses.forEach { c ->
                    val col = when (c.severity) {
                        "high" -> cDanger
                        "warn" -> cAmber
                        else -> cGood
                    }
                    addView(TextView(this@MainActivity).apply {
                        text = "• ${c.title}: ${c.detail}"
                        setTextColor(col)
                        textSize = 12f
                        setLineSpacing(dp(2).toFloat(), 1f)
                        setPadding(0, dp(6), 0, 0)
                    })
                }
                if (lastPing == null) {
                    addView(TextView(this@MainActivity).apply {
                        text = "Tip: prueba tu ping en la pestaña Red para incluir también tu internet."
                        setTextColor(cSubtle)
                        textSize = 11f
                        setPadding(0, dp(6), 0, 0)
                    })
                }
            }
        })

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
                        syncPresetForGame(g.pkg)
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
                val adv = profiles.isAdvancedMode()
                container.addView(makeListItemCard(
                    badgeText = pretty.take(1),
                    badgeBg = if (p.isProtected) cDangerSoft else cSoft,
                    badgeColor = if (p.isProtected) cDanger else cWine,
                    title = pretty,
                    subtitle = if (adv) p.pkg else if (p.isProtected) "Protegida por el sistema" else "En segundo plano",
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
        val greenPkgs = greens.map { it.pkg }
        val greenPkgSet = greenPkgs.toSet()
        // Keep only valid currently-present optional selections
        selectedYellow.retainAll(yellows.map { it.pkg }.toSet())

        var cleanActionBtn: Button? = null
        var heroCleanBar: LinearLayout? = null
        var yellowCleanRow: LinearLayout? = null
        var yellowCleanBtn: Button? = null

        fun yellowSnapshot(): Set<String> = synchronized(selectedYellow) { selectedYellow.toSet() }

        fun currentTargets(): List<String> = (greenPkgs + yellowSnapshot()).distinct()

        fun startSelectedCleanup() {
            val chosen = currentTargets()
            if (chosen.isEmpty()) {
                toast("Marca al menos una app para limpiar.")
                return
            }
            runTask("Limpiando ${chosen.size} app(s)...") {
                val msg = engine.applyCleanup(chosen)
                selectedYellow.clear()
                lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                safeUi {
                    if (msg.contains("Fallaron") || msg.contains("BLOQUEADO") || msg.contains("No hay apps")) {
                        val issue = Diagnostics.classifyShellErrorForOem(msg, engine.oemFamily())
                        if (issue != null) showIssuePopup(issue) else showInfo("Resultado", msg)
                    } else {
                        showInfo("¡Limpieza lista!", msg)
                    }
                }
            }
        }

        fun updateCleanButtons() {
            val snap = yellowSnapshot()
            val count = (greenPkgs + snap).distinct().size
            val optCount = snap.count { it !in greenPkgSet }
            cleanActionBtn?.text = "Limpiar ($count)"
            heroCleanBar?.visibility = if (count > 0) View.VISIBLE else View.GONE
            yellowCleanBtn?.text = "Limpiar marcadas ($optCount)"
            yellowCleanRow?.visibility = if (optCount > 0) View.VISIBLE else View.GONE
        }

        val heroCard = makeHeroCard(
            title = if (greens.isEmpty()) "Todo limpio por aquí" else "${greens.size} apps innecesarias",
            subtitle = "Guardamos una copia antes de limpiar. Si te arrepientes, pulsa 'Deshacer' arriba.",
            ctaLabel = "Limpiar (${currentTargets().size})",
            barHint = "Limpieza segura y reversible",
            onCta = { startSelectedCleanup() },
        )
        // Grab references to inner bar & CTA button so checkbox toggles update count live without rebuilding UI
        heroCleanBar = heroCard.getChildAt(heroCard.childCount - 1) as? LinearLayout
        cleanActionBtn = heroCleanBar?.getChildAt(heroCleanBar.childCount - 1) as? Button
        heroCleanBar?.visibility = if (currentTargets().isNotEmpty()) View.VISIBLE else View.GONE
        container.addView(heroCard)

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
                            updateCleanButtons()
                        }
                    }
                    listHolder.addView(cb)
                }
                if (matches.size > limit) {
                    listHolder.addView(TextView(this@MainActivity).apply {
                        text = "Mostrando $limit de ${matches.size}. Usa el buscador para encontrar más."
                        setTextColor(cSubtle)
                        textSize = 11f
                        setPadding(dp(4), dp(6), dp(4), 0)
                    })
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
            val initOptCount = yellowSnapshot().count { it !in greenPkgSet }
            val optRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                visibility = if (initOptCount > 0) View.VISIBLE else View.GONE
            }
            val optBtn = makePillButton("Limpiar marcadas ($initOptCount)", cWine, Color.WHITE) {
                startSelectedCleanup()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            }
            val clearOptBtn = makePillButton("Desmarcar", cSoft, cMuted) {
                selectedYellow.clear()
                populateYellows(cleanerQuery)
                updateCleanButtons()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42))
                setPadding(dp(14), 0, dp(14), 0)
            }
            yellowCleanBtn = optBtn
            yellowCleanRow = optRow
            optRow.addView(optBtn)
            optRow.addView(clearOptBtn)
            addView(optRow)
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

        // Extra speed & storage tools (Bloque 1)
        container.addView(makeListSectionHeader("Limpieza y rapidez extra", "Opcional"))
        container.addView(makeCard().apply {
            addView(bodyText("Ayuda a que tus apps abran con menos tirones y abre Almacenamiento para borrar archivos viejos."))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makePillButton("Acelerar apps", cWine, Color.WHITE) {
                if (updater.isFeatureDisabled("speed_compile")) {
                    toast("Esta función está pausada temporalmente para tu modelo.")
                    return@makePillButton
                }
                runTask("Preparando tus apps para abrir más rápido...") {
                    val msg = engine.optimizeSpeedProfile(rep.userPackages, selectedGamePkg, false) { s ->
                        setProgressText(s)
                    }
                    safeUi { showInfo("¡Listo!", msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) }
            })
            row.addView(makePillButton("Almacenamiento", cWineSoft, cWine) {
                openStorageSettings()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        })

        // Old / unused apps with size, day filters & multi-select (Bloque 1)
        container.addView(makeListSectionHeader("Apps que casi no usas", if (lastUnused.isEmpty()) "Opcional" else "${lastUnused.size} analizadas"))
        container.addView(makeCard().apply {
            addView(bodyText("Ve cuánto ocupan y hace cuánto no las abres. Puedes pausarlas (se pueden recuperar) o quitarlas."))
            addView(makePillButton(
                if (lastUnused.isEmpty()) "Buscar apps sin uso" else "Volver a revisar",
                cWineSoft,
                cWine
            ) {
                runTask("Revisando cuándo abriste tus apps...") {
                    val items = engine.listUnusedAppsDetailed(rep.userPackages) { s -> setProgressText(s) }
                    lastUnused = items
                    selectedUnused.retainAll(items.map { it.pkg }.toSet())
                    safeUi {
                        val hasHistory = items.any { it.ageDays >= 0 }
                        if (items.isEmpty()) {
                            showInfo("Sin apps para revisar", "No encontramos apps extras instaladas por ahora.")
                        } else if (!hasHistory) {
                            showInfo("Sin fechas aún", "Tu celular todavía no guardó fechas recientes de uso, pero igual te mostramos el tamaño disponible.")
                        } else {
                            toast("Listo: ${items.size} apps revisadas.")
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(10)
                }
            })

            if (lastUnused.isNotEmpty()) {
                val filterRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, dp(6))
                }
                val filters = listOf(
                    "all" to "Todas",
                    "30" to "+30d",
                    "60" to "+60d",
                    "90" to "+90d",
                    "never" to "Sin abrir",
                )
                filters.forEachIndexed { idx, (key, label) ->
                    val active = unusedFilter == key
                    filterRow.addView(TextView(this@MainActivity).apply {
                        text = label
                        gravity = Gravity.CENTER
                        textSize = 10.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (active) Color.WHITE else cMuted)
                        background = roundedBg(if (active) cObsidian else cSoft, if (active) cObsidian else cBorder, 16)
                        setPadding(dp(4), dp(7), dp(4), dp(7))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < filters.lastIndex) rightMargin = dp(5)
                        }
                        setOnClickListener {
                            unusedFilter = key
                            render()
                        }
                    })
                }
                addView(filterRow)

                val filtered = OptimizerEngine.filterUnusedApps(lastUnused, unusedFilter)
                if (filtered.isEmpty()) {
                    addView(bodyText("Ninguna app coincide con este filtro."))
                } else {
                    val displayedUnused = filtered.take(25)
                    val visiblePkgs = displayedUnused.map { it.pkg }
                    fun visibleSelectedUnused(): List<String> = synchronized(selectedUnused) {
                        visiblePkgs.filter { it in selectedUnused }
                    }
                    var pauseUnusedBtn: Button? = null
                    var removeUnusedBtn: Button? = null
                    fun updateUnusedButtons() {
                        val count = visibleSelectedUnused().size
                        pauseUnusedBtn?.text = if (count > 0) "Pausar elegidas ($count)" else "Pausar elegidas"
                        removeUnusedBtn?.text = if (count > 0) "Quitar elegidas ($count)" else "Quitar elegidas"
                    }

                    displayedUnused.forEach { info ->
                        val cb = CheckBox(this@MainActivity).apply {
                            val meta = if (info.sizeMb > 0.0) "${info.ageLabel} • ${info.sizeLabel}" else info.ageLabel
                            text = "${info.label}\n$meta"
                            setTextColor(cText)
                            textSize = 12.5f
                            buttonTintList = ColorStateList.valueOf(cWine)
                            isChecked = info.pkg in selectedUnused
                            setPadding(dp(4), dp(6), dp(4), dp(6))
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) selectedUnused.add(info.pkg) else selectedUnused.remove(info.pkg)
                                updateUnusedButtons()
                            }
                        }
                        addView(cb)
                    }
                    if (filtered.size > 25) {
                        addView(TextView(this@MainActivity).apply {
                            text = "Mostrando las primeras 25 de ${filtered.size} apps en este filtro."
                            setTextColor(cSubtle)
                            textSize = 11f
                            setPadding(dp(4), dp(4), dp(4), 0)
                        })
                    }

                    val batchRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(10), 0, 0)
                    }
                    val pBtn = makePillButton("Pausar elegidas", cWineSoft, cWine) {
                        val chosen = visibleSelectedUnused()
                        if (chosen.isEmpty()) {
                            toast("Marca primero una o más apps visibles.")
                            return@makePillButton
                        }
                        runTask("Pausando apps elegidas...") {
                            val msg = engine.disableAppsBatch(chosen)
                            val chosenSet = chosen.toSet()
                            selectedUnused.removeAll(chosenSet)
                            lastUnused = lastUnused.filter { it.pkg !in chosenSet }
                            lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                            safeUi { showInfo("Apps pausadas", msg) }
                        }
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) } }
                    pauseUnusedBtn = pBtn
                    batchRow.addView(pBtn)

                    val rBtn = makePillButton("Quitar elegidas", cDanger, Color.WHITE) {
                        val chosen = visibleSelectedUnused()
                        if (chosen.isEmpty()) {
                            toast("Marca primero una o más apps visibles.")
                            return@makePillButton
                        }
                        newDialogBuilder()
                            .setTitle("¿Quitar ${chosen.size} app(s)?")
                            .setMessage("Se desinstalarán de tu celular. Si prefieres poder volver a activarlas con un toque, usa 'Pausar elegidas'.")
                            .setPositiveButton("Sí, quitar") { _, _ ->
                                runTask("Quitando apps elegidas...") {
                                    val msg = engine.uninstallAppsBatch(chosen)
                                    val chosenSet = chosen.toSet()
                                    selectedUnused.removeAll(chosenSet)
                                    lastUnused = lastUnused.filter { it.pkg !in chosenSet }
                                    lastReport = engine.generateRadiography { s -> setProgressText(friendlyStep(s)) }
                                    safeUi { showInfo("Listo", msg) }
                                }
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f) }
                    removeUnusedBtn = rBtn
                    batchRow.addView(rBtn)
                    updateUnusedButtons()
                    addView(batchRow)
                }
            }
        })

        // Bloque 2: Background control per app + Wakeup detector + Cached process limit
        container.addView(makeListSectionHeader("Control de fondo", "Ahorra batería y RAM"))
        container.addView(makeCard().apply {
            addView(bodyText("Elige cómo se comportan tus apps cuando no las estás usando. Nunca tocamos tus apps importantes."))
            val bgCandidates = rep.apps
                .filter { !it.isSystem && it.level != "red" && rep.games.none { g -> g.pkg == it.pkg } }
                .sortedByDescending { it.liveRamMb }
                .take(8)
            if (bgCandidates.isEmpty()) {
                addView(bodyText("No hay apps adicionales para ajustar por ahora."))
            } else {
                bgCandidates.forEach { app ->
                    val row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(8), 0, dp(4))
                    }
                    val left = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(this@MainActivity).apply {
                            text = app.label
                            setTextColor(cText)
                            textSize = 12.5f
                            typeface = Typeface.DEFAULT_BOLD
                        })
                        if (app.liveRamMb > 0) {
                            addView(TextView(this@MainActivity).apply {
                                text = "Usando ${app.liveRamMb} MB ahora"
                                setTextColor(cMuted)
                                textSize = 10.5f
                            })
                        }
                    }
                    row.addView(left)
                    BackgroundProfile.entries.forEachIndexed { idx, prof ->
                        val chipColor = when (prof) {
                            BackgroundProfile.NORMAL -> cSoft to cText
                            BackgroundProfile.SAVER -> cAmberSoft to cAmber
                            BackgroundProfile.FREEZE -> cWineSoft to cWine
                        }
                        row.addView(makeSmallChip(prof.label, chipColor.first, chipColor.second) {
                            runTask("Ajustando ${app.label}...") {
                                val msg = engine.applyAppBackgroundProfile(app.pkg, prof)
                                safeUi { toast(msg) }
                            }
                        }.apply {
                            textSize = 10.5f
                            setPadding(dp(9), 0, dp(9), 0)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                dp(30)
                            ).apply { if (idx < BackgroundProfile.entries.lastIndex) rightMargin = dp(4) }
                        })
                    }
                    addView(row)
                }
            }

            addView(makePillButton("Ver apps que despiertan tu celular", cWineSoft, cWine) {
                runTask("Revisando qué apps despiertan tu batería...") {
                    lastWakeups = engine.detectWakeupApps()
                    safeUi {
                        if (lastWakeups.isEmpty()) toast("No encontramos apps despertando de más por ahora.")
                        else toast("Detectamos ${lastWakeups.size} apps activas en segundo plano.")
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                    topMargin = dp(10)
                }
            })

            lastWakeups.forEach { w ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(2))
                }
                row.addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(this@MainActivity).apply {
                        text = w.label
                        setTextColor(cText)
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = w.detail
                        setTextColor(cAmber)
                        textSize = 10.5f
                    })
                })
                row.addView(makeSmallChip("Ahorrar", cAmberSoft, cAmber) {
                    runTask("Limitando ${w.label}...") {
                        val msg = engine.applyAppBackgroundProfile(w.pkg, BackgroundProfile.SAVER)
                        safeUi { toast(msg) }
                    }
                }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30)) })
                addView(row)
            }
        })

        // Reversible cached apps limit
        container.addView(makeListSectionHeader("Apps guardadas en memoria", "Reversible"))
        container.addView(makeCard().apply {
            val lim = lastLimits
            val currentTxt = if (lim != null) {
                "Ahora: ${if (lim.maxCachedProcesses == "auto") "Automático de Android" else "${lim.maxCachedProcesses} apps"}"
            } else {
                "En celulares de 3–4 GB RAM, limitar apps en pausa libera memoria real sin romper nada."
            }
            addView(bodyText(currentTxt))
            if (lim != null && lim.virtualRamWarning) {
                addView(TextView(this@MainActivity).apply {
                    val gb = String.format(Locale.US, "%.1f", lim.swapTotalMb / 1024.0)
                    text = "Tip: tu celular tiene ~$gb GB de RAM virtual. Si sientes tirones, prueba apagarla en Ajustes."
                    setTextColor(cAmber)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(6), 0, 0)
                })
            }
            val limRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            limRow.addView(makePillButton("Normal", cSoft, cText) {
                runTask("Restaurando memoria a normal...") {
                    val msg = engine.setCachedProcessesLimit(null)
                    lastLimits = engine.readProcessLimitsStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) } })
            limRow.addView(makePillButton("16 apps", cWineSoft, cWine) {
                if (updater.isFeatureDisabled("cached_limit")) {
                    toast("Ajuste pausado temporalmente para tu modelo.")
                    return@makePillButton
                }
                runTask("Ajustando límite a 16 apps...") {
                    val msg = engine.setCachedProcessesLimit(16)
                    lastLimits = engine.readProcessLimitsStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) } })
            limRow.addView(makePillButton("10 apps", cWine, Color.WHITE) {
                if (updater.isFeatureDisabled("cached_limit")) {
                    toast("Ajuste pausado temporalmente para tu modelo.")
                    return@makePillButton
                }
                runTask("Ajustando límite a 10 apps...") {
                    val msg = engine.setCachedProcessesLimit(10)
                    lastLimits = engine.readProcessLimitsStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) })
            addView(limRow)
        })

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
                title = "Impulsa tu juego",
                subtitle = "Elige un juego para cerrar lo innecesario, darle prioridad y abrirlo al instante."
            ))
        }

        // NEW: 1-tap "Impulsa tu juego" launcher cards for every detected game
        val gameFluidezLabels = mutableListOf<TextView>()
        if (rep.games.isNotEmpty()) {
            container.addView(makeListSectionHeader("Toca y juega más fluido", "${rep.games.size} juegos"))
            rep.games.forEach { g ->
                val savedForCard = profiles.loadGamePreset(g.pkg)
                val initialCardScale = if (manualScaleOverrideInSession) {
                    selectedScalePct
                } else {
                    savedForCard?.scalePercent ?: selectedScalePct
                }
                container.addView(makeCard().apply {
                    val topRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(TextView(this@MainActivity).apply {
                            text = g.icon
                            gravity = Gravity.CENTER
                            textSize = 16f
                            background = circleBg(cWineSoft)
                            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) }
                        })
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            addView(TextView(this@MainActivity).apply {
                                text = g.name
                                setTextColor(cText)
                                textSize = 14.5f
                                typeface = Typeface.DEFAULT_BOLD
                            })
                            val subTv = TextView(this@MainActivity).apply {
                                text = "Pausa apps pesadas • Fluidez $initialCardScale%"
                                setTextColor(cMuted)
                                textSize = 11.5f
                            }
                            gameFluidezLabels.add(subTv)
                            addView(subTv)
                        })
                    }
                    addView(topRow)
                    addView(makePillButton("Impulsar y jugar  ▶", cWine, Color.WHITE) {
                        selectedGamePkg = g.pkg
                        val saved = profiles.loadGamePreset(g.pkg)
                        val useScale = if (manualScaleOverrideInSession) {
                            selectedScalePct
                        } else {
                            saved?.scalePercent ?: selectedScalePct
                        }
                        selectedScalePct = useScale
                        val validInstalled = rep.apps
                            .filter { !it.isSystem && it.level != "red" && it.pkg != g.pkg }
                            .map { it.pkg }
                            .toSet()
                        val savedInstalled = saved?.pausedApps?.filter { it in validInstalled }.orEmpty()
                        val pauseApps = if (savedInstalled.isNotEmpty()) savedInstalled else validInstalled.toList()
                        selectedDns = saved?.dnsPreset ?: selectedDns
                        profiles.saveGamePreset(GamePreset(g.pkg, useScale, selectedDns, pauseApps.toSet()))
                        val prevTurbo = activeTurboBackup
                        runTask("Impulsando ${g.name}...") {
                            if (prevTurbo != null) {
                                setProgressText("Cerrando sesión anterior...")
                                engine.deactivateGameTurbo(prevTurbo)
                                activeTurboBackup = null
                            }
                            val (bkp, msg) = engine.activateGameTurbo(g.pkg, useScale, pauseApps, false)
                            activeTurboBackup = bkp
                            displayOverrideActive = engine.hasDisplayOverrideActive()
                            setProgressText("Abriendo ${g.name}...")
                            val launched = engine.launchGame(g.pkg)
                            safeUi {
                                if (launched) {
                                    toast("¡${g.name} impulsado! Recordamos tus ajustes para la próxima.")
                                } else {
                                    showInfo("Juego impulsado", "$msg\n\nÁbrelo manualmente desde tu pantalla de inicio.")
                                }
                            }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                            topMargin = dp(10)
                        }
                    })
                })
            }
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
            val scales = listOf(100 to "Normal (100%)", 85 to "Equilibrado (85%)", 75 to "Recomendado (75%)", 65 to "Más fluidez (65%)")
            var scaleSpinnerRef: Spinner? = null
            val spinner = makeLightSpinner(gameOptions.map { it.first }).apply {
                setSelection(gameOptions.indexOfFirst { it.second == selectedGamePkg }.coerceAtLeast(0))
                var skipFirstGame = true
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (skipFirstGame) {
                            skipFirstGame = false
                            return
                        }
                        val pickedPkg = gameOptions.getOrNull(position)?.second ?: ""
                        syncPresetForGame(pickedPkg)
                        val targetIdx = scales.indexOfFirst { it.first == selectedScalePct }
                        if (targetIdx >= 0 && scaleSpinnerRef?.selectedItemPosition != targetIdx) {
                            scaleSpinnerRef?.setSelection(targetIdx)
                        }
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                }
            }
            addView(spinner)

            addView(sectionTitle("2. Fluidez del juego", cText).apply {
                setPadding(0, dp(14), 0, dp(2))
            })
            addView(bodyText("En Android 12 o nuevo, bajamos la carga solo dentro del juego (tu pantalla y teclado quedan intactos)."))
            val scaleSpinner = makeLightSpinner(scales.map { it.second }).apply {
                val sIdx = scales.indexOfFirst { it.first == selectedScalePct }
                setSelection(if (sIdx >= 0) sIdx else 2)
                var skipFirstCallback = true
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (skipFirstCallback) {
                            skipFirstCallback = false
                            return
                        }
                        val picked = scales.getOrNull(position)?.first ?: return
                        if (picked == selectedScalePct) return
                        selectedScalePct = picked
                        manualScaleOverrideInSession = true
                        gameFluidezLabels.forEach { tv ->
                            tv.text = "Pausa apps pesadas • Fluidez $picked%"
                        }
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                }
            }
            scaleSpinnerRef = scaleSpinner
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
                if (chosenGame.isNotBlank()) {
                    val prev = profiles.loadGamePreset(chosenGame)
                    profiles.saveGamePreset(GamePreset(chosenGame, chosenScale, prev?.dnsPreset ?: selectedDns, pauseApps.toSet()))
                }
                val prevTurbo = activeTurboBackup
                runTask("Preparando tu celular para jugar...") {
                    if (prevTurbo != null) {
                        engine.deactivateGameTurbo(prevTurbo)
                        activeTurboBackup = null
                    }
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

        // Bloque 3: In-game comfort toggles (No Molestar + brillo estable)
        container.addView(makeListSectionHeader("Mientras juegas", "Automático"))
        container.addView(makeCard().apply {
            val cbDnd = CheckBox(this@MainActivity).apply {
                text = "Activar No Molestar al iniciar un juego"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = engine.isAutoDndInGame()
                setOnCheckedChangeListener { _, checked ->
                    engine.setAutoDndInGame(checked)
                }
            }
            val cbBright = CheckBox(this@MainActivity).apply {
                text = "Evitar saltos de brillo automático al jugar"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = engine.isFixedBrightnessInGame()
                setOnCheckedChangeListener { _, checked ->
                    engine.setFixedBrightnessInGame(checked)
                }
            }
            addView(cbDnd)
            addView(cbBright)
            addView(bodyText("Ambos vuelven a como estaban cuando tocas 'Terminar'."))
        })

        // Bloque 3: Real low-end Developer Options tweaks (all reversible)
        container.addView(makeListSectionHeader("Mejoras para gama baja", "Reversibles"))
        container.addView(makeCard().apply {
            val status = lastLowEnd
            addView(makePillButton("Ver estado actual", cSoft, cText) {
                runTask("Leyendo ajustes del celular...") {
                    lastLowEnd = engine.readLowEndTweaksStatus()
                    safeUi { toast("Estado actualizado.") }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                    bottomMargin = dp(10)
                }
            })

            val blurRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(8))
            }
            blurRow.addView(makePillButton(
                if (status?.blursDisabled == true) "Desenfoques: OFF" else "Quitar desenfoques",
                if (status?.blursDisabled == true) cGoodSoft else cWineSoft,
                if (status?.blursDisabled == true) cGood else cWine,
            ) {
                if (updater.isFeatureDisabled("low_end_tweaks")) {
                    toast("Ajuste pausado temporalmente para tu modelo.")
                    return@makePillButton
                }
                val target = !(status?.blursDisabled ?: false)
                runTask("Ajustando efectos visuales...") {
                    val msg = engine.setWindowBlursDisabled(target)
                    lastLowEnd = engine.readLowEndTweaksStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) } })

            blurRow.addView(makePillButton(
                if (status?.hiddenScansOff == true) "Escaneos: OFF" else "Apagar escaneos",
                if (status?.hiddenScansOff == true) cGoodSoft else cWineSoft,
                if (status?.hiddenScansOff == true) cGood else cWine,
            ) {
                if (updater.isFeatureDisabled("low_end_tweaks")) {
                    toast("Ajuste pausado temporalmente para tu modelo.")
                    return@makePillButton
                }
                val target = !(status?.hiddenScansOff ?: false)
                runTask("Ajustando Wi-Fi y Bluetooth ocultos...") {
                    val msg = engine.setHiddenScansDisabled(target)
                    lastLowEnd = engine.readLowEndTweaksStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) })
            addView(blurRow)

            addView(TextView(this@MainActivity).apply {
                text = "Frecuencia de pantalla"
                setTextColor(cText)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(6), 0, dp(6))
            })
            val hzRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(8))
            }
            listOf("auto" to "Auto", "60" to "60 Hz", "90" to "90 Hz").forEachIndexed { idx, (key, label) ->
                val active = status?.peakRefreshRate == key
                hzRow.addView(makePillButton(
                    label,
                    if (active) cObsidian else cSoft,
                    if (active) Color.WHITE else cText,
                ) {
                    runTask("Cambiando frecuencia...") {
                        val msg = engine.setRefreshRatePreset(key)
                        lastLowEnd = engine.readLowEndTweaksStatus()
                        safeUi { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx < 2) rightMargin = dp(6)
                    }
                })
            }
            addView(hzRow)

            val extraRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(8))
            }
            extraRow.addView(makePillButton(
                if (status?.stayAwakeCharging == true) "Al cargar: ON" else "Pantalla al cargar",
                if (status?.stayAwakeCharging == true) cGoodSoft else cSoft,
                if (status?.stayAwakeCharging == true) cGood else cText,
            ) {
                val target = !(status?.stayAwakeCharging ?: false)
                runTask("Actualizando pantalla al cargar...") {
                    val msg = engine.setStayAwakeWhileCharging(target)
                    lastLowEnd = engine.readLowEndTweaksStatus()
                    safeUi { toast(msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) } })

            extraRow.addView(makePillButton("Optimizar disco", cWineSoft, cWine) {
                runTask("Optimizando memoria interna...") {
                    val msg = engine.runStorageTrim()
                    safeUi { showInfo("Disco", msg) }
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) })
            addView(extraRow)

            addView(makePillButton("Devolver estas mejoras a normal", cSoft, cMuted) {
                runTask("Restaurando ajustes...") {
                    val msg = engine.restoreAllLowEndTweaks()
                    lastLowEnd = engine.readLowEndTweaksStatus()
                    safeUi { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40))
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
                var skipFirstDns = true
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (skipFirstDns) {
                            skipFirstDns = false
                            return
                        }
                        selectedDns = dnsList.getOrNull(position)?.first ?: "cloudflare"
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                }
            }
            addView(dnsSpinner)

            val cbRestrict = CheckBox(this@MainActivity).apply {
                text = "Pausar datos de otras apps en el fondo"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = netRestrictBg
                setOnCheckedChangeListener { _, checked -> netRestrictBg = checked }
            }
            val cbWifi = CheckBox(this@MainActivity).apply {
                text = "Mantener el Wi-Fi despierto al jugar"
                setTextColor(cText)
                textSize = 13f
                buttonTintList = ColorStateList.valueOf(cWine)
                isChecked = netKeepWifiAwake
                setOnCheckedChangeListener { _, checked -> netKeepWifiAwake = checked }
            }
            addView(cbRestrict)
            addView(cbWifi)

            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            row.addView(makePillButton("Aplicar", cWine, Color.WHITE) {
                if (updater.isFeatureDisabled("network_boost")) {
                    toast("Ajuste de red pausado temporalmente para tu modelo.")
                    return@makePillButton
                }
                selectedDns = dnsList.getOrNull(dnsSpinner.selectedItemPosition)?.first ?: "cloudflare"
                if (selectedGamePkg.isNotBlank()) {
                    val prev = profiles.loadGamePreset(selectedGamePkg)
                    profiles.saveGamePreset(
                        GamePreset(
                            gamePkg = selectedGamePkg,
                            scalePercent = prev?.scalePercent ?: selectedScalePct,
                            dnsPreset = selectedDns,
                            pausedApps = prev?.pausedApps ?: emptySet(),
                        )
                    )
                }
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
            val hostSpinner = makeLightSpinner(hosts).apply {
                setSelection(hosts.indexOf(selectedPingHost).coerceAtLeast(0))
                var skipFirstHost = true
                onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                        if (skipFirstHost) {
                            skipFirstHost = false
                            return
                        }
                        selectedPingHost = hosts.getOrNull(position) ?: "1.1.1.1"
                    }
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                }
            }
            addView(hostSpinner)
            addView(makePillButton("Probar ahora", cWineSoft, cWine) {
                val h = hosts.getOrNull(hostSpinner.selectedItemPosition) ?: "1.1.1.1"
                selectedPingHost = h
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

            // Bloque 4: Before / After benchmark comparison
            val cmpRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            cmpRow.addView(makePillButton("Guardar 'Antes'", cSoft, cText) {
                val live = engine.readLocalMetrics()
                profiles.saveBeforeSnapshot(
                    PerfSnapshot(
                        ramAvailableMb = live.ramAvailableMb,
                        avgPingMs = lastPing?.avgMs,
                        jitterMs = lastPing?.jitterMs,
                        tempC = live.temperatureC,
                        timestampMs = System.currentTimeMillis(),
                    )
                )
                lastComparisonText = null
                toast("Punto 'Antes' guardado. Ahora optimiza y vuelve a medir.")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) } })

            cmpRow.addView(makePillButton("Comparar ahora", cWineSoft, cWine) {
                val before = profiles.loadBeforeSnapshot()
                if (before == null) {
                    toast("Primero toca \"Guardar 'Antes'\" para poder comparar.")
                    return@makePillButton
                }
                val live = engine.readLocalMetrics()
                val after = PerfSnapshot(
                    ramAvailableMb = live.ramAvailableMb,
                    avgPingMs = lastPing?.avgMs,
                    jitterMs = lastPing?.jitterMs,
                    tempC = live.temperatureC,
                    timestampMs = System.currentTimeMillis(),
                )
                lastComparisonText = ProfileManager.formatComparisonDelta(before, after)
                render()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
            addView(cmpRow)

            lastComparisonText?.let { diffText ->
                addView(TextView(this@MainActivity).apply {
                    text = "Antes vs Después:\n$diffText"
                    setTextColor(cGood)
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    background = roundedBg(cGoodSoft, cGoodSoft, 14, 0)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                })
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

        // Bloque 2: Revisor de ajustes malos (Auditor de Opciones de Desarrollador)
        container.addView(makeListSectionHeader("Revisor de ajustes", "Detecta frenos"))
        container.addView(makeCard().apply {
            addView(bodyText("Revisamos si algún ajuste activado por error (como 4x MSAA, 'No mantener actividades' o RAM virtual alta) está poniendo lento tu celular."))
            addView(makePillButton("Revisar ajustes ahora", cWineSoft, cWine) {
                runTask("Revisando ajustes internos...") {
                    lastAudit = engine.auditDeveloperSettings()
                    safeUi {
                        if (lastAudit.isEmpty()) toast("¡Excelente! No encontramos ajustes que frenen tu celular.")
                        else toast("Encontramos ${lastAudit.size} punto(s) para revisar.")
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                    topMargin = dp(10)
                }
            })
        })

        lastAudit.forEach { issue ->
            val accent = when (issue.severity) {
                "high" -> cDanger
                "warn" -> cAmber
                else -> cWine
            }
            val soft = when (issue.severity) {
                "high" -> cDangerSoft
                "warn" -> cAmberSoft
                else -> cWineSoft
            }
            container.addView(makeCard().apply {
                addView(makeListItemCard(
                    badgeText = if (issue.severity == "high") "!" else "i",
                    badgeBg = soft,
                    badgeColor = accent,
                    title = issue.title,
                    subtitle = issue.detail,
                    rightTop = if (issue.canFix) "Fácil" else "Aviso",
                    rightColor = accent,
                ))
                if (issue.canFix) {
                    addView(makePillButton("Corregir ahora", accent, Color.WHITE) {
                        runTask("Corrigiendo ajuste...") {
                            val msg = engine.fixAuditIssue(issue.id)
                            lastAudit = engine.auditDeveloperSettings()
                            safeUi { toast(msg) }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply {
                            topMargin = dp(4)
                        }
                    })
                }
            })
        }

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
                        if (chosen.id == activeTurboBackup?.id) {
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
                    addView(sectionTitle("Modo de vista", cText))
                    val advNow = profiles.isAdvancedMode()
                    val vRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    vRow.addView(makePillButton("Fácil", if (!advNow) cObsidian else cSoft, if (!advNow) Color.WHITE else cText) {
                        profiles.setAdvancedMode(false)
                        rebuildGuide()
                        render()
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) } })
                    vRow.addView(makePillButton("Avanzado", if (advNow) cObsidian else cSoft, if (advNow) Color.WHITE else cText) {
                        profiles.setAdvancedMode(true)
                        rebuildGuide()
                        render()
                    }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
                    addView(vRow)
                    addView(bodyText("En Avanzado también mostramos los nombres técnicos internos de las apps."))
                })

                box.addView(makeCard().apply {
                    addView(sectionTitle("Mitos que NO sirven en tu celular", cAmber))
                    addView(bodyText(
                        "• Velocidad de puntero: solo afecta ratón/OTG externo, no acelera tu pantalla táctil.\n" +
                            "• Forzar 4x MSAA: en gama baja hace lo contrario (baja FPS y calienta más).\n" +
                            "• No mantener actividades: cierra tus juegos al cambiar de app por 1 segundo.\n" +
                            "• Forzar GPU 2D o editar el kernel: sin Root no es real y solo puede dar fallos."
                    ))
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
