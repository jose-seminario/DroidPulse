package com.droidpulse.mobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Isolated (:crash process) error screen styled in warm alabaster + wine red.
 * Has ZERO dependency on Shizuku or OptimizerEngine so it can always render
 * the real reason why DroidPulse closed or failed to open.
 */
class CrashActivity : Activity() {

    private val cBg = Color.parseColor("#F7F3F4")
    private val cSurface = Color.parseColor("#FFFFFF")
    private val cSoft = Color.parseColor("#F1EAEC")
    private val cBorder = Color.parseColor("#E9DFE2")
    private val cWine = Color.parseColor("#7C1D35")
    private val cWineLight = Color.parseColor("#A42848")
    private val cWineDark = Color.parseColor("#541122")
    private val cWineSoft = Color.parseColor("#F8E9ED")
    private val cObsidian = Color.parseColor("#231418")
    private val cDanger = Color.parseColor("#B91C1C")
    private val cText = Color.parseColor("#1E1316")
    private val cMuted = Color.parseColor("#6E5A60")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Algo impidió abrir la app"
        val reason = intent?.getStringExtra(EXTRA_REASON)
            ?: "Guardamos el detalle de lo que pasó para poder ayudarte rápido."
        val report = DiagnosticsLog.readAndClearCrashReport(this)
            ?: intent?.getStringExtra(EXTRA_REPORT)
            ?: DiagnosticsLog.buildReport(this, title, reason)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(18), dp(20), dp(18), dp(22))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                val left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                val right = insets.systemWindowInsetRight
                v.setPadding(left + dp(18), top + dp(18), right + dp(18), bottom + dp(18))
                insets
            }
        }

        // Wine gradient hero card matching the main app style
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(cWineLight, cWineDark)
            ).apply { cornerRadius = dp(22).toFloat() }
            setPadding(dp(18), dp(18), dp(18), dp(18))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }

            addView(label("DroidPulse • Aviso automático", Color.parseColor("#F6D7DF"), 12f, true))
            addView(label(title, Color.WHITE, 20f, true).apply {
                setPadding(0, dp(6), 0, dp(6))
            })
            addView(label(reason, Color.parseColor("#FCECEF"), 13f, false))

            val innerBar = LinearLayout(this@CrashActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg(cObsidian, cObsidian, 16)
                setPadding(dp(14), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }

                addView(label("Envíanos esto y lo arreglamos", Color.WHITE, 12.5f, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(pillButton("Enviar", Color.WHITE, cWine) {
                    shareReport(report)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36))
                    setPadding(dp(16), 0, dp(16), 0)
                })
            }
            addView(innerBar)
        }
        root.addView(hero)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        actionRow.addView(pillButton("Copiar detalle", cWine, Color.WHITE) {
            copyReport(report)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(8) }
        })
        actionRow.addView(pillButton("Abrir tranquilo", cSurface, cText, cBorder) {
            val restart = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtra(MainActivity.EXTRA_SAFE_MODE, true)
            }
            try {
                startActivity(restart)
                finish()
            } catch (_: Throwable) {
                Toast.makeText(this, "No se pudo reiniciar la app.", Toast.LENGTH_LONG).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
        })
        root.addView(actionRow)

        root.addView(pillButton("Revisar ahorro de batería", cWineSoft, cWine) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Throwable) {
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(14) }
        })

        val detailCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(cSurface, cBorder, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(2).toFloat()

            addView(label("Resumen para soporte", cDanger, 13f, true).apply {
                setPadding(0, 0, 0, dp(8))
            })
            val codeBox = LinearLayout(this@CrashActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = pillBg(cSoft, cBorder, 14)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                addView(TextView(this@CrashActivity).apply {
                    text = report
                    setTextColor(cText)
                    textSize = 10.5f
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                })
            }
            addView(codeBox)
        }
        root.addView(detailCard)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(cBg)
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
        applyLightSystemBars()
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

    private fun shareReport(report: String) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Aviso DroidPulse v${BuildConfig.VERSION_NAME}")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            startActivity(Intent.createChooser(send, "Enviar detalle"))
        } catch (_: Throwable) {
            copyReport(report)
        }
    }

    private fun copyReport(report: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DroidPulse Reporte", report))
            Toast.makeText(this, "Copiado. Ya puedes pegarlo y enviarlo.", Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
            Toast.makeText(this, "No se pudo copiar automáticamente.", Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun pillBg(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radiusDp).toFloat()
            setStroke(dp(1), stroke)
        }
    }

    private fun label(text: String, color: Int, sizeSp: Float, bold: Boolean): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = sizeSp
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(2).toFloat(), 1f)
        }
    }

    private fun pillButton(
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
            background = pillBg(bgColor, strokeColor, 24)
            setOnClickListener { onClick() }
        }
    }

    companion object {
        const val EXTRA_TITLE = "extra_crash_title"
        const val EXTRA_REASON = "extra_crash_reason"
        const val EXTRA_REPORT = "extra_crash_report"
    }
}
