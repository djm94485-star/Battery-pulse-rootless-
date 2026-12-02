package com.shahadat.batterypulse

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import java.io.File
import kotlin.math.abs

/**
 * Rootless data source. Answers the same three commands the WebUI normally sends to the
 * root shell (live stats, history tail, overnight check) using normal Android APIs only,
 * and returns text in exactly the same format.
 */
object NativeStats {

    /** Last current (mA) the sampler measured; used when the live reading is unsupported. */
    @Volatile
    var lastMa: Long = 0

    fun handle(ctx: Context, cmd: String): String {
        return try {
            when {
                cmd.contains("capacity status voltage_now") -> live(ctx)
                cmd.contains("history.csv") -> {
                    val n = Regex("tail -n (\\d+)").find(cmd)?.groupValues?.get(1)?.toIntOrNull() ?: 6000
                    history(n)
                }
                cmd.contains("overnight.sh") -> {
                    val action = Regex("overnight\\.sh (start|report|clear)").find(cmd)?.groupValues?.get(1) ?: ""
                    overnight(ctx, action)
                }
                else -> ""
            }
        } catch (e: Exception) {
            ""
        }
    }

    /** Same files the root module reads. Many phones let normal apps read them; if not, null. */
    fun sysfs(name: String): String? {
        for (dir in listOf("battery", "bms")) {
            try {
                val f = File("/sys/class/power_supply/$dir/$name")
                if (f.canRead()) {
                    val t = f.readText().trim()
                    if (t.isNotEmpty()) return t
                }
            } catch (ignored: Exception) {
            }
        }
        return null
    }

    fun sysfsLong(name: String): Long? = sysfs(name)?.toLongOrNull()

    fun hasUsageAccess(ctx: Context): Boolean {
        return try {
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            val mode = ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                ctx.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    fun battery(ctx: Context): Intent? =
        ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    fun percent(b: Intent): Int {
        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return -1
        return level * 100 / scale
    }

    fun statusName(code: Int): String = when (code) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
        BatteryManager.BATTERY_STATUS_FULL -> "Full"
        else -> "Unknown"
    }

    private fun healthName(code: Int): String = when (code) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
        BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
        BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
        else -> "Unknown"
    }

    private fun live(ctx: Context): String {
        val b = battery(ctx) ?: return ""
        val pct = percent(b)
        if (pct < 0) return ""
        val status = statusName(b.getIntExtra(BatteryManager.EXTRA_STATUS, 1))
        val mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val plugged: Int = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val cur: Long = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val cc: Long = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)

        // current in microamps; fall back to the sampler's last value (mA -> uA) if unsupported
        val sysCur = sysfsLong("current_now")
        val curUa = if (sysCur != null && sysCur != 0L) abs(sysCur)
        else if (cur == Long.MIN_VALUE || cur == 0L) abs(lastMa) * 1000 else abs(cur)
        // estimated full capacity in uAh from the remaining charge counter
        val sysFull = sysfsLong("charge_full")
        val design = sysfsLong("charge_full_design")
        val full = if (sysFull != null && sysFull > 0) sysFull
        else if (cc > 0 && pct > 0) cc * 100 / pct else 0L

        var cycles = -1
        var health = healthName(b.getIntExtra(BatteryManager.EXTRA_HEALTH, 1))
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                cycles = b.getIntExtra("android.os.extra.CYCLE_COUNT", -1)
                val soh = bm.getIntProperty(10) // BATTERY_PROPERTY_STATE_OF_HEALTH
                if (soh in 1..100) health = "$soh%"
            } catch (ignored: Exception) {
            }
        }

        val sysCycles = sysfsLong("cycle_count")
        if (sysCycles != null && sysCycles > 0) cycles = sysCycles.toInt()

        val sb = StringBuilder()
        sb.append("capacity=").append(pct).append('\n')
        sb.append("status=").append(status).append('\n')
        sb.append("voltage_now=").append(mv.toLong() * 1000L).append('\n')
        sb.append("current_now=").append(curUa).append('\n')
        sb.append("temp=").append(temp).append('\n')
        sb.append("cycle_count=").append(if (cycles > 0) cycles.toString() else "").append('\n')
        sb.append("charge_full=").append(full).append('\n')
        sb.append("charge_full_design=").append(if (design != null && design > 0) design.toString() else "").append('\n')
        sb.append("health=").append(health).append('\n')
        sb.append("usb=").append(if (plugged and BatteryManager.BATTERY_PLUGGED_USB != 0) 1 else 0).append('\n')
        sb.append("ac=").append(if (plugged and BatteryManager.BATTERY_PLUGGED_AC != 0) 1 else 0).append('\n')
        sb.append("wireless=").append(if (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0) 1 else 0).append('\n')
        return sb.toString()
    }

    private fun history(n: Int): String {
        val f = File(Hub.dataDir, "history.csv")
        if (!f.exists()) return ""
        return f.readLines().takeLast(n).joinToString("\n")
    }

    /**
     * Overnight check without root. Deep sleep is measured from the gap between
     * elapsedRealtime (counts sleep) and uptime (does not), which needs no permission.
     * Kernel wakeup sources are root-only, so that list stays empty.
     */
    private fun overnight(ctx: Context, action: String): String {
        val dir = File(Hub.dataDir, "overnight").apply { mkdirs() }
        val base = File(dir, "base")
        val b = battery(ctx)
        val bat = if (b != null) maxOf(percent(b), 0) else 0
        val chg = statusName(b?.getIntExtra(BatteryManager.EXTRA_STATUS, 1) ?: 1).replace(' ', '_')
        val elapsed: Long = SystemClock.elapsedRealtime() / 1000
        val uptime: Long = SystemClock.uptimeMillis() / 1000

        if (action == "start") {
            base.writeText("bat=$bat\nchg=$chg\nelapsed=$elapsed\nuptime=$uptime\n")
            return "ok"
        }
        if (action == "clear") {
            base.delete()
            return "ok"
        }
        if (action != "report") return ""
        if (!base.exists()) return "nobase=1"

        val m = HashMap<String, String>()
        for (line in base.readLines()) {
            val i = line.indexOf('=')
            if (i > 0) m[line.substring(0, i)] = line.substring(i + 1)
        }
        val bBat = m["bat"] ?: "0"
        val bChg = m["chg"] ?: ""
        val bElapsed = m["elapsed"]?.toLongOrNull() ?: 0L
        val bUptime = m["uptime"]?.toLongOrNull() ?: 0L

        var window = elapsed - bElapsed
        var deep = -1L
        var rebooted = 0
        if (window < 0) {
            rebooted = 1
            window = 0
        } else if (window > 0) {
            val awake = uptime - bUptime
            deep = ((window - awake) * 100 / window).coerceIn(0L, 100L)
        }

        val sb = StringBuilder()
        sb.append("bat_start=").append(bBat).append('\n')
        sb.append("bat_end=").append(bat).append('\n')
        sb.append("chg_start=").append(bChg).append('\n')
        sb.append("chg_end=").append(chg).append('\n')
        sb.append("window_s=").append(window).append('\n')
        sb.append("rebooted=").append(rebooted).append('\n')
        sb.append("deep=").append(deep).append('\n')
        sb.append("susp=n/a").append('\n')
        sb.append("---").append('\n')
        return sb.toString()
    }
}
