package com.shahadat.batterypulse

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One long-lived shell (root via `su` when it is granted, a plain `sh` otherwise).
 * Commands run one at a time on a single worker thread, so the 3-second live poll
 * does not spawn a new `su` process every time.
 */
class ShellSession(private val dataDir: String, private val scriptDir: String) {

    /** pending = not tried yet, root = su works, user = plain sh only, none = nothing works */
    @Volatile
    var mode: String = "pending"
        private set

    /** su is only tried after the user asks for it (Retry root), so a rootless launch never waits on a root prompt. */
    @Volatile
    var rootEnabled: Boolean = false

    private var proc: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bp-shell").apply { isDaemon = true }
    }
    private val timer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "bp-shell-timer").apply { isDaemon = true }
    }

    /** Runs [cmd] in the background and hands its stdout to [done] (empty string on failure). */
    fun submit(cmd: String, done: (String) -> Unit) {
        worker.execute { done(runCmd(cmd)) }
    }

    /** Starts the sampler if it is not running. [restart] kills a running one first. */
    fun ensureCollector(restart: Boolean = false) {
        submit(collectorCmd(restart)) { }
    }

    /** Opens the shell if needed and returns the mode: root, user (no root) or none. */
    fun resolveMode(): String = try {
        worker.submit(Callable<String> { ensureOpen(); mode }).get(130, TimeUnit.SECONDS)
    } catch (e: Exception) {
        mode
    }

    /** Forget the current shell and try `su` again (after the user granted root). */
    fun retryRootBlocking() {
        try {
            worker.submit(Callable<String> {
                closeProc()
                mode = "pending"
                rootEnabled = true
                if (ensureOpen()) runCmd(collectorCmd(true))
                if (mode != "root") rootEnabled = false
                mode
            }).get(130, TimeUnit.SECONDS)
        } catch (ignored: Exception) {
        }
    }

    private fun collectorCmd(restart: Boolean): String =
        "sh '$scriptDir/ensure_collector.sh'" + if (restart) " restart" else ""

    private fun runCmd(cmd: String): String {
        if (!ensureOpen()) return ""
        return exchange("( $cmd\n) 2>/dev/null </dev/null", 45)
    }

    private fun ensureOpen(): Boolean {
        proc?.let { if (it.isAlive) return true }
        closeProc()
        if (rootEnabled && tryOpen("su")) {
            mode = "root"
            return true
        }
        // No root: the built-in Android APIs do the work, no shell needed.
        mode = "user"
        return false
    }

    private fun tryOpen(bin: String): Boolean {
        return try {
            val p = ProcessBuilder(bin).start()
            // Drain stderr so the shell can never block on a full pipe.
            Thread {
                try {
                    p.errorStream.use { s ->
                        val buf = ByteArray(512)
                        while (s.read(buf) >= 0) {
                            // discard
                        }
                    }
                } catch (ignored: IOException) {
                }
            }.apply { isDaemon = true }.start()
            proc = p
            writer = BufferedWriter(OutputStreamWriter(p.outputStream))
            reader = BufferedReader(InputStreamReader(p.inputStream))
            // su may sit here until the user answers the root prompt, hence the long timeout.
            val out = exchange(
                "export BP_DIR='$dataDir' BP_SCRIPTS='$scriptDir'; mkdir -p \"\$BP_DIR\"; id -u",
                120
            )
            val ok = if (bin == "su") out.trim() == "0" else proc != null
            if (!ok) closeProc()
            ok
        } catch (e: Exception) {
            closeProc()
            false
        }
    }

    /** Sends [script], then reads stdout until our end marker shows up. */
    private fun exchange(script: String, timeoutSec: Long): String {
        val p = proc ?: return ""
        val w = writer ?: return ""
        val r = reader ?: return ""
        val mark = "__BP_END_" + System.nanoTime() + "__"
        val kill = timer.schedule(Runnable { p.destroyForcibly() }, timeoutSec, TimeUnit.SECONDS)
        val sb = StringBuilder()
        try {
            w.write(script)
            w.write("\n")
            w.write("printf '\\n%s\\n' $mark\n")
            w.flush()
            while (true) {
                val line = r.readLine()
                if (line == null) {
                    closeProc()
                    break
                }
                if (line == mark) break
                sb.append(line).append('\n')
            }
        } catch (e: IOException) {
            closeProc()
        } finally {
            kill.cancel(false)
        }
        return sb.toString()
    }

    private fun closeProc() {
        try {
            proc?.destroyForcibly()
        } catch (ignored: Exception) {
        }
        proc = null
        writer = null
        reader = null
    }
}
