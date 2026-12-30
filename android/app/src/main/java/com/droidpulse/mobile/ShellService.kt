package com.droidpulse.mobile

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged ADB shell process (uid=2000).
 * Supports both Shizuku v12 no-arg and Shizuku v13 Context constructors,
 * reads UTF-8 safely without pipe deadlocks, adapts timeouts for slow eMMC
 * devices (Tecno/Infinix/MediaTek), and caps payloads safely below Binder's 1 MB limit.
 */
class ShellService() : IShellService.Stub() {

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(cmd: Array<String>?): String {
        if (cmd.isNullOrEmpty()) {
            return errorJson("Comando vacío")
        }
        return runProcess(cmd)
    }

    override fun execShell(shellCmd: String?): String {
        if (shellCmd.isNullOrBlank()) {
            return errorJson("Comando vacío")
        }
        return runProcess(arrayOf("sh", "-c", shellCmd))
    }

    private fun runProcess(cmd: Array<String>): String {
        var process: Process? = null
        return try {
            val timeoutSec = timeoutForCommand(cmd)
            val proc = ProcessBuilder(*cmd).start()
            process = proc
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            var stdoutTruncated = false
            var stderrTruncated = false

            val outThread = Thread {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val l = line ?: continue
                            if (stdoutBuf.length < MAX_OUTPUT_CHARS) {
                                if (stdoutBuf.isNotEmpty()) stdoutBuf.append('\n')
                                stdoutBuf.append(l)
                            } else {
                                stdoutTruncated = true
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            val errThread = Thread {
                try {
                    BufferedReader(InputStreamReader(proc.errorStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val l = line ?: continue
                            if (stderrBuf.length < MAX_ERR_CHARS) {
                                if (stderrBuf.isNotEmpty()) stderrBuf.append('\n')
                                stderrBuf.append(l)
                            } else {
                                stderrTruncated = true
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            outThread.start()
            errThread.start()

            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                try {
                    proc.destroyForcibly()
                } catch (_: Throwable) {
                }
                outThread.join(1000)
                errThread.join(1000)
                return errorJson("SHELL_TIMEOUT: Tiempo de espera agotado (${timeoutSec}s) ejecutando comando.")
            }
            val exitCode = proc.exitValue()
            outThread.join(3000)
            errThread.join(3000)

            val finalOut = formatFinalOutput(stdoutBuf.toString(), stdoutTruncated)
            val finalErr = if (stderrTruncated) {
                stderrBuf.toString().take(MAX_ERR_CHARS) + "\n[truncado]"
            } else {
                stderrBuf.toString().trim()
            }

            JSONObject().apply {
                put("ok", exitCode == 0)
                put("exitCode", exitCode)
                put("stdout", finalOut)
                put("stderr", finalErr)
            }.toString()
        } catch (oom: OutOfMemoryError) {
            try {
                process?.destroyForcibly()
            } catch (_: Throwable) {
            }
            errorJson("SHELL_OOM: Memoria insuficiente al leer salida del comando.")
        } catch (sec: SecurityException) {
            errorJson("SecurityException: ${sec.message ?: "Permiso denegado por el sistema"}")
        } catch (t: Throwable) {
            errorJson("${t.javaClass.simpleName}: ${t.message ?: "Error ejecutando comando"}")
        }
    }

    private fun errorJson(msg: String): String {
        return JSONObject().apply {
            put("ok", false)
            put("exitCode", -1)
            put("stdout", "")
            put("stderr", msg)
        }.toString()
    }

    companion object {
        const val COMMAND_TIMEOUT_SECONDS = 18L
        const val LONG_COMMAND_TIMEOUT_SECONDS = 35L
        const val MAX_OUTPUT_CHARS = 220_000
        const val MAX_ERR_CHARS = 24_000

        fun timeoutForCommand(cmd: Array<String>): Long {
            val joined = cmd.joinToString(" ").lowercase()
            return if (
                joined.contains("compile") ||
                joined.contains("bg-dexopt-job") ||
                joined.contains("fstrim") ||
                joined.contains("du -sk") ||
                joined.contains("ping") ||
                joined.contains("usagestats") ||
                joined.contains("trim-caches") ||
                joined.contains("dumpsys meminfo") ||
                joined.contains("pm list packages")
            ) {
                LONG_COMMAND_TIMEOUT_SECONDS
            } else {
                COMMAND_TIMEOUT_SECONDS
            }
        }

        fun capOutput(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.length <= MAX_OUTPUT_CHARS) {
                trimmed
            } else {
                trimmed.substring(0, MAX_OUTPUT_CHARS) + "\n[truncado]"
            }
        }

        fun formatFinalOutput(raw: String, streamTruncated: Boolean): String {
            val base = capOutput(raw)
            return if (streamTruncated && !base.endsWith("[truncado]")) {
                "$base\n[truncado]"
            } else {
                base
            }
        }
    }
}
