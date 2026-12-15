package com.yasin.signalwatchdog

import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * Root (su) execution path. Detection runs `su -c id` with a timeout and
 * checks for uid=0. Result is cached; a positive result is kept, a negative
 * one is re-checked at most every 30 seconds (or immediately when forced,
 * e.g. user taps the Root status line — that is also what triggers the
 * Magisk/KernelSU grant prompt).
 *
 * All functions here block; call them from a background thread only.
 */
object RootShell {

    @Volatile private var cachedReady: Boolean? = null
    @Volatile private var lastCheckAt: Long = 0L
    @Volatile private var checking = false

    /** Last known root state without running anything: true/false, or null if never checked. */
    fun cachedState(): Boolean? = cachedReady

    fun statusText(): String = when (cachedReady) {
        true -> "Root: ready ✓ (root path will be used first)"
        false -> "Root: not available — tap here to check again"
        null -> "Root: checking... (tap here to check)"
    }

    /**
     * Returns true if root is usable. Uses the cache when fresh unless
     * [force] is set. Blocks up to ~5 seconds on a real check.
     */
    @Synchronized
    fun isRootAvailable(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val cached = cachedReady
        if (!force && cached != null) {
            if (cached) return true
            if (now - lastCheckAt < 30_000L) return false
        }
        if (checking) return cached == true
        checking = true
        try {
            val result = runSu("id", timeoutSec = 5)
            val ready = result.first == 0 && result.second.contains("uid=0")
            cachedReady = ready
            lastCheckAt = System.currentTimeMillis()
            return ready
        } catch (e: Throwable) {
            cachedReady = false
            lastCheckAt = System.currentTimeMillis()
            return false
        } finally {
            checking = false
        }
    }

    /** Runs a command via `su -c`. Returns exit code to combined output. */
    fun run(command: String): Pair<Int, String> = runSu(command, timeoutSec = 15)

    private fun runSu(command: String, timeoutSec: Long): Pair<Int, String> {
        val process = try {
            ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            return -1 to (e.message ?: "su not found")
        }
        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { output.appendLine(it) }
            } catch (e: Exception) {
                // stream closed on destroy; ignore
            }
        }
        reader.isDaemon = true
        reader.start()
        val finished = try {
            process.waitFor(timeoutSec, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
        if (!finished) {
            try {
                process.destroyForcibly()
            } catch (e: Exception) {
                // ignore
            }
            return -1 to "timeout"
        }
        reader.join(1000)
        return process.exitValue() to output.toString().trim()
    }
}

/**
 * Root-only preferred network mode forcing. Values are Android's
 * RILConstants preferred network modes:
 * 9 = LTE/GSM/WCDMA (auto), 11 = LTE only, 2 = WCDMA (3G) only, 1 = GSM (2G) only.
 */
object NetworkMode {

    fun apply(context: Context, value: Int, label: String, onNoRoot: () -> Unit) {
        val appContext = context.applicationContext
        Thread {
            if (!RootShell.isRootAvailable(force = true)) {
                AppLog.add(appContext, "Network mode '$label' skipped: root not available")
                onNoRoot()
                return@Thread
            }
            AppLog.add(appContext, "Setting network mode: $label (value $value) via root...")
            val result = RootShell.run(
                "settings put global preferred_network_mode $value; " +
                    "settings put global preferred_network_mode1 $value; " +
                    "settings put global preferred_network_mode2 $value"
            )
            AppLog.add(appContext, "preferred_network_mode set (exit ${result.first})")
            // Cycle airplane mode so the modem applies the new mode.
            AirplaneCycler.cycle(appContext, "apply network mode: $label")
        }.start()
    }
}
