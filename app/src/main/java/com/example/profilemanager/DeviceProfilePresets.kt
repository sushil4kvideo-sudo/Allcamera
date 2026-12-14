package com.example.profilemanager

import android.os.Build
import com.example.core.model.DevicePresetVendor
import com.example.core.model.HardwareBridgeConfig
import com.example.core.model.VirtualDeviceProfile
import com.example.storage.VirtualStorageManager
import java.util.UUID

data class DeviceProfileTemplate(
    val title: String,
    val vendor: DevicePresetVendor,
    val manufacturer: String,
    val brand: String,
    val model: String,
    val deviceCodename: String,
    val buildFingerprint: String,
    val androidVersion: String,
    val apiLevel: Int,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val densityDpi: Int,
    val ramAllocationMb: Int,
    val storageQuotaMb: Int
)

object DeviceProfilePresets {

    val templates: List<DeviceProfileTemplate> = listOf(
        DeviceProfileTemplate(
            title = "Samsung Galaxy S25 Ultra",
            vendor = DevicePresetVendor.SAMSUNG,
            manufacturer = "samsung",
            brand = "samsung",
            model = "SM-S938B",
            deviceCodename = "pa3q",
            buildFingerprint = "samsung/pa3qxxx/pa3q:16/BP2A.250605.031/S938BXXU1AYB4:user/release-keys",
            androidVersion = "16",
            apiLevel = 36,
            screenWidthPx = 1440,
            screenHeightPx = 3120,
            densityDpi = 600,
            ramAllocationMb = 6144,
            storageQuotaMb = 16384
        ),
        DeviceProfileTemplate(
            title = "Samsung Galaxy A55 5G",
            vendor = DevicePresetVendor.SAMSUNG,
            manufacturer = "samsung",
            brand = "samsung",
            model = "SM-A556E",
            deviceCodename = "a55x",
            buildFingerprint = "samsung/a55xnsxx/a55x:15/AP3A.240905.015/A556EXXU6BYA1:user/release-keys",
            androidVersion = "15",
            apiLevel = 35,
            screenWidthPx = 1080,
            screenHeightPx = 2340,
            densityDpi = 450,
            ramAllocationMb = 4096,
            storageQuotaMb = 8192
        ),
        DeviceProfileTemplate(
            title = "Google Pixel 9 Pro",
            vendor = DevicePresetVendor.GOOGLE,
            manufacturer = "Google",
            brand = "google",
            model = "Pixel 9 Pro",
            deviceCodename = "caiman",
            buildFingerprint = "google/caiman/caiman:16/BP2A.250605.031/13400000:user/release-keys",
            androidVersion = "16",
            apiLevel = 36,
            screenWidthPx = 1280,
            screenHeightPx = 2856,
            densityDpi = 480,
            ramAllocationMb = 6144,
            storageQuotaMb = 12288
        ),
        DeviceProfileTemplate(
            title = "OPPO Find X8 Pro",
            vendor = DevicePresetVendor.OPPO,
            manufacturer = "OPPO",
            brand = "OPPO",
            model = "CPH2659",
            deviceCodename = "OP5D0DL1",
            buildFingerprint = "OPPO/CPH2659/OP5D0DL1:15/AP3A.240617.008/U.1b2a1:user/release-keys",
            androidVersion = "15",
            apiLevel = 35,
            screenWidthPx = 1264,
            screenHeightPx = 2780,
            densityDpi = 480,
            ramAllocationMb = 6144,
            storageQuotaMb = 12288
        ),
        DeviceProfileTemplate(
            title = "OnePlus 13",
            vendor = DevicePresetVendor.ONEPLUS,
            manufacturer = "OnePlus",
            brand = "OnePlus",
            model = "CPH2655",
            deviceCodename = "PJZ110",
            buildFingerprint = "OnePlus/CPH2655/OP5CF9L1:15/AP3A.240617.008/V.1a3f2:user/release-keys",
            androidVersion = "15",
            apiLevel = 35,
            screenWidthPx = 1440,
            screenHeightPx = 3168,
            densityDpi = 560,
            ramAllocationMb = 6144,
            storageQuotaMb = 12288
        ),
        DeviceProfileTemplate(
            title = "Xiaomi 15 Pro",
            vendor = DevicePresetVendor.XIAOMI,
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            model = "24101PNB7G",
            deviceCodename = "haotian",
            buildFingerprint = "Xiaomi/haotian_global/haotian:15/AQ3A.240912.001/OS2.0.104:user/release-keys",
            androidVersion = "15",
            apiLevel = 35,
            screenWidthPx = 1440,
            screenHeightPx = 3200,
            densityDpi = 560,
            ramAllocationMb = 6144,
            storageQuotaMb = 12288
        ),
        DeviceProfileTemplate(
            title = "Motorola moto g96 5G (Host Reference)",
            vendor = DevicePresetVendor.MOTOROLA,
            manufacturer = "motorola",
            brand = "motorola",
            model = "moto g96 5G",
            deviceCodename = "moto_g96",
            buildFingerprint = "motorola/g96_g/g96:16/BP2A.250605.031/moto96:user/release-keys",
            androidVersion = "16",
            apiLevel = 36,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            densityDpi = 420,
            ramAllocationMb = 4096,
            storageQuotaMb = 8192
        )
    )

    fun createFromTemplate(
        template: DeviceProfileTemplate,
        customName: String = template.title
    ): VirtualDeviceProfile {
        val uniqueSuffix = UUID.randomUUID().toString().take(6)
        val folder = VirtualStorageManager.sanitizeFolderName("${template.vendor.name}_$uniqueSuffix")
        return VirtualDeviceProfile(
            id = UUID.randomUUID().toString(),
            name = customName,
            vendor = template.vendor,
            manufacturer = template.manufacturer,
            brand = template.brand,
            model = template.model,
            deviceCodename = template.deviceCodename,
            buildFingerprint = template.buildFingerprint,
            androidVersion = template.androidVersion,
            apiLevel = template.apiLevel,
            screenWidthPx = template.screenWidthPx,
            screenHeightPx = template.screenHeightPx,
            densityDpi = template.densityDpi,
            ramAllocationMb = template.ramAllocationMb,
            storageQuotaMb = template.storageQuotaMb,
            storageFolderName = folder,
            isRunning = false,
            hardwareBridge = HardwareBridgeConfig()
        )
    }

    fun defaultSeedProfiles(): List<VirtualDeviceProfile> {
        val s25 = templates[0]
        val pixel = templates[2]
        val onePlus = templates[4]
        return listOf(
            VirtualDeviceProfile(
                id = "seed_samsung_s25",
                name = "Samsung Galaxy S25 Ultra",
                vendor = s25.vendor,
                manufacturer = s25.manufacturer,
                brand = s25.brand,
                model = s25.model,
                deviceCodename = s25.deviceCodename,
                buildFingerprint = s25.buildFingerprint,
                androidVersion = s25.androidVersion,
                apiLevel = s25.apiLevel,
                screenWidthPx = s25.screenWidthPx,
                screenHeightPx = s25.screenHeightPx,
                densityDpi = s25.densityDpi,
                ramAllocationMb = s25.ramAllocationMb,
                storageQuotaMb = s25.storageQuotaMb,
                storageFolderName = "Samsung_Profile",
                isRunning = false
            ),
            VirtualDeviceProfile(
                id = "seed_pixel_9_pro",
                name = "Google Pixel 9 Pro",
                vendor = pixel.vendor,
                manufacturer = pixel.manufacturer,
                brand = pixel.brand,
                model = pixel.model,
                deviceCodename = pixel.deviceCodename,
                buildFingerprint = pixel.buildFingerprint,
                androidVersion = pixel.androidVersion,
                apiLevel = pixel.apiLevel,
                screenWidthPx = pixel.screenWidthPx,
                screenHeightPx = pixel.screenHeightPx,
                densityDpi = pixel.densityDpi,
                ramAllocationMb = pixel.ramAllocationMb,
                storageQuotaMb = pixel.storageQuotaMb,
                storageFolderName = "Pixel_Profile",
                isRunning = false
            ),
            VirtualDeviceProfile(
                id = "seed_oneplus_13",
                name = "OnePlus 13 Sandbox",
                vendor = onePlus.vendor,
                manufacturer = onePlus.manufacturer,
                brand = onePlus.brand,
                model = onePlus.model,
                deviceCodename = onePlus.deviceCodename,
                buildFingerprint = onePlus.buildFingerprint,
                androidVersion = onePlus.androidVersion,
                apiLevel = onePlus.apiLevel,
                screenWidthPx = onePlus.screenWidthPx,
                screenHeightPx = onePlus.screenHeightPx,
                densityDpi = onePlus.densityDpi,
                ramAllocationMb = onePlus.ramAllocationMb,
                storageQuotaMb = onePlus.storageQuotaMb,
                storageFolderName = "OnePlus_Profile",
                isRunning = false
            )
        )
    }

    fun hostSummaryLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
}
