package com.droidspace.guestsample

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

class GuestMainActivity : Activity() {

    private lateinit var summaryView: TextView
    private lateinit var dbHelper: GuestNotesDbHelper
    private var dynamicReceiverCount = 0

    private val dynamicReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dynamicReceiverCount++
            refreshSummary("Dynamic broadcast received (#$dynamicReceiverCount): ${intent.getStringExtra("ping")}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dbHelper = GuestNotesDbHelper(this)
        registerReceiver(dynamicReceiver, IntentFilter(ACTION_PING))

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1726"))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad * 2)
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val subtitle = TextView(this).apply {
            text = getString(R.string.guest_subtitle)
            textSize = 13f
            setTextColor(Color.parseColor("#93C5FD"))
        }
        summaryView = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 24, 0, 24)
        }

        column.addView(title)
        column.addView(subtitle)
        column.addView(summaryView)

        fun addActionButton(label: String, action: () -> Unit) {
            val btn = Button(this).apply {
                text = label
                setOnClickListener { action() }
            }
            column.addView(btn)
        }

        addActionButton("1. Increment Isolated SharedPreferences") {
            val prefs = getSharedPreferences("guest_state", MODE_PRIVATE)
            val next = prefs.getInt("counter", 0) + 1
            prefs.edit().putInt("counter", next).commit()
            refreshSummary("SharedPreferences incremented counter=$next")
        }

        addActionButton("2. Write SQLite Row & Internal File") {
            dbHelper.insertNote("guest-note-${System.currentTimeMillis()}")
            openFileOutput("guest_probe.txt", MODE_PRIVATE).use {
                it.write("pkg=$packageName;dir=${filesDir.absolutePath}".toByteArray())
            }
            val readBack = openFileInput("guest_probe.txt").bufferedReader().readText()
            refreshSummary("SQLite notes=${dbHelper.countNotes()} | File=$readBack")
        }

        addActionButton("3. Start & Stop GuestSampleService") {
            val svcIntent = Intent(this, GuestSampleService::class.java).apply {
                putExtra("payload", "ping-${System.currentTimeMillis()}")
            }
            startService(svcIntent)
            stopService(svcIntent)
            refreshSummary("Service start + stop executed.")
        }

        addActionButton("4. Send Broadcast to GuestSampleReceiver") {
            val bcIntent = Intent(ACTION_PING).apply {
                setClass(this@GuestMainActivity, GuestSampleReceiver::class.java)
                putExtra("ping", "hello-from-guest")
            }
            sendBroadcast(bcIntent)
            refreshSummary("Broadcast dispatched.")
        }

        addActionButton("5. Insert & Query GuestSampleProvider") {
            val proxyUri = Uri.parse("content://$opPackageName.vprovider/com.droidspace.guestsample.provider/notes")
            val inserted = runCatching {
                contentResolver.insert(proxyUri, ContentValues().apply { put("body", "via-provider") })
            }.getOrNull()
            val count = runCatching {
                contentResolver.query(proxyUri, null, null, null, null)?.use { it.count }
            }.getOrNull() ?: -1
            refreshSummary("ContentProvider insert=$inserted queryCount=$count")
        }

        addActionButton("6. Check Camera2 & Permission Sandbox") {
            val camGranted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (!camGranted) {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), 101)
                refreshSummary("CAMERA denied by sandbox/host gate; requested permission.")
            } else {
                val info = runCatching {
                    val cm = getSystemService(CAMERA_SERVICE) as CameraManager
                    "CameraManager lenses=${cm.cameraIdList.size}"
                }.getOrElse { "Camera blocked: ${it.message}" }
                refreshSummary(info)
            }
        }

        addActionButton("7. Inspect Native ABI & SO Mapping") {
            val abis = Build.SUPPORTED_ABIS.joinToString()
            val mapped = System.mapLibraryName("droidspace_guest")
            val libDir = applicationInfo.nativeLibraryDir
            val libExists = File(libDir, mapped).exists()
            refreshSummary("ABIs=[$abis] | map=$mapped | nativeLibDir=$libDir (exists=$libExists)")
        }

        addActionButton("8. Open GuestSettingsActivity (Multi-Screen)") {
            startActivity(Intent(this, GuestSettingsActivity::class.java))
        }

        root.addView(column)
        setContentView(root)
        refreshSummary("Initialized GuestMainActivity")
    }

    override fun onResume() {
        super.onResume()
        refreshSummary("Resumed")
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(dynamicReceiver) }
        super.onDestroy()
    }

    private fun refreshSummary(lastEvent: String) {
        val lifecyclePrefs = getSharedPreferences("guest_lifecycle", MODE_PRIVATE)
        val statePrefs = getSharedPreferences("guest_state", MODE_PRIVATE)
        val camAllowed = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        summaryView.text = buildString {
            appendLine("Event: $lastEvent")
            appendLine("Package: $packageName")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("FilesDir: ${filesDir.absolutePath}")
            appendLine("Prefs: boots=${lifecyclePrefs.getInt("app_boot_count", 0)}, counter=${statePrefs.getInt("counter", 0)}, settingsSaved=${statePrefs.getBoolean("settings_saved", false)}")
            appendLine("Service starts=${lifecyclePrefs.getInt("service_start_count", 0)}, stopped=${lifecyclePrefs.getBoolean("service_stopped", false)}")
            appendLine("Receiver count=${lifecyclePrefs.getInt("receiver_count", 0)} (dynamic=$dynamicReceiverCount)")
            appendLine("SQLite notes=${dbHelper.countNotes()} | CAMERA granted=$camAllowed")
        }
    }

    companion object {
        const val ACTION_PING = "com.droidspace.guestsample.ACTION_PING"
    }
}

class GuestSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("guest_state", MODE_PRIVATE)
        val current = prefs.getBoolean("settings_saved", false)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad * 2)
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val header = TextView(this).apply {
            text = "GuestSettingsActivity (Secondary Screen)"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val status = TextView(this).apply {
            text = "Virtual Package: $packageName\nsettings_saved=$current"
            textSize = 14f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 20, 0, 20)
        }
        val toggleBtn = Button(this).apply {
            text = "Toggle & Save Setting"
            setOnClickListener {
                val next = !prefs.getBoolean("settings_saved", false)
                prefs.edit().putBoolean("settings_saved", next).commit()
                status.text = "Virtual Package: $packageName\nsettings_saved=$next (committed)"
            }
        }
        val backBtn = Button(this).apply {
            text = "Back to GuestMainActivity"
            setOnClickListener { finish() }
        }

        layout.addView(header)
        layout.addView(status)
        layout.addView(toggleBtn)
        layout.addView(backBtn)
        setContentView(layout)
    }
}
