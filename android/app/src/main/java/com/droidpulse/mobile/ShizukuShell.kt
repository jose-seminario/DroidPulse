package com.droidpulse.mobile

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class ShellResult(
    val ok: Boolean,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val bestMessage: String
        get() = when {
            stdout.isNotBlank() -> stdout
            stderr.isNotBlank() -> stderr
            else -> "Código de salida $exitCode"
        }
}

enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY,
}

class ShizukuShell(private val context: Context) {

    @Volatile
    private var service: IShellService? = null

    @Volatile
    private var connection: ServiceConnection? = null

    @Volatile
    var lastBindError: String? = null
        private set

    private val bindLock = Any()

    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShellService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    fun isShizukuInstalled(): Boolean {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun shizukuInfoSummary(): String {
        val installed = isShizukuInstalled()
        val versionName = try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0).versionName ?: "?"
        } catch (_: Throwable) {
            "no instalada"
        }
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        val apiVer = try {
            if (alive) Shizuku.getVersion().toString() else "n/a"
        } catch (_: Throwable) {
            "?"
        }
        val perm = try {
            if (alive && !Shizuku.isPreV11()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) "granted" else "denied"
            } else {
                "n/a"
            }
        } catch (_: Throwable) {
            "?"
        }
        return "installed=$installed appVer=$versionName binderAlive=$alive api=$apiVer perm=$perm"
    }

    fun status(): ShizukuStatus {
        val result = try {
            if (!Shizuku.pingBinder()) {
                if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            } else if (Shizuku.isPreV11()) {
                ShizukuStatus.PERMISSION_REQUIRED
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.READY
            } else {
                ShizukuStatus.PERMISSION_REQUIRED
            }
        } catch (t: Throwable) {
            DiagnosticsLog.recordError("shizuku.status", "${t.javaClass.simpleName}: ${t.message}")
            if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        DiagnosticsLog.lastShizukuStatus = "${result.name} (${shizukuInfoSummary()})"
        return result
    }

    /** Returns null on success, or a user-facing error message if request failed. */
    fun requestPermission(requestCode: Int): String? {
        return try {
            if (!Shizuku.pingBinder()) {
                return "Shizuku aún no está iniciado. Ábrelo y pulsa Iniciar."
            }
            if (Shizuku.isPreV11()) {
                return "Tu versión de Shizuku es muy antigua. Actualízala en Play Store."
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                return null
            }
            DiagnosticsLog.crumb("shizuku.requestPermission")
            Shizuku.requestPermission(requestCode)
            null
        } catch (t: Throwable) {
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "error solicitando permiso"}"
            DiagnosticsLog.recordError("shizuku.requestPermission", msg)
            "No se pudo pedir permiso a Shizuku ($msg). Abre Shizuku y autoriza DroidPulse manualmente."
        }
    }

    private fun isServiceAlive(): Boolean {
        val s = service ?: return false
        return try {
            s.asBinder().isBinderAlive
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Binds to Shizuku's UserService with a generous timeout (10s) and 1 clean retry
     * to handle slow Tecno/HiOS/Infinix/MediaTek cold starts and aggressive battery managers.
     */
    fun ensureBound(timeoutSeconds: Long = 10, maxAttempts: Int = 2): Boolean {
        if (isServiceAlive()) return true
        val st = status()
        if (st != ShizukuStatus.READY) {
            lastBindError = "Estado Shizuku no listo: ${st.name}"
            DiagnosticsLog.recordBindError(lastBindError)
            return false
        }

        synchronized(bindLock) {
            if (isServiceAlive()) return true

            for (attempt in 1..maxAttempts) {
                if (attempt > 1) {
                    DiagnosticsLog.crumb("shizuku.bind.retry", "intento $attempt/$maxAttempts")
                    safeUnbindLocked()
                    try {
                        Thread.sleep(450)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return false
                    }
                }

                val ok = attemptSingleBindLocked(timeoutSeconds, attempt)
                if (ok && isServiceAlive()) {
                    lastBindError = null
                    DiagnosticsLog.recordBindError(null)
                    DiagnosticsLog.crumb("shizuku.bind.ok", "intento=$attempt")
                    return true
                }
            }
            return false
        }
    }

    private fun attemptSingleBindLocked(timeoutSeconds: Long, attempt: Int): Boolean {
        val latch = CountDownLatch(1)
        var callbackError: String? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (connection !== this) {
                    latch.countDown()
                    return
                }
                try {
                    if (binder != null && binder.isBinderAlive) {
                        service = IShellService.Stub.asInterface(binder)
                        if (service == null) {
                            callbackError = "IShellService.Stub.asInterface devolvió null"
                        }
                    } else {
                        service = null
                        callbackError = "Binder conectado pero nulo o muerto"
                    }
                } catch (t: Throwable) {
                    service = null
                    callbackError = "${t.javaClass.simpleName}: ${t.message}"
                } finally {
                    latch.countDown()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (connection !== this) return
                DiagnosticsLog.crumb("shizuku.serviceDisconnected")
                service = null
            }

            override fun onBindingDied(name: ComponentName?) {
                if (connection !== this) {
                    latch.countDown()
                    return
                }
                DiagnosticsLog.crumb("shizuku.bindingDied")
                service = null
                callbackError = "Binding muerto (el sistema cerró el proceso auxiliar)"
                latch.countDown()
            }

            override fun onNullBinding(name: ComponentName?) {
                if (connection !== this) {
                    latch.countDown()
                    return
                }
                DiagnosticsLog.crumb("shizuku.nullBinding")
                service = null
                callbackError = "NullBinding (el fabricante bloqueó el servicio auxiliar)"
                latch.countDown()
            }
        }
        connection = conn

        return try {
            DiagnosticsLog.crumb("shizuku.bind.start", "intento=$attempt timeout=${timeoutSeconds}s")
            Shizuku.bindUserService(serviceArgs, conn)
            val completed = latch.await(timeoutSeconds, TimeUnit.SECONDS)
            if (!completed) {
                lastBindError = "TIMEOUT (${timeoutSeconds}s) esperando servicio Shizuku (posible bloqueo de batería HiOS/XOS/MIUI)"
                DiagnosticsLog.recordBindError(lastBindError)
                false
            } else if (service == null) {
                lastBindError = callbackError ?: "Servicio Shizuku no entregó interfaz válida"
                DiagnosticsLog.recordBindError(lastBindError)
                false
            } else {
                true
            }
        } catch (t: Throwable) {
            service = null
            lastBindError = "${t.javaClass.simpleName}: ${t.message ?: "fallo en bindUserService"}"
            DiagnosticsLog.recordBindError(lastBindError)
            false
        }
    }

    private fun safeUnbindLocked() {
        val conn = connection
        connection = null
        service = null
        if (conn != null) {
            try {
                Shizuku.unbindUserService(serviceArgs, conn, true)
            } catch (_: Throwable) {
            }
        }
    }

    fun unbind() {
        synchronized(bindLock) {
            safeUnbindLocked()
        }
    }

    fun exec(vararg args: String): ShellResult {
        if (!ensureBound()) {
            val detail = lastBindError?.let { " ($it)" }.orEmpty()
            return ShellResult(false, -1, "", "Shizuku no está conectado o fue bloqueado por el sistema$detail.")
        }
        return try {
            val s = service ?: return ShellResult(false, -1, "", "Servicio Shizuku desconectado.")
            val raw = s.exec(arrayOf(*args))
            parseResult(raw)
        } catch (t: Throwable) {
            service = null
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "Error de conexión con Shizuku."}"
            DiagnosticsLog.recordError("shizuku.exec", "${args.take(3).joinToString(" ")} -> $msg")
            ShellResult(false, -1, "", msg)
        }
    }

    fun execShell(shellCmd: String): ShellResult {
        if (!ensureBound()) {
            val detail = lastBindError?.let { " ($it)" }.orEmpty()
            return ShellResult(false, -1, "", "Shizuku no está conectado o fue bloqueado por el sistema$detail.")
        }
        return try {
            val s = service ?: return ShellResult(false, -1, "", "Servicio Shizuku desconectado.")
            val raw = s.execShell(shellCmd)
            parseResult(raw)
        } catch (t: Throwable) {
            service = null
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "Error de conexión con Shizuku."}"
            DiagnosticsLog.recordError("shizuku.execShell", msg)
            ShellResult(false, -1, "", msg)
        }
    }

    private fun parseResult(raw: String?): ShellResult {
        if (raw.isNullOrBlank()) {
            return ShellResult(false, -1, "", "Respuesta vacía del servicio.")
        }
        return try {
            val obj = JSONObject(raw)
            ShellResult(
                ok = obj.optBoolean("ok", false),
                exitCode = obj.optInt("exitCode", -1),
                stdout = obj.optString("stdout", ""),
                stderr = obj.optString("stderr", ""),
            )
        } catch (t: Throwable) {
            ShellResult(false, -1, "", "Respuesta inválida: ${t.message}")
        }
    }
}
