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
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun status(): ShizukuStatus {
        return try {
            if (!Shizuku.pingBinder()) {
                return if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.READY
            } else {
                ShizukuStatus.PERMISSION_REQUIRED
            }
        } catch (_: Exception) {
            if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
    }

    fun requestPermission(requestCode: Int) {
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(requestCode)
        }
    }

    fun ensureBound(timeoutSeconds: Long = 8): Boolean {
        service?.let {
            if (it.asBinder().isBinderAlive) return true
        }
        if (status() != ShizukuStatus.READY) return false

        val latch = CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = if (binder != null && binder.isBinderAlive) {
                    IShellService.Stub.asInterface(binder)
                } else {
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
        } catch (_: Exception) {
            false
        }
    }

    fun unbind() {
        try {
            connection?.let { Shizuku.unbindUserService(serviceArgs, it, true) }
        } catch (_: Exception) {
        }
        service = null
        connection = null
    }

    fun exec(vararg args: String): ShellResult {
        if (!ensureBound()) {
            return ShellResult(false, -1, "", "Shizuku no está conectado o no tiene permiso.")
        }
        return try {
            val raw = service!!.exec(arrayOf(*args))
            parseResult(raw)
        } catch (e: Exception) {
            service = null
            ShellResult(false, -1, "", e.message ?: "Error de conexión con Shizuku.")
        }
    }

    fun execShell(shellCmd: String): ShellResult {
        if (!ensureBound()) {
            return ShellResult(false, -1, "", "Shizuku no está conectado o no tiene permiso.")
        }
        return try {
            val raw = service!!.execShell(shellCmd)
            parseResult(raw)
        } catch (e: Exception) {
            service = null
            ShellResult(false, -1, "", e.message ?: "Error de conexión con Shizuku.")
        }
    }

    private fun parseResult(raw: String): ShellResult {
        val obj = JSONObject(raw)
        return ShellResult(
            ok = obj.optBoolean("ok", false),
            exitCode = obj.optInt("exitCode", -1),
            stdout = obj.optString("stdout", ""),
            stderr = obj.optString("stderr", ""),
        )
    }
}
