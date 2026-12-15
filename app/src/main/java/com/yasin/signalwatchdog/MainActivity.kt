package com.yasin.signalwatchdog

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import android.widget.Button
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    private lateinit var telephonyManager: TelephonyManager
    private var callback: SignalCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private val rootCheckRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private lateinit var tvDbm: TextView
    private lateinit var tvQuality: TextView
    private lateinit var tvOperator: TextView
    private lateinit var tvShizuku: TextView
    private lateinit var tvRoot: TextView
    private lateinit var btnStartStop: Button
    private lateinit var tvThreshold: TextView
    private lateinit var seekThreshold: SeekBar
    private lateinit var radioSustained: RadioGroup
    private lateinit var tvPermHint: TextView
    private lateinit var tvLog: TextView
    private lateinit var scrollLog: ScrollView

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            runOnUiThread {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    AppLog.add(this, "Shizuku permission granted")
                } else {
                    AppLog.add(this, "Shizuku permission denied")
                }
                refreshShizukuStatus()
            }
        }

    private val uiTicker = object : Runnable {
        override fun run() {
            refreshSignalViews()
            refreshShizukuStatus()
            refreshRootStatus()
            handler.postDelayed(this, 3_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        telephonyManager = getSystemService(TelephonyManager::class.java)
        AppLog.init(this)

        tvDbm = findViewById(R.id.tvDbm)
        tvQuality = findViewById(R.id.tvQuality)
        tvOperator = findViewById(R.id.tvOperator)
        tvShizuku = findViewById(R.id.tvShizuku)
        tvRoot = findViewById(R.id.tvRoot)
        btnStartStop = findViewById(R.id.btnStartStop)
        tvThreshold = findViewById(R.id.tvThreshold)
        seekThreshold = findViewById(R.id.seekThreshold)
        radioSustained = findViewById(R.id.radioSustained)
        tvPermHint = findViewById(R.id.tvPermHint)
        tvLog = findViewById(R.id.tvLog)
        scrollLog = findViewById(R.id.scrollLog)

        // Threshold slider: progress 0..40 maps to -130..-90 dBm.
        seekThreshold.progress = Prefs.threshold(this) + 130
        updateThresholdLabel(Prefs.threshold(this))
        seekThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = progress - 130
                updateThresholdLabel(value)
                if (fromUser) Prefs.setThreshold(this@MainActivity, value)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                AppLog.add(this@MainActivity, "Threshold set to ${Prefs.threshold(this@MainActivity)} dBm")
            }
        })

        when (Prefs.sustainedMin(this)) {
            1 -> radioSustained.check(R.id.rb1)
            5 -> radioSustained.check(R.id.rb5)
            else -> radioSustained.check(R.id.rb2)
        }
        radioSustained.setOnCheckedChangeListener { _, checkedId ->
            val minutes = when (checkedId) {
                R.id.rb1 -> 1
                R.id.rb5 -> 5
                else -> 2
            }
            Prefs.setSustainedMin(this, minutes)
            AppLog.add(this, "Sustained time set to $minutes min")
        }

        btnStartStop.setOnClickListener {
            if (SignalState.running) {
                stopService(Intent(this, WatchdogService::class.java))
                SignalState.running = false
            } else {
                requestPermissionsIfNeeded()
                ContextCompat.startForegroundService(
                    this, Intent(this, WatchdogService::class.java)
                )
                Toast.makeText(
                    this,
                    "Watchdog started. HiOS-এ ব্যাটারি সেটিংসে এই অ্যাপকে Unrestricted করে রাখো।",
                    Toast.LENGTH_LONG
                ).show()
            }
            handler.postDelayed({ refreshStartStopButton() }, 500L)
        }

        findViewById<Button>(R.id.btnCycleNow).setOnClickListener {
            AppLog.add(this, "Test cycle requested")
            AirplaneCycler.cycle(this, "manual test")
        }

        tvShizuku.setOnClickListener {
            when {
                !ShizukuShell.isRunning() -> Toast.makeText(
                    this,
                    "Shizuku চলছে না। Shizuku অ্যাপ খুলে wireless debugging দিয়ে start করো।",
                    Toast.LENGTH_LONG
                ).show()
                !ShizukuShell.hasPermission() -> try {
                    Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                } catch (e: Throwable) {
                    AppLog.add(this, "Shizuku permission request failed: ${e.message}")
                }
                else -> Toast.makeText(this, "Shizuku ready ✓", Toast.LENGTH_SHORT).show()
            }
        }

        tvRoot.setOnClickListener {
            Toast.makeText(this, "Root চেক করা হচ্ছে...", Toast.LENGTH_SHORT).show()
            Thread {
                val ready = RootShell.isRootAvailable(force = true)
                AppLog.add(this, if (ready) "Root: ready ✓" else "Root: not available")
                runOnUiThread {
                    refreshRootStatus()
                    Toast.makeText(
                        this,
                        if (ready) "Root ready ✓" else "Root পাওয়া যায়নি — ফোন রুট করা থাকলে Magisk/KernelSU-তে allow দাও।",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }.start()
        }

        findViewById<Button>(R.id.btnModeAuto).setOnClickListener { applyNetworkMode(9, "Auto (LTE/3G/2G)") }
        findViewById<Button>(R.id.btnModeLte).setOnClickListener { applyNetworkMode(11, "LTE only") }
        findViewById<Button>(R.id.btnMode3g).setOnClickListener { applyNetworkMode(2, "3G only") }
        findViewById<Button>(R.id.btnMode2g).setOnClickListener { applyNetworkMode(1, "2G only") }

        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Throwable) {
            // Shizuku not installed/running; status line explains it.
        }

        requestPermissionsIfNeeded()
        tvLog.text = AppLog.text()
        scrollLogToBottom()
    }

    override fun onResume() {
        super.onResume()
        AppLog.listener = { text ->
            tvLog.text = text
            scrollLogToBottom()
        }
        val cb = SignalCallback { dbm ->
            SignalState.dbm = dbm
            runOnUiThread { refreshSignalViews() }
        }
        callback = cb
        try {
            telephonyManager.registerTelephonyCallback(mainExecutor, cb)
        } catch (e: Exception) {
            // Display still refreshes from the ticker below.
        }
        refreshSignalViews()
        refreshShizukuStatus()
        refreshRootStatus()
        refreshStartStopButton()
        refreshPermissionHint()
        handler.post(uiTicker)
    }

    override fun onPause() {
        super.onPause()
        AppLog.listener = null
        handler.removeCallbacks(uiTicker)
        callback?.let {
            try {
                telephonyManager.unregisterTelephonyCallback(it)
            } catch (e: Exception) {
                // ignore
            }
        }
        callback = null
    }

    override fun onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Throwable) {
            // ignore
        }
        super.onDestroy()
    }

    private fun updateThresholdLabel(value: Int) {
        tvThreshold.text = "Weak threshold: $value dBm"
    }

    private fun refreshSignalViews() {
        SignalState.operator = SignalUtil.operatorName(telephonyManager)
        SignalState.networkType = SignalUtil.networkTypeName(telephonyManager)
        if (SignalState.dbm == null) {
            try {
                @Suppress("MissingPermission")
                SignalState.dbm = SignalUtil.bestDbm(telephonyManager.signalStrength)
            } catch (e: Exception) {
                // ignore
            }
        }
        val dbm = SignalState.dbm
        tvDbm.text = if (dbm != null) "$dbm dBm" else "-- dBm"
        tvDbm.setTextColor(
            when {
                dbm == null -> 0xFF9E9E9E.toInt()
                dbm >= -95 -> 0xFF4CAF50.toInt()
                dbm >= -105 -> 0xFFFFC107.toInt()
                else -> 0xFFF44336.toInt()
            }
        )
        tvQuality.text = SignalUtil.qualityWord(dbm)
        tvOperator.text = "Operator: ${SignalState.operator} • ${SignalState.networkType}"
    }

    private fun refreshShizukuStatus() {
        tvShizuku.text = ShizukuShell.statusText()
    }

    private fun refreshRootStatus() {
        tvRoot.text = RootShell.statusText()
        // Kick off a throttled background check if state is unknown/stale-negative.
        if (RootShell.cachedState() != true && rootCheckRunning.compareAndSet(false, true)) {
            Thread {
                try {
                    RootShell.isRootAvailable()
                    runOnUiThread { tvRoot.text = RootShell.statusText() }
                } finally {
                    rootCheckRunning.set(false)
                }
            }.start()
        }
    }

    private fun applyNetworkMode(value: Int, label: String) {
        AppLog.add(this, "Network mode requested: $label")
        NetworkMode.apply(this, value, label) {
            runOnUiThread {
                refreshRootStatus()
                Toast.makeText(
                    this,
                    "এই ফিচারের জন্য Root লাগবে। ফোন রুট করে আবার চেষ্টা করো।",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun refreshStartStopButton() {
        btnStartStop.text = if (SignalState.running) "Stop Watchdog" else "Start Watchdog"
    }

    private fun refreshPermissionHint() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) missing.add("Location (cell info-র জন্য)")
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) missing.add("Phone state (নেটওয়ার্ক টাইপের জন্য)")
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) missing.add("Notifications (স্ট্যাটাস দেখানোর জন্য)")
        tvPermHint.text = if (missing.isEmpty()) "" else
            "Permission বাকি: ${missing.joinToString(", ")} — Settings থেকে দিয়ে দাও। " +
                "Location না দিলেও dBm সাধারণত দেখা যায়।"
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERMISSION_REQUEST_CODE)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshPermissionHint()
        refreshSignalViews()
    }

    private fun scrollLogToBottom() {
        scrollLog.post { scrollLog.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    companion object {
        private const val PERMISSION_REQUEST_CODE = 100
        private const val SHIZUKU_REQUEST_CODE = 101
    }
}
