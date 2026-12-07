package com.metrolist.music.taste

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.os.BatteryManager
import java.util.Calendar
import java.util.TimeZone

/**
 * Reads the listening SITUATION from the phone itself (no extra permission, nothing leaves the device):
 * part of day, weekday / weekend, where the sound goes (speaker, wired, bluetooth, car) and whether the
 * phone is charging. [TasteEngine] learns which artists / languages / moods the user embraces in each
 * situation, and uses that to predict what fits right now.
 */
object ContextSensor {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    data class Snapshot(
        val time: String,
        val weekend: Boolean,
        val output: String,
        val charging: Boolean,
    ) {
        /** Part of day + weekday / weekend. Learns fast. */
        val coarse: String get() = "$time|${if (weekend) "we" else "wd"}"

        /** Coarse + audio output + charging. Learns slower but is more specific. */
        val fine: String get() = "$coarse|$output|${if (charging) "chg" else "bat"}"
    }

    fun snapshot(now: Long = System.currentTimeMillis()): Snapshot {
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        // Weekend follows the phone's region: Friday + Saturday in Bangladesh, Saturday + Sunday elsewhere.
        val weekend =
            if (TimeZone.getDefault().id == "Asia/Dhaka") {
                dow == Calendar.FRIDAY || dow == Calendar.SATURDAY
            } else {
                dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
            }
        val ctx = appContext
        return Snapshot(
            time = TasteEngine.timeBucket(now),
            weekend = weekend,
            output = if (ctx == null) "spk" else outputKind(ctx),
            charging = ctx != null && isCharging(ctx),
        )
    }

    private fun outputKind(ctx: Context): String =
        runCatching {
            val ui = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            if (ui?.currentModeType == Configuration.UI_MODE_TYPE_CAR) return@runCatching "car"
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val types = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            when {
                // Bluetooth A2DP (8), SCO (7), hearing aid (23), BLE headset (26), BLE broadcast (30)
                types.any { it == 8 || it == 7 || it == 23 || it == 26 || it == 30 } -> "bt"
                // Wired headset (3), wired headphones (4), USB headset (22)
                types.any { it == 3 || it == 4 || it == 22 } -> "wired"
                else -> "spk"
            }
        }.getOrDefault("spk")

    private fun isCharging(ctx: Context): Boolean =
        runCatching {
            val status =
                ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        }.getOrDefault(false)
}
