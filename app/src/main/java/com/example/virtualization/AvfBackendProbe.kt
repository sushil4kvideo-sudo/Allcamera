package com.example.virtualization

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.core.model.HostCapabilities
import java.io.File

/**
 * Probes host device hardware, ARM64 support, RAM telemetry, and Android Virtualization Framework (AVF)
 * / KVM / crosvm accessibility on the physical host (e.g. Motorola moto g96 5G running Android 16).
 */
object AvfBackendProbe {

    fun probeHostCapabilities(context: Context): HostCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)
        val runtime = Runtime.getRuntime()
        val appUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)

        val hasKvm = runCatching { File("/dev/kvm").exists() }.getOrDefault(false)
        val avfApiPresent = Build.VERSION.SDK_INT >= 34 && runCatching {
            Class.forName("android.system.virtualmachine.VirtualMachineManager")
            true
        }.getOrDefault(false)

        val avfPermissionGranted = context.checkSelfPermission("android.permission.MANAGE_VIRTUAL_MACHINE") ==
            PackageManager.PERMISSION_GRANTED

        val samsungFrameworkPresent = Build.MANUFACTURER.equals("samsung", ignoreCase = true) ||
            runCatching {
                Class.forName("com.samsung.android.camera.core.SemCamera")
                true
            }.getOrDefault(false)

        val avfSummary = when {
            !avfApiPresent ->
                "AVF VirtualMachineManager API unavailable on Android ${Build.VERSION.RELEASE}. Primary engine: User-Space Sandbox."
            avfPermissionGranted ->
                "AVF VirtualMachineManager & MANAGE_VIRTUAL_MACHINE granted; pKVM/crosvm backend eligible."
            else ->
                "AVF API detected (Android ${Build.VERSION.RELEASE}), but MANAGE_VIRTUAL_MACHINE is restricted to privileged system apps. Primary engine: No-Root User-Space Sandbox."
        }

        return HostCapabilities(
            hostManufacturer = Build.MANUFACTURER,
            hostBrand = Build.BRAND,
            hostModel = Build.MODEL,
            hostDevice = Build.DEVICE,
            hostRelease = Build.VERSION.RELEASE,
            hostApiLevel = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            appProcessRamUsedMb = appUsedMb,
            hasKvmDevice = hasKvm,
            avfSystemApiPresent = avfApiPresent,
            avfPrivilegedPermissionGranted = avfPermissionGranted,
            avfSummary = avfSummary,
            samsungFrameworkPresent = samsungFrameworkPresent
        )
    }
}
