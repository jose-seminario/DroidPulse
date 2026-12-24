package com.droidpulse.mobile

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged ADB shell process (uid=2000).
 * Executes only commands validated by the app's Safety layer.
 */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(cmd: Array<String>): String {
        return runProcess(cmd)
    }

    override fun execShell(shellCmd: String): String {
        return runProcess(arrayOf("sh", "-c", shellCmd))
    }

    private fun runProcess(cmd: Array<String>): String {
        return try {
            val process = ProcessBuilder(*cmd).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()

            val outThread = Thread {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stdoutBuf.isNotEmpty()) stdoutBuf.append('\n')
                        stdoutBuf.append(line)
                    }
                }
            }
            val errThread = Thread {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        if (stderrBuf.isNotEmpty()) stderrBuf.append('\n')
                        stderrBuf.append(line)
                    }
                }
            }
            outThread.start()
            errThread.start()
            val exitCode = process.waitFor()
            outThread.join()
            errThread.join()

            JSONObject().apply {
                put("ok", exitCode == 0)
                put("exitCode", exitCode)
                put("stdout", stdoutBuf.toString().trim())
                put("stderr", stderrBuf.toString().trim())
            }.toString()
        } catch (e: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("exitCode", -1)
                put("stdout", "")
                put("stderr", e.message ?: "Error ejecutando comando")
            }.toString()
        }
    }
}
