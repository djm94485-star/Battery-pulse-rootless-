package com.shahadat.batterypulse

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import java.io.File
import kotlin.math.abs

/**
 * Rootless replacement for collector.sh: every 15 s appends one line to history.csv
 *   ts,level,status,mV,mA(signed),tempC*10,screen,app
 * using BatteryManager, PowerManager and (if the user allowed it) UsageStatsManager.
 */
class NativeSampler(private val ctx: Context) {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var count = 0
    private var prevCc = 0L
    private var prevTs = 0L
    private var fg: String? = null
    private var lastQuery = 0L

    private val loop = object : Runnable {
        override fun run() {
            try {
                sample()
            } catch (ignored: Exception) {
            }
            handler?.postDelayed(this, 15_000L)
        }
    }

    @Synchronized
    fun start() {
        if (thread != null) return
        val t = HandlerThread("bp-sampler")
        t.start()
        thread = t
        handler = Handler(t.looper).also { it.post(loop) }
    }

    @Synchronized
    fun stop() {
        handler?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        handler = null
    }

    private fun sample() {
        val b = NativeStats.battery(ctx) ?: return
        val pct = NativeStats.percent(b)
        if (pct < 0) return
        val st = NativeStats.statusName(b.getIntExtra(BatteryManager.EXTRA_STATUS, 1))
        val mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val tc = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val raw: Long = NativeStats.sysfsLong("current_now") ?: bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val cc: Long = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val ts: Long = System.currentTimeMillis() / 1000

        // same rules as collector.sh: magnitude, microamps -> mA, negative while discharging
        var ma: Long
        if (raw != Long.MIN_VALUE && raw != 0L) {
            ma = abs(raw)
            if (ma > 10000) ma /= 1000
            if (st == "Discharging") ma = -ma
        } else if (cc > 0 && prevTs > 0 && ts > prevTs) {
            ma = (cc - prevCc) * 3600 / 1000 / (ts - prevTs)
        } else {
            ma = 0
        }
        if (cc > 0) {
            prevCc = cc
            prevTs = ts
        }
        NativeStats.lastMa = ma

        val pm = ctx.getSystemService(PowerManager::class.java)
        val screenOn = pm.isInteractive
        val pkg = if (screenOn) foreground() else "screen-off"

        val f = File(Hub.dataDir, "history.csv")
        f.appendText("$ts,$pct,$st,$mv,$ma,$tc,${if (screenOn) 1 else 0},$pkg\n")
        count++
        if (count >= 240) {
            count = 0
            val keep = f.readLines().takeLast(20000)
            f.writeText(keep.joinToString("\n") + "\n")
        }
    }

    /** Package that most recently came to the foreground (needs Usage access). */
    private fun foreground(): String {
        if (!NativeStats.hasUsageAccess(ctx)) return "system"
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val from = if (lastQuery == 0L) now - 3 * 3600_000L else lastQuery - 1000L
        val events = usm.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) fg = e.packageName
        }
        lastQuery = now
        return fg ?: "system"
    }
}
