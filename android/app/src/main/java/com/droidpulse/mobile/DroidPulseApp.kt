package com.droidpulse.mobile

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Process
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Custom Application entry point installed before any Activity or Shizuku callback.
 * Captures startup crashes (including HiOS/XOS/MIUI provider or theme errors) and
 * immediately opens CrashActivity in an isolated :crash process.
 * Guards against crash loops inside the :crash process itself.
 */
class DroidPulseApp : Application() {

    private val handlingCrash = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        if (isCrashProcess()) {
            // Do NOT overwrite diagnostic logs or re-install the :crash launcher inside :crash.
            return
        }
        DiagnosticsLog.init(this)
        installGlobalCrashHandler()
        DiagnosticsLog.crumb("app.onCreate.done")
    }

    private fun isCrashProcess(): Boolean {
        return try {
            val procName = if (Build.VERSION.SDK_INT >= 28) {
                getProcessName().orEmpty()
            } else {
                File("/proc/self/cmdline").readText(Charsets.UTF_8).trim('\u0000', ' ', '\n')
            }
            procName.endsWith(":crash")
        } catch (_: Throwable) {
            false
        }
    }

    private fun installGlobalCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (!handlingCrash.compareAndSet(false, true)) {
                previous?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            try {
                val oem = Diagnostics.detectOem()
                val rawSummary = "${throwable.javaClass.name}: ${throwable.message.orEmpty()}"
                val (friendlyTitle, friendlyReason) = Diagnostics.classifyCrashReason(rawSummary, oem)
                val report = DiagnosticsLog.buildReport(
                    context = this,
                    title = friendlyTitle,
                    reason = friendlyReason,
                    throwable = throwable,
                    extraDetail = "Hilo: ${thread.name}",
                )
                DiagnosticsLog.saveCrashReport(this, report)

                val intent = Intent(this, CrashActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                    putExtra(CrashActivity.EXTRA_TITLE, friendlyTitle)
                    putExtra(CrashActivity.EXTRA_REASON, friendlyReason)
                    // Pass a safe slice via Binder; full report is always saved on disk too.
                    putExtra(CrashActivity.EXTRA_REPORT, report.take(6500))
                }
                startActivity(intent)
                Thread.sleep(350)
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }
}
