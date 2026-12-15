package com.yasin.signalwatchdog

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

object ShizukuShell {

    fun isRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        isRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    fun statusText(): String = when {
        !isRunning() -> "Shizuku: not running — start Shizuku (wireless debugging), then tap here"
        !hasPermission() -> "Shizuku: running, permission needed — tap here to allow"
        else -> "Shizuku: ready ✓ (auto airplane toggle will work)"
    }

    /** Runs a shell command through Shizuku (shell UID, no root). Returns exit code to output. */
    fun run(command: String): Pair<Int, String> {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        val args = arrayOf<Any?>(arrayOf("sh", "-c", "$command 2>&1"), null, null)
        val process = method.invoke(null, *args) as Process
        val output = try {
            process.inputStream.bufferedReader().readText()
        } catch (e: Exception) {
            ""
        }
        val exit = process.waitFor()
        return exit to output.trim()
    }
}

object AirplaneCycler {
    private val cycling = AtomicBoolean(false)

    fun isCycling(): Boolean = cycling.get()

    /**
     * Cycles airplane mode on (~4s) then off, forcing re-registration on the
     * strongest tower. Priority: root (su) first, then Shizuku shell, then a
     * tap-to-toggle notification. Never crashes. Runs on a background thread.
     */
    fun cycle(context: Context, reason: String) {
        if (!cycling.compareAndSet(false, true)) {
            AppLog.add(context, "Cycle skipped: already cycling")
            return
        }
        val appContext = context.applicationContext
        Thread {
            try {
                Prefs.setLastCycleAt(appContext, System.currentTimeMillis())
                when {
                    RootShell.isRootAvailable() -> cycleViaRoot(appContext, reason)
                    ShizukuShell.hasPermission() -> cycleViaShizuku(appContext, reason)
                    else -> {
                        AppLog.add(
                            appContext,
                            "Root/Shizuku not ready — posted tap-to-toggle notification instead ($reason)"
                        )
                        postFallbackNotification(appContext)
                    }
                }
            } catch (e: Throwable) {
                AppLog.add(appContext, "Cycle failed: ${e.message}")
                try {
                    postFallbackNotification(appContext)
                } catch (ignored: Throwable) {
                }
            } finally {
                cycling.set(false)
            }
        }.start()
    }

    private fun cycleViaRoot(context: Context, reason: String) {
        AppLog.add(context, "Cycling airplane mode ($reason) via root...")
        val on = rootAirplane(enable = true)
        AppLog.add(context, "Airplane ON via root (exit ${on.first})")
        Thread.sleep(4000)
        val off = rootAirplane(enable = false)
        AppLog.add(context, "Airplane OFF via root (exit ${off.first}) — phone re-registering")
    }

    /**
     * Toggles airplane mode via su. Prefers `cmd connectivity airplane-mode`;
     * falls back to the settings+broadcast pair if that exits non-zero.
     */
    private fun rootAirplane(enable: Boolean): Pair<Int, String> {
        val cmd = if (enable) "cmd connectivity airplane-mode enable"
        else "cmd connectivity airplane-mode disable"
        val result = RootShell.run(cmd)
        if (result.first == 0) return result
        val value = if (enable) "1" else "0"
        val state = if (enable) "true" else "false"
        return RootShell.run(
            "settings put global airplane_mode_on $value; " +
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $state"
        )
    }

    private fun cycleViaShizuku(context: Context, reason: String) {
        AppLog.add(context, "Cycling airplane mode ($reason) via Shizuku...")
        val on = ShizukuShell.run(
            "settings put global airplane_mode_on 1; " +
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true"
        )
        AppLog.add(context, "Airplane ON (exit ${on.first})")
        Thread.sleep(4000)
        val off = ShizukuShell.run(
            "settings put global airplane_mode_on 0; " +
                "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state false"
        )
        AppLog.add(context, "Airplane OFF (exit ${off.first}) — phone re-registering")
    }

    private fun postFallbackNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            "alerts", "Signal alerts", NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)

        val panelIntent = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context, 2001, panelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, "alerts")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Signal weak")
            .setContentText("Tap to toggle airplane mode")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(2001, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS denied; nothing more we can do.
        }
    }
}
