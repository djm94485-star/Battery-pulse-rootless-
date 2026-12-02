package com.shahadat.batterypulse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Exposed to the page as `ksu`, the same name the KernelSU WebUI API used, so the
 * original WebUI code runs unchanged: ksu.spawn / ksu.exec / ksu.getPackagesInfo,
 * plus a few BatteryPulse extras (dataDir, scriptDir, rootState, retryRoot).
 * The WebView only ever loads the bundled page, never anything from the network.
 */
class JsBridge(private val context: Context, private val web: WebView) {

    @JavascriptInterface
    fun dataDir(): String = Hub.dataDir

    @JavascriptInterface
    fun scriptDir(): String = Hub.scriptDir

    @JavascriptInterface
    fun rootState(): String = Hub.shell.mode

    @JavascriptInterface
    fun retryRoot() {
        Hub.retryRoot()
    }

    @JavascriptInterface
    fun usageAccess(): Boolean = NativeStats.hasUsageAccess(context)

    @JavascriptInterface
    fun openUsageSettings() {
        web.post {
            try {
                val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + context.packageName))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
            } catch (e: Exception) {
                try {
                    val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(i)
                } catch (ignored: Exception) {
                }
            }
        }
    }

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bp-bridge").apply { isDaemon = true }
    }

    /** Root shell if we have root, built-in Android APIs otherwise. */
    private fun run(command: String, done: (String) -> Unit) {
        io.execute {
            if (Hub.shell.resolveMode() == "root") {
                Hub.shell.submit(command, done)
            } else {
                done(NativeStats.handle(context, command))
            }
        }
    }

    @JavascriptInterface
    fun spawn(command: String, args: String, options: String, callback: String) {
        run(command) { out ->
            deliver(
                "try{var c=window[${q(callback)}];if(c){c.stdout.emit('data',${q(out)});c.emit('exit',0)}}catch(e){}"
            )
        }
    }

    @JavascriptInterface
    fun exec(command: String, options: String, callback: String) {
        run(command) { out ->
            deliver(
                "try{var f=window[${q(callback)}];if(typeof f==='function')f(0,${q(out)},'')}catch(e){}"
            )
        }
    }

    @JavascriptInterface
    fun getPackagesInfo(json: String): String {
        val result = JSONArray()
        try {
            val pm = context.packageManager
            val names = JSONArray(json)
            for (i in 0 until names.length()) {
                val pkg = names.getString(i)
                try {
                    @Suppress("DEPRECATION")
                    val info = pm.getApplicationInfo(pkg, 0)
                    result.put(
                        JSONObject()
                            .put("packageName", pkg)
                            .put("appLabel", pm.getApplicationLabel(info).toString())
                    )
                } catch (ignored: Exception) {
                    // not installed (any more): the page falls back to the package name
                }
            }
        } catch (ignored: Exception) {
        }
        return result.toString()
    }

    private fun deliver(js: String) {
        try {
            web.post {
                try {
                    web.evaluateJavascript(js, null)
                } catch (ignored: Exception) {
                }
            }
        } catch (ignored: Exception) {
        }
    }

    private fun q(s: String): String =
        JSONObject.quote(s).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
}
