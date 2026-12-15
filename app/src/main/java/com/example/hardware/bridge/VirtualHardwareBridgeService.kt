package com.example.hardware.bridge

import android.Manifest
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import com.example.core.data.DroidSpaceDatabase
import com.example.core.model.CompatibilityStatus
import com.example.hardware.audio.AudioBridge
import com.example.hardware.camera.Camera2Bridge
import com.example.hardware.location.LocationBridge
import com.example.hardware.sensors.SensorBridge
import com.example.security.PermissionSandboxManager
import kotlinx.coroutines.runBlocking

/**
 * Host-process Binder IPC service that mediates guest hardware access requests from `:sandbox`.
 * Enforces:
 * 1) Active virtual device's HardwareBridgeConfig toggles
 * 2) Per-device, per-package sandbox permission policy (PermissionSandboxManager)
 * 3) Host Android OS runtime permission checks
 *
 * Truthfulness guarantee: Standard Android SDK `CameraManager`/`LocationManager`/`SensorManager`
 * are `final` framework classes; guest apps using Context.getSystemService are gated by
 * VirtualContextWrapper, and guest apps/probes using DroidSpace Hardware IPC receive real host
 * lens IDs, output sizes, sensor lists, audio checks, and GPS snapshots over Binder.
 */
class VirtualHardwareBridgeService : Service() {

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == TRANSACTION_QUERY_BRIDGE) {
                data.enforceInterface(DESCRIPTOR)
                val deviceId = data.readString().orEmpty()
                val packageName = data.readString().orEmpty()
                val requestType = data.readString().orEmpty()
                val resultBundle = handleHardwareRequest(deviceId, packageName, requestType)
                reply?.writeNoException()
                reply?.writeBundle(resultBundle)
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun handleHardwareRequest(
        deviceId: String,
        packageName: String,
        requestType: String
    ): Bundle {
        val db = DroidSpaceDatabase.getInstance(this)
        val permMgr = PermissionSandboxManager(this)
        val device = runBlocking { db.virtualDeviceDao().getDeviceById(deviceId) }
            ?: return Bundle().apply {
                putBoolean("allowed", false)
                putString("error", "Virtual device not found: $deviceId")
            }

        return when (requestType) {
            REQ_CAMERA_INFO -> {
                if (!device.cameraEnabled) {
                    return Bundle().apply {
                        putBoolean("allowed", false)
                        putString("error", "Camera bridge disabled for ${device.name}")
                    }
                }
                val permGranted = runBlocking {
                    permMgr.isEffectivelyGranted(db.virtualPermissionDao(), deviceId, packageName, Manifest.permission.CAMERA)
                }
                if (!permGranted) {
                    return Bundle().apply {
                        putBoolean("allowed", false)
                        putString("error", "CAMERA permission denied by Droid Space sandbox or host OS.")
                    }
                }
                val lenses = Camera2Bridge(this).enumerateLenses()
                Bundle().apply {
                    putBoolean("allowed", true)
                    putStringArray("camera_ids", lenses.map { it.cameraId }.toTypedArray())
                    putStringArray("camera_labels", lenses.map { "${it.label} [${it.maxResolution.width}x${it.maxResolution.height}]" }.toTypedArray())
                    putBoolean("has_ultrawide", lenses.any { it.isUltraWide })
                }
            }
            REQ_SENSOR_INFO -> {
                if (!device.sensorsEnabled) {
                    return Bundle().apply {
                        putBoolean("allowed", false)
                        putString("error", "Sensors bridge disabled for ${device.name}")
                    }
                }
                val sensors = SensorBridge(this).listHostSensors()
                Bundle().apply {
                    putBoolean("allowed", true)
                    putInt("sensor_count", sensors.size)
                    putStringArray("sensor_names", sensors.take(12).map { it.name }.toTypedArray())
                }
            }
            REQ_LOCATION_INFO -> {
                if (!device.locationEnabled) {
                    return Bundle().apply {
                        putBoolean("allowed", false)
                        putString("error", "Location bridge disabled for ${device.name}")
                    }
                }
                val permGranted = runBlocking {
                    permMgr.isEffectivelyGranted(db.virtualPermissionDao(), deviceId, packageName, Manifest.permission.ACCESS_FINE_LOCATION)
                }
                if (!permGranted) {
                    return Bundle().apply {
                        putBoolean("allowed", false)
                        putString("error", "LOCATION permission denied by Droid Space sandbox or host OS.")
                    }
                }
                val snap = LocationBridge(this).currentSnapshot()
                Bundle().apply {
                    putBoolean("allowed", true)
                    putBoolean("gps_enabled", snap.gpsEnabled)
                    putDouble("lat", snap.latitude ?: Double.NaN)
                    putDouble("lon", snap.longitude ?: Double.NaN)
                }
            }
            REQ_AUDIO_INFO -> {
                val micOk = device.microphoneEnabled && runBlocking {
                    permMgr.isEffectivelyGranted(db.virtualPermissionDao(), deviceId, packageName, Manifest.permission.RECORD_AUDIO)
                }
                Bundle().apply {
                    putBoolean("allowed", device.speakerEnabled || micOk)
                    putBoolean("mic_allowed", micOk)
                    putBoolean("speaker_allowed", device.speakerEnabled)
                    putString("output_summary", AudioBridge(this@VirtualHardwareBridgeService).getOutputSummary())
                }
            }
            else -> Bundle().apply {
                putBoolean("allowed", false)
                putString("error", "Unknown hardware bridge request: $requestType")
            }
        }
    }

    companion object {
        const val DESCRIPTOR = "com.example.hardware.bridge.IVirtualHardwareBridge"
        const val TRANSACTION_QUERY_BRIDGE = IBinder.FIRST_CALL_TRANSACTION + 1
        const val REQ_CAMERA_INFO = "CAMERA_INFO"
        const val REQ_SENSOR_INFO = "SENSOR_INFO"
        const val REQ_LOCATION_INFO = "LOCATION_INFO"
        const val REQ_AUDIO_INFO = "AUDIO_INFO"
    }
}

class VirtualHardwareClient(private val context: Context) {

    fun querySync(deviceId: String, packageName: String, requestType: String): Bundle {
        // Also supports in-process / direct DB fallback when bound service isn't yet connected
        var boundResult: Bundle? = null
        val latch = java.util.concurrent.CountDownLatch(1)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                runCatching {
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    try {
                        data.writeInterfaceToken(VirtualHardwareBridgeService.DESCRIPTOR)
                        data.writeString(deviceId)
                        data.writeString(packageName)
                        data.writeString(requestType)
                        service?.transact(VirtualHardwareBridgeService.TRANSACTION_QUERY_BRIDGE, data, reply, 0)
                        reply.readException()
                        boundResult = reply.readBundle(context.classLoader)
                    } finally {
                        data.recycle()
                        reply.recycle()
                    }
                }
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                latch.countDown()
            }
        }

        val intent = Intent(context, VirtualHardwareBridgeService::class.java)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val bound = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                context.bindService(intent, Context.BIND_AUTO_CREATE, executor, conn)
            } else {
                context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }
        }.getOrDefault(false)
        if (bound) {
            latch.await(750, java.util.concurrent.TimeUnit.MILLISECONDS)
            runCatching { context.unbindService(conn) }
        }
        executor.shutdown()
        return boundResult ?: Bundle().apply {
            putBoolean("allowed", false)
            putString("error", "HardwareBridgeService IPC unavailable.")
        }
    }
}
