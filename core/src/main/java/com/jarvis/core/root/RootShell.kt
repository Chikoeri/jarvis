package com.jarvis.core.root

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Root escalation (spec 9.2). Every command runs through `su -c`, returns stdout, stderr and the
 * exit code, and is logged locally with its exit code. Availability is probed once per session and
 * cached; when root is unavailable the result says so and nothing pretends to have worked.
 */
class RootShell(private val logFile: File? = null) {

    data class Result(val stdout: String, val stderr: String, val exitCode: Int, val timedOut: Boolean = false) {
        val ok: Boolean get() = exitCode == 0 && !timedOut
    }

    @Volatile private var available: Boolean? = null

    /** Called at session start: forget the cached probe so the next [probe] runs once for this session. */
    fun resetSession() {
        available = null
    }

    /** Probes root once and caches the answer for the session. */
    suspend fun probe(): Boolean {
        available?.let { return it }
        val r = exec("id -u", 5_000)
        val ok = r.exitCode == 0 && r.stdout.trim() == "0"
        available = ok
        return ok
    }

    val isAvailable: Boolean? get() = available

    /** Runs [command] as root via `su -c`. */
    suspend fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Result {
        if (!probe()) {
            val r = Result("", "root unavailable: su is missing or access was denied", -1)
            log(command, r)
            return r
        }
        return exec(command, timeoutMs)
    }

    private suspend fun exec(command: String, timeoutMs: Long): Result = withContext(Dispatchers.IO) {
        val result = try {
            val process = ProcessBuilder(SU_BINARY, SU_FLAG, command).start()
            val out = StringBuilder()
            val err = StringBuilder()
            val tOut = Thread { process.inputStream.bufferedReader().use { r -> r.forEachLine { out.appendLine(it) } } }
            val tErr = Thread { process.errorStream.bufferedReader().use { r -> r.forEachLine { err.appendLine(it) } } }
            tOut.start(); tErr.start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) process.destroyForcibly()
            tOut.join(1_000); tErr.join(1_000)
            Result(out.toString().trimEnd(), err.toString().trimEnd(), if (finished) process.exitValue() else -1, !finished)
        } catch (e: Exception) {
            Result("", "cannot start su: ${e.message}", -1)
        }
        log(command, result)
        result
    }

    private fun log(command: String, r: Result) {
        val line = "$SU_COMMAND ${command.take(300)} -> exit ${r.exitCode}" + (if (r.timedOut) " (timeout)" else "")
        Log.i(TAG, line)
        logFile?.let { f ->
            runCatching { f.appendText("${System.currentTimeMillis()} $line\n") }
        }
    }

    companion object {
        private const val TAG = "RootShell"
        const val SU_BINARY = "su"
        const val SU_FLAG = "-c"
        /** Every root command is executed as: su -c <command> */
        const val SU_COMMAND = "su -c"
        const val DEFAULT_TIMEOUT_MS = 30_000L

        /** Single-quotes a value for the shell. */
        fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    }
}
