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
 * drains stdout/stderr without pipe deadlocks, and caps output safely below
 * Android's 1 MB Binder IPC transaction limit.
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
        return try {
            val process = ProcessBuilder(*cmd).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            var stdoutTruncated = false
            var stderrTruncated = false

            val outThread = Thread {
                try {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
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
                    BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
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
            val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                try {
                    process.destroyForcibly()
                } catch (_: Throwable) {
                }
                outThread.join(1000)
                errThread.join(1000)
                return errorJson("Tiempo de espera agotado (${COMMAND_TIMEOUT_SECONDS}s) ejecutando comando.")
            }
            val exitCode = process.exitValue()
            outThread.join(3000)
            errThread.join(3000)

            val finalOut = if (stdoutTruncated) {
                capOutput(stdoutBuf.toString()) + "\n[truncado]"
            } else {
                capOutput(stdoutBuf.toString())
            }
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
        } catch (t: Throwable) {
            errorJson(t.message ?: "Error ejecutando comando")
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
        const val COMMAND_TIMEOUT_SECONDS = 12L
        const val MAX_OUTPUT_CHARS = 220_000
        const val MAX_ERR_CHARS = 24_000

        fun capOutput(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.length <= MAX_OUTPUT_CHARS) {
                trimmed
            } else {
                trimmed.substring(0, MAX_OUTPUT_CHARS) + "\n[truncado]"
            }
        }
    }
}
