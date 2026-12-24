package com.droidpulse.mobile

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private val REQ_SHIZUKU = 4201
    private val bg = Executors.newSingleThreadExecutor()

    private lateinit var shell: ShizukuShell
    private lateinit var engine: OptimizerEngine

    private lateinit var contentContainer: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var loadingBar: ProgressBar
    private val tabButtons = mutableMapOf<String, TextView>()

    private var activeTab = "radio"
    private var busy = false
    private var lastReport: Radiography? = null
    private var lastFindings: List<SecurityFinding> = emptyList()
    private var lastPing: PingReport? = null
    private var lastNet: NetworkStatus? = null
    private var activeTurboBackup: BackupSnapshot? = null
    private val selectedYellow = mutableSetOf<String>()
    private var selectedGamePkg: String = ""
    private var selectedScalePct: Int = 75
    private var selectedDns = "cloudflare"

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
        if (code == REQ_SHIZUKU && result == PackageManager.PERMISSION_GRANTED) {
            toast("Shizuku autorizado. Cargando datos reales...")
            refreshAll()
        } else {
            toast("Se necesita permiso de Shizuku para optimizar sin Root.")
            render()
        }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            updateStatusBar()
            if (shell.status() == ShizukuStatus.READY) refreshAll() else render()
        }
    }

    private val deadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            updateStatusBar()
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shell = ShizukuShell(this)
        engine = OptimizerEngine(this, shell)

        Shizuku.addRequestPermissionResultListener(permListener)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)

        buildRootUi()
        updateStatusBar()
        render()
        if (shell.status() == ShizukuStatus.READY) {
            refreshAll()
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatusBar()
        if (shell.status() == ShizukuStatus.READY && lastReport == null && !busy) {
            refreshAll()
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        shell.unbind()
        bg.shutdown()
        super.onDestroy()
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
            fitsSystemWindows = true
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
        statusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) }
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(cAmber) }
        }
        statusText = TextView(this).apply {
            text = "Verificando Shizuku..."
            setTextColor(cMuted)
            textSize = 11f
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusText)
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

        loadingBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
        root.addView(loadingBar)

        // Scrollable Body
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(20))
        }
        scroll.addView(contentContainer)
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
        (statusDot.background as? GradientDrawable)?.setColor(color)
        statusText.text = label
    }

    private fun runTask(task: () -> Unit) {
        if (busy) return
        busy = true
        loadingBar.visibility = View.VISIBLE
        bg.execute {
            try {
                task()
            } catch (e: Exception) {
                runOnUiThread { toast("Error: ${e.message}") }
            } finally {
                runOnUiThread {
                    busy = false
                    loadingBar.visibility = View.GONE
                    updateStatusBar()
                    render()
                }
            }
        }
    }

    private fun refreshAll() {
        runTask {
            val rep = engine.generateRadiography()
            val net = engine.getNetworkStatus()
            lastReport = rep
            lastNet = net
            if (selectedGamePkg.isBlank() && rep.games.isNotEmpty()) {
                selectedGamePkg = rep.games.first().pkg
            }
        }
    }

    private fun requireShizukuCard(): View {
        val st = shell.status()
        return makeCard(cAmber).apply {
            addView(sectionTitle("Paso único: conectar Shizuku (Sin Root)", cAmber))
            addView(bodyText(
                when (st) {
                    ShizukuStatus.NOT_INSTALLED ->
                        "Android exige privilegios de depuración (ADB shell) para limpiar bloatware, ajustar DNS o cambiar resolución sin Root.\n\n1. Instala Shizuku (gratis, código abierto).\n2. Activa Opciones de desarrollador → Depuración inalámbrica y vincula Shizuku.\n3. Vuelve aquí y pulsa Conectar."
                    ShizukuStatus.NOT_RUNNING ->
                        "Shizuku ya está instalado, solo falta iniciarlo.\n\n1. Abre Shizuku.\n2. Pulsa Iniciar vía Depuración inalámbrica.\n3. Vuelve aquí."
                    else ->
                        "Shizuku está activo. Solo pulsa el botón para autorizar DroidPulse."
                }
            ))
            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            when (st) {
                ShizukuStatus.NOT_INSTALLED -> {
                    btnRow.addView(makeButton("Descargar Shizuku", cEmerald, cBg) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
                    })
                    btnRow.addView(makeButton("Ajustes dev", cDark, cText, cBorder) {
                        openDevSettings()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    })
                }
                ShizukuStatus.NOT_RUNNING -> {
                    btnRow.addView(makeButton("Abrir Shizuku", cEmerald, cBg) {
                        val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        if (launch != null) startActivity(launch) else toast("No se pudo abrir Shizuku.")
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
                    })
                    btnRow.addView(makeButton("Reverificar", cDark, cText, cBorder) {
                        updateStatusBar()
                        if (shell.status() == ShizukuStatus.READY) refreshAll() else render()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                    })
                }
                else -> {
                    btnRow.addView(makeButton("Autorizar DroidPulse", cEmerald, cBg) {
                        shell.requestPermission(REQ_SHIZUKU)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
                    })
                }
            }
            addView(btnRow)
        }
    }

    private fun openDevSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun render() {
        contentContainer.removeAllViews()
        val ready = shell.status() == ShizukuStatus.READY

        if (!ready) {
            contentContainer.addView(requireShizukuCard())
            // Show real local device telemetry even before Shizuku is started.
            val m = engine.readLocalMetrics()
            contentContainer.addView(makeMetricsCard(Build.BRAND, Build.MODEL, Build.VERSION.RELEASE, m))
            return
        }

        when (activeTab) {
            "radio" -> renderRadiography()
            "cleaner" -> renderCleaner()
            "turbo" -> renderTurbo()
            "network" -> renderNetwork()
            "security" -> renderSecurity()
        }
    }

    private fun makeMetricsCard(brand: String, model: String, ver: String, m: LiveMetrics): LinearLayout {
        val ramPct = if (m.ramTotalMb > 0) (((m.ramTotalMb - m.ramAvailableMb) / m.ramTotalMb) * 100).roundToInt() else 0
        val stoPct = if (m.storageTotalGb > 0) (((m.storageTotalGb - m.storageFreeGb) / m.storageTotalGb) * 100).roundToInt() else 0
        return makeCard().apply {
            addView(sectionTitle("$brand $model • Android $ver", cEmerald))
            addView(metricRow("RAM libre", "${String.format("%.2f", m.ramAvailableMb / 1024.0)} GB de ${String.format("%.1f", m.ramTotalMb / 1024.0)} GB ($ramPct% en uso)"))
            addView(metricRow("Almacenamiento", "${m.storageFreeGb} GB libres de ${m.storageTotalGb} GB ($stoPct% en uso)"))
            addView(metricRow("Temperatura / Batería", "${m.temperatureC} °C • ${m.batteryLevel}%"))
        }
    }

    private fun renderRadiography() {
        val rep = lastReport
        if (rep == null) {
            contentContainer.addView(makeCard().apply {
                addView(bodyText("Pulsa Actualizar para leer los datos reales de tu equipo."))
                addView(makeButton("Actualizar datos", cEmerald, cBg) { refreshAll() })
            })
            return
        }

        contentContainer.addView(makeMetricsCard(rep.brand, rep.model, rep.androidVersion, rep.metrics))

        // Actions
        val actions = makeCard().apply {
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeButton("Liberar RAM", cEmerald, cBg) {
                val targets = rep.apps.filter { !it.isSystem && it.level != "red" }.map { it.pkg }
                runTask {
                    val msg = engine.boostRam(targets)
                    lastReport = engine.generateRadiography()
                    runOnUiThread { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Actualizar", cDark, cSky, cSky) { refreshAll() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        }
        contentContainer.addView(actions)

        // Games
        if (rep.games.isNotEmpty()) {
            contentContainer.addView(makeCard().apply {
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

        // Top Processes
        contentContainer.addView(makeCard().apply {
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

    private fun renderCleaner() {
        val rep = lastReport ?: return renderRadiography()
        val greens = rep.apps.filter { it.level == "green" }
        val yellows = rep.apps.filter { it.level == "yellow" || it.level == "orange" }
        val reds = rep.apps.filter { it.level == "red" }

        contentContainer.addView(makeCard(cEmerald).apply {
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
                        runOnUiThread { showInfo("Resultado de limpieza", msg) }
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

        contentContainer.addView(makeCard(cAmber).apply {
            addView(sectionTitle("Opcionales — tú decides (${yellows.size})", cAmber))
            yellows.take(30).forEach { app ->
                val cb = CheckBox(this@MainActivity).apply {
                    text = if (app.liveRamMb > 0) "${app.label} (${app.liveRamMb} MB en uso)" else app.label
                    setTextColor(cText)
                    textSize = 12.5f
                    isChecked = app.pkg in selectedYellow
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedYellow.add(app.pkg) else selectedYellow.remove(app.pkg)
                    }
                }
                addView(cb)
            }
        })

        if (rep.disabledPackages.isNotEmpty()) {
            contentContainer.addView(makeCard(cSky).apply {
                addView(sectionTitle("Apps deshabilitadas (${rep.disabledPackages.size})", cSky))
                rep.disabledPackages.forEach { pkg ->
                    addView(makeButton("Reactivar: $pkg", cDark, cEmerald, cEmerald) {
                        runTask {
                            val msg = engine.enableApp(pkg)
                            lastReport = engine.generateRadiography()
                            runOnUiThread { toast(msg) }
                        }
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply {
                            topMargin = dp(6)
                        }
                    })
                }
            })
        }

        contentContainer.addView(makeCard(cRose).apply {
            addView(sectionTitle("Protegidas (${reds.size})", cRose))
            addView(bodyText("Bloqueadas desde código (SystemUI, teclado, launcher, Google Play, telefonía, Shizuku)."))
        })
    }

    private fun renderTurbo() {
        val rep = lastReport ?: return renderRadiography()

        activeTurboBackup?.let { bkp ->
            contentContainer.addView(makeCard(cEmerald).apply {
                addView(sectionTitle("Modo Juego Turbo ACTIVO", cEmerald))
                addView(bodyText("Respaldo guardado: ${bkp.id}"))
                addView(makeButton("Volver a la normalidad", Color.WHITE, cBg) {
                    runTask {
                        val msg = engine.deactivateGameTurbo(bkp)
                        activeTurboBackup = null
                        lastReport = engine.generateRadiography()
                        runOnUiThread { toast(msg) }
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
                        topMargin = dp(8)
                    }
                })
            })
        }

        val gameOptions = mutableListOf("Solo escalar pantalla y pausar apps" to "")
        rep.games.forEach { gameOptions.add("${it.icon} ${it.name}" to it.pkg) }
        rep.userPackages.filter { pkg -> rep.games.none { it.pkg == pkg } }.forEach { pkg ->
            gameOptions.add(pkg to pkg)
        }

        contentContainer.addView(makeCard().apply {
            addView(sectionTitle("1. Elige tu juego", cEmerald))
            val spinner = Spinner(this@MainActivity).apply {
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    gameOptions.map { it.first }
                )
                val idx = gameOptions.indexOfFirst { it.second == selectedGamePkg }.coerceAtLeast(0)
                setSelection(idx)
            }
            addView(spinner)

            addView(sectionTitle("2. Escalado de resolución temporal", cSky).apply {
                setPadding(0, dp(12), 0, dp(4))
            })
            val scales = listOf(100 to "100% Nativa", 85 to "85% Balanceado", 75 to "75% Recomendado", 65 to "65% Máximo FPS")
            val scaleSpinner = Spinner(this@MainActivity).apply {
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    scales.map { it.second }
                )
                val sIdx = scales.indexOfFirst { it.first == selectedScalePct }
                setSelection(if (sIdx >= 0) sIdx else 2)
            }
            addView(scaleSpinner)

            addView(makeButton("Activar Modo Juego Turbo", cEmerald, cBg) {
                val chosenGame = gameOptions[spinner.selectedItemPosition].second
                val chosenScale = scales[scaleSpinner.selectedItemPosition].first
                selectedGamePkg = chosenGame
                selectedScalePct = chosenScale
                val pauseApps = rep.apps.filter { !it.isSystem && it.level != "red" && it.pkg != chosenGame }.map { it.pkg }
                runTask {
                    val (bkp, msg) = engine.activateGameTurbo(chosenGame, chosenScale, pauseApps)
                    activeTurboBackup = bkp
                    runOnUiThread { showInfo("Modo Juego Turbo", msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
                    topMargin = dp(14)
                }
            })
        })
    }

    private fun renderNetwork() {
        val net = lastNet
        contentContainer.addView(makeCard().apply {
            addView(sectionTitle("DNS Privado + Prioridad de Red", cSky))
            if (net != null) {
                addView(bodyText("Estado actual: DNS=${if (net.privateDnsMode == "hostname") net.privateDnsHost else "automático"} • Ahorro datos fondo=${if (net.restrictBackground) "ON" else "OFF"}"))
            }

            val dnsList = listOf("cloudflare" to "Cloudflare (1.1.1.1)", "adguard" to "AdGuard Anti-Ads", "google" to "Google DNS", "auto" to "Automático (Operadora)")
            val dnsSpinner = Spinner(this@MainActivity).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, dnsList.map { it.second })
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
                selectedDns = dnsList[dnsSpinner.selectedItemPosition].first
                runTask {
                    val msg = engine.applyNetworkBoost(selectedDns, selectedGamePkg.ifBlank { null }, cbRestrict.isChecked, cbWifi.isChecked)
                    lastNet = engine.getNetworkStatus()
                    runOnUiThread { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) }
            })
            row.addView(makeButton("Restaurar", cDark, cText, cBorder) {
                runTask {
                    val msg = engine.resetNetwork()
                    lastNet = engine.getNetworkStatus()
                    runOnUiThread { toast(msg) }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            })
            addView(row)
        })

        contentContainer.addView(makeCard().apply {
            addView(sectionTitle("Medidor real de Ping y Jitter", cSky))
            val hosts = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")
            val hostSpinner = Spinner(this@MainActivity).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, hosts)
            }
            addView(hostSpinner)
            addView(makeButton("Medir Ping (6 paquetes reales)", cDark, cSky, cSky) {
                val h = hosts[hostSpinner.selectedItemPosition]
                runTask {
                    val res = engine.measurePing(h)
                    res.onSuccess { lastPing = it }
                    res.onFailure { err -> runOnUiThread { toast(err.message ?: "Error en ping") } }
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

    private fun renderSecurity() {
        contentContainer.addView(makeCard().apply {
            addView(sectionTitle("Escáner de Permisos Peligrosos", cAmber))
            addView(bodyText("Analiza APKs instalados fuera de tiendas oficiales (incluye APK manual / null) con permisos de Accesibilidad, SMS, Overlay o instalar otras apps."))
            addView(makeButton("Escanear equipo ahora", cAmber, cBg) {
                runTask {
                    lastFindings = engine.scanSecurity()
                    runOnUiThread {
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
                contentContainer.addView(makeCard(color).apply {
                    addView(sectionTitle("${if (f.riskLevel == "high") "RIESGO ALTO" else "PRECAUCIÓN"} • ${f.pkg}", color))
                    addView(bodyText("${f.summary}\nPermisos: ${f.permissions.joinToString(", ")}"))
                    addView(makeButton("Desinstalar app", cRose, Color.WHITE) {
                        runTask {
                            val msg = engine.uninstallRiskyApp(f.pkg)
                            lastFindings = lastFindings.filter { it.pkg != f.pkg }
                            runOnUiThread { toast(msg) }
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

    private fun showRestoreDialog() {
        val backups = engine.listBackups()
        if (backups.isEmpty()) {
            toast("Aún no hay respaldos guardados.")
            return
        }
        val labels = backups.map { "${it.label} (${it.modifiedPackages.size} apps)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Me arrepentí — Elegir respaldo")
            .setItems(labels) { _, which ->
                val chosen = backups[which]
                runTask {
                    val msg = engine.restoreBackup(chosen.id)
                    activeTurboBackup = null
                    lastReport = engine.generateRadiography()
                    runOnUiThread { showInfo("Restauración", msg) }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showGuideDialog() {
        AlertDialog.Builder(this)
            .setTitle("Guía rápida — DroidPulse Android")
            .setMessage(
                "1. Abre Shizuku y actívalo con Depuración inalámbrica (solo la primera vez, sin Root).\n\n" +
                    "2. Pulsa 'Autorizar DroidPulse'.\n\n" +
                    "3. Inicio: mira RAM/temp reales y libera RAM.\n" +
                    "4. Semáforo: limpia basura segura (Verde) o apps opcionales (Amarillo).\n" +
                    "5. Turbo: escala resolución temporal y pausa apps pesadas al jugar.\n" +
                    "6. Red: cambia DNS privado y mide tu Ping real.\n" +
                    "7. Seguridad: detecta APKs externos con permisos peligrosos.\n\n" +
                    "Todo crea respaldo local antes de cambiar nada."
            )
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun showInfo(title: String, msg: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("OK", null)
            .show()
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
            setPadding(0, dp(5), 0, dp(5))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(cText)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = value
                setTextColor(cEmerald)
                textSize = 12f
                typeface = Typeface.MONOSPACE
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
            setOnClickListener { onClick() }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
