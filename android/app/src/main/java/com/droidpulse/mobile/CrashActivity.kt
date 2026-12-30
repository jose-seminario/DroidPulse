package com.droidpulse.mobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Isolated (:crash process) error screen.
 * Has ZERO dependency on Shizuku or OptimizerEngine so it can always render
 * the real reason why DroidPulse closed or failed to open.
 */
class CrashActivity : Activity() {

    private val cBg = Color.parseColor("#0A0C10")
    private val cSurface = Color.parseColor("#11151C")
    private val cDark = Color.parseColor("#0B0E13")
    private val cBorder = Color.parseColor("#222834")
    private val cEmerald = Color.parseColor("#10B981")
    private val cAmber = Color.parseColor("#F59E0B")
    private val cRose = Color.parseColor("#EF4444")
    private val cSky = Color.parseColor("#38BDF8")
    private val cText = Color.parseColor("#E6EDF3")
    private val cMuted = Color.parseColor("#94A3B8")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "DroidPulse no pudo iniciar"
        val reason = intent?.getStringExtra(EXTRA_REASON)
            ?: "Ocurrió un cierre inesperado en tu dispositivo. Envíanos este reporte para corregirlo."
        val report = intent?.getStringExtra(EXTRA_REPORT)
            ?: DiagnosticsLog.readAndClearCrashReport(this)
            ?: DiagnosticsLog.buildReport(this, title, reason)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            setPadding(dp(16), dp(18), dp(16), dp(18))
            setOnApplyWindowInsetsListener { v, insets ->
                val top = insets.systemWindowInsetTop
                val bottom = insets.systemWindowInsetBottom
                v.setPadding(dp(16), top + dp(16), dp(16), bottom + dp(16))
                insets
            }
        }

        val headerCard = card(cRose).apply {
            addView(label("DroidPulse — Reporte automático", cRose, 12f, true))
            addView(label(title, Color.WHITE, 18f, true).apply {
                setPadding(0, dp(4), 0, dp(6))
            })
            addView(label(reason, cText, 13f, false))
        }
        root.addView(headerCard)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        actionRow.addView(button("Enviar error", cEmerald, cBg) {
            shareReport(report)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) }
        })
        actionRow.addView(button("Copiar reporte", cDark, cSky, cSky) {
            copyReport(report)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        })
        root.addView(actionRow)

        val recoveryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        recoveryRow.addView(button("Abrir en modo seguro", cAmber, cBg) {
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
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(6) }
        })
        recoveryRow.addView(button("Ajustes batería", cDark, cText, cBorder) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Throwable) {
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        })
        root.addView(recoveryRow)

        val tipCard = card(cBorder).apply {
            addView(label("Detalle técnico (puedes enviarlo por WhatsApp o soporte):", cMuted, 11.5f, true).apply {
                setPadding(0, 0, 0, dp(6))
            })
            addView(TextView(this@CrashActivity).apply {
                text = report
                setTextColor(cText)
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
            })
        }
        root.addView(tipCard)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(cBg)
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
    }

    private fun shareReport(report: String) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Error DroidPulse v${BuildConfig.VERSION_NAME}")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            startActivity(Intent.createChooser(send, "Enviar reporte de error"))
        } catch (_: Throwable) {
            copyReport(report)
        }
    }

    private fun copyReport(report: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DroidPulse Reporte", report))
            Toast.makeText(this, "Reporte copiado. Pégalo y envíaselo a soporte.", Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
            Toast.makeText(this, "No se pudo copiar automáticamente.", Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun box(fill: Int, stroke: Int, radius: Int = 8): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }
    }

    private fun card(border: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(cSurface, border, 10)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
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

    private fun button(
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
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = box(bgColor, strokeColor, 8)
            setOnClickListener { onClick() }
        }
    }

    companion object {
        const val EXTRA_TITLE = "extra_crash_title"
        const val EXTRA_REASON = "extra_crash_reason"
        const val EXTRA_REPORT = "extra_crash_report"
    }
}
