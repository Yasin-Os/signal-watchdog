package com.yasin.signalwatchdog

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat

class WatchdogService : Service() {

    private lateinit var telephonyManager: TelephonyManager
    private val handler = Handler(Looper.getMainLooper())
    private var callback: SignalCallback? = null
    private var weakSince: Long? = null
    private var started = false

    private val timerRunnable = object : Runnable {
        override fun run() {
            refreshFromSystem()
            evaluate()
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        telephonyManager = getSystemService(TelephonyManager::class.java)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) {
            started = true
            SignalState.running = true
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
            val cb = SignalCallback { dbm ->
                SignalState.dbm = dbm
                evaluate()
                updateNotification()
            }
            callback = cb
            try {
                telephonyManager.registerTelephonyCallback(mainExecutor, cb)
            } catch (e: Exception) {
                AppLog.add(this, "Could not register signal callback: ${e.message}")
            }
            refreshFromSystem()
            handler.postDelayed(timerRunnable, 30_000L)
            AppLog.add(
                this,
                "Watchdog started (threshold ${Prefs.threshold(this)} dBm, " +
                    "${Prefs.sustainedMin(this)} min)"
            )
        }
        return START_STICKY
    }

    override fun onDestroy() {
        started = false
        SignalState.running = false
        handler.removeCallbacks(timerRunnable)
        callback?.let {
            try {
                telephonyManager.unregisterTelephonyCallback(it)
            } catch (e: Exception) {
                // ignore
            }
        }
        callback = null
        AppLog.add(this, "Watchdog stopped")
        super.onDestroy()
    }

    private fun refreshFromSystem() {
        SignalState.operator = SignalUtil.operatorName(telephonyManager)
        SignalState.networkType = SignalUtil.networkTypeName(telephonyManager)
        try {
            @Suppress("MissingPermission")
            val dbm = SignalUtil.bestDbm(telephonyManager.signalStrength)
            if (dbm != null) SignalState.dbm = dbm
        } catch (e: Exception) {
            // Callback values remain authoritative.
        }
    }

    @Synchronized
    private fun evaluate() {
        if (!started) return
        val now = System.currentTimeMillis()

        if (SignalUtil.isAirplaneModeOn(this)) {
            weakSince = null
            return
        }
        if (!SignalUtil.simReady(telephonyManager)) {
            weakSince = null
            return
        }
        if (AirplaneCycler.isCycling()) return

        val threshold = Prefs.threshold(this)
        val sustainedMs = Prefs.sustainedMin(this) * 60_000L
        // No measurable signal (but SIM present, airplane off) counts as very weak.
        val dbm = SignalState.dbm ?: -140

        if (dbm <= threshold) {
            val since = weakSince
            if (since == null) {
                weakSince = now
                AppLog.add(this, "Signal weak ($dbm dBm ≤ $threshold) — timer started")
            } else if (now - since >= sustainedMs) {
                val lastCycle = Prefs.lastCycleAt(this)
                if (now - lastCycle >= MIN_CYCLE_GAP_MS) {
                    weakSince = null
                    AppLog.add(
                        this,
                        "Signal stayed ≤ $threshold dBm for ${Prefs.sustainedMin(this)} min " +
                            "(now $dbm dBm) — triggering cycle"
                    )
                    AirplaneCycler.cycle(this, "auto: weak signal")
                }
                // else: within 10-minute cooldown; keep weakSince so it fires when allowed.
            }
        } else {
            if (weakSince != null) {
                AppLog.add(this, "Signal recovered ($dbm dBm > $threshold) — timer reset")
            }
            weakSince = null
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID, "Watchdog status", NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val dbm = SignalState.dbm
        val signalText = if (dbm != null) "$dbm dBm (${SignalUtil.qualityWord(dbm)})" else "No signal"
        val openIntent = PendingIntent.getActivity(
            this, 1001,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Signal Watchdog running")
            .setContentText(
                "Signal: $signalText • Watching (≤ ${Prefs.threshold(this)} dBm " +
                    "for ${Prefs.sustainedMin(this)} min)"
            )
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: SecurityException) {
            // Notification permission denied; service keeps running.
        }
    }

    companion object {
        private const val CHANNEL_ID = "watchdog"
        private const val NOTIFICATION_ID = 1001
        private const val MIN_CYCLE_GAP_MS = 10 * 60_000L
    }
}
