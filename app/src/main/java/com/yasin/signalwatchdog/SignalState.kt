package com.yasin.signalwatchdog

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prefs {
    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("signal_watchdog", Context.MODE_PRIVATE)

    fun threshold(context: Context): Int = prefs(context).getInt("threshold", -115)
    fun setThreshold(context: Context, value: Int) =
        prefs(context).edit().putInt("threshold", value).apply()

    fun sustainedMin(context: Context): Int = prefs(context).getInt("sustainedMin", 2)
    fun setSustainedMin(context: Context, value: Int) =
        prefs(context).edit().putInt("sustainedMin", value).apply()

    fun lastCycleAt(context: Context): Long = prefs(context).getLong("lastCycleAt", 0L)
    fun setLastCycleAt(context: Context, value: Long) =
        prefs(context).edit().putLong("lastCycleAt", value).apply()

    fun savedLog(context: Context): String = prefs(context).getString("log", "") ?: ""
    fun saveLog(context: Context, value: String) =
        prefs(context).edit().putString("log", value).apply()
}

/** In-memory + persisted event log, newest lines at the bottom. */
object AppLog {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lines = mutableListOf<String>()
    @Volatile var listener: ((String) -> Unit)? = null
    private var loaded = false

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val saved = Prefs.savedLog(context)
        if (saved.isNotEmpty()) lines.addAll(saved.split("\n"))
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    fun add(context: Context, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$time  $message"
        synchronized(this) {
            init(context)
            lines.add(line)
            while (lines.size > 200) lines.removeAt(0)
            Prefs.saveLog(context, lines.joinToString("\n"))
        }
        val snapshot = text()
        mainHandler.post { listener?.invoke(snapshot) }
    }
}

/** Shared live state between the service and the UI (same process). */
object SignalState {
    @Volatile var running: Boolean = false
    @Volatile var dbm: Int? = null
    @Volatile var operator: String = "-"
    @Volatile var networkType: String = "-"
}

object SignalUtil {

    /** Best (strongest) valid dBm from a SignalStrength, or null if unknown/no signal. */
    fun bestDbm(strength: SignalStrength?): Int? {
        if (strength == null) return null
        val values = try {
            strength.cellSignalStrengths.map { it.dbm }
        } catch (e: Exception) {
            emptyList()
        }
        return values.filter { it != Int.MAX_VALUE && it in -160..-30 }.maxOrNull()
    }

    fun qualityWord(dbm: Int?): String = when {
        dbm == null -> "No signal"
        dbm >= -85 -> "Excellent"
        dbm >= -95 -> "Good"
        dbm >= -105 -> "Fair"
        else -> "Weak"
    }

    fun isAirplaneModeOn(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    } catch (e: Exception) {
        false
    }

    fun operatorName(tm: TelephonyManager): String = try {
        tm.networkOperatorName?.takeIf { it.isNotBlank() } ?: "-"
    } catch (e: Exception) {
        "-"
    }

    fun networkTypeName(tm: TelephonyManager): String {
        val type = try {
            @Suppress("MissingPermission")
            tm.dataNetworkType
        } catch (e: Exception) {
            TelephonyManager.NETWORK_TYPE_UNKNOWN
        }
        return when (type) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G (NR)"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G (LTE)"
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            else -> "-"
        }
    }

    fun simReady(tm: TelephonyManager): Boolean = try {
        tm.simState == TelephonyManager.SIM_STATE_READY
    } catch (e: Exception) {
        false
    }
}

class SignalCallback(private val onDbm: (Int?) -> Unit) :
    TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
        onDbm(SignalUtil.bestDbm(signalStrength))
    }
}
