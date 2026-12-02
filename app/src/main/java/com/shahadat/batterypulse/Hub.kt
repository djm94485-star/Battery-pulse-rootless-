package com.shahadat.batterypulse

import android.content.Context
import java.io.File
import java.util.concurrent.Executors

/** Process-wide singletons: where the data lives, and the one shared shell. */
object Hub {
    lateinit var dataDir: String
        private set
    lateinit var scriptDir: String
        private set
    lateinit var shell: ShellSession
        private set

    lateinit var sampler: NativeSampler
        private set

    private var ready = false
    private var ctxPrefs: android.content.SharedPreferences? = null

    private val bg = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bp-hub").apply { isDaemon = true }
    }

    private val scripts = listOf("collector.sh", "overnight.sh", "ensure_collector.sh")

    @Synchronized
    fun init(context: Context) {
        if (ready) return
        val app = context.applicationContext
        ctxPrefs = app.getSharedPreferences("bp", Context.MODE_PRIVATE)
        val data = File(app.filesDir, "batterypulse").apply { mkdirs() }
        val dir = File(app.filesDir, "scripts").apply { mkdirs() }

        // Copy the shell scripts out of the APK. Write to a temp file and rename, so a
        // sampler that is already running never has its script rewritten under it.
        for (name in scripts) {
            val tmp = File(dir, "$name.new")
            app.assets.open("scripts/$name").use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            tmp.setReadable(true, false)
            tmp.renameTo(File(dir, name))
        }

        dataDir = data.absolutePath
        scriptDir = dir.absolutePath
        shell = ShellSession(dataDir, scriptDir)
        shell.rootEnabled = app.getSharedPreferences("bp", Context.MODE_PRIVATE).getBoolean("root", false)
        sampler = NativeSampler(app)
        ready = true
    }

    /** Root phones: the shell sampler. Everyone else: the built-in sampler. */
    fun ensureRecording() {
        bg.execute { recordingTick() }
    }

    fun retryRoot() {
        bg.execute {
            shell.retryRootBlocking()
            sampler.stop()
            ctxPrefs?.edit()?.putBoolean("root", shell.mode == "root")?.apply()
            recordingTick()
        }
    }

    private fun recordingTick() {
        if (shell.resolveMode() == "root") {
            sampler.stop()
            shell.ensureCollector()
        } else {
            sampler.start()
        }
    }
}
