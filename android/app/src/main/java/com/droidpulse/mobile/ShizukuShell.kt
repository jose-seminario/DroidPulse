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

    private var connection: ServiceConnection? = null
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

    fun status(): ShizukuStatus {
        return try {
            if (!Shizuku.pingBinder()) {
                return if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            }
            if (Shizuku.isPreV11()) {
                return ShizukuStatus.PERMISSION_REQUIRED
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.READY
            } else {
                ShizukuStatus.PERMISSION_REQUIRED
            }
        } catch (_: Throwable) {
            if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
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
            Shizuku.requestPermission(requestCode)
            null
        } catch (t: Throwable) {
            "No se pudo pedir permiso a Shizuku: ${t.message ?: "abre Shizuku y autoriza DroidPulse manualmente"}"
        }
    }

    fun ensureBound(timeoutSeconds: Long = 8): Boolean {
        service?.let {
            try {
                if (it.asBinder().isBinderAlive) return true
            } catch (_: Throwable) {
            }
        }
        if (status() != ShizukuStatus.READY) return false

        synchronized(bindLock) {
            service?.let {
                try {
                    if (it.asBinder().isBinderAlive) return true
                } catch (_: Throwable) {
                }
            }
            val latch = CountDownLatch(1)
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    service = try {
                        if (binder != null && binder.isBinderAlive) {
                            IShellService.Stub.asInterface(binder)
                        } else {
                            null
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    latch.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    service = null
                }
            }
            connection = conn
            return try {
                Shizuku.bindUserService(serviceArgs, conn)
                latch.await(timeoutSeconds, TimeUnit.SECONDS) && service != null
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun unbind() {
        try {
            connection?.let { Shizuku.unbindUserService(serviceArgs, it, true) }
        } catch (_: Throwable) {
        }
        service = null
        connection = null
    }

    fun exec(vararg args: String): ShellResult {
        if (!ensureBound()) {
            return ShellResult(false, -1, "", "Shizuku no está conectado o no tiene permiso.")
        }
        return try {
            val s = service ?: return ShellResult(false, -1, "", "Servicio Shizuku desconectado.")
            val raw = s.exec(arrayOf(*args))
            parseResult(raw)
        } catch (t: Throwable) {
            service = null
            ShellResult(false, -1, "", t.message ?: "Error de conexión con Shizuku.")
        }
    }

    fun execShell(shellCmd: String): ShellResult {
        if (!ensureBound()) {
            return ShellResult(false, -1, "", "Shizuku no está conectado o no tiene permiso.")
        }
        return try {
            val s = service ?: return ShellResult(false, -1, "", "Servicio Shizuku desconectado.")
            val raw = s.execShell(shellCmd)
            parseResult(raw)
        } catch (t: Throwable) {
            service = null
            ShellResult(false, -1, "", t.message ?: "Error de conexión con Shizuku.")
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
            ShellResult(false, -1, "", t.message ?: "Respuesta inválida")
        }
    }
}
