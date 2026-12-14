package com.example.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import com.example.core.model.BackupManifest
import com.example.core.model.VirtualDeviceProfile
import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupRestoreManager(
    private val context: Context,
    private val storageManager: VirtualStorageManager
) {
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val manifestAdapter = moshi.adapter(BackupManifest::class.java)

    fun exportDeviceBackup(
        profile: VirtualDeviceProfile,
        appCount: Int,
        destinationUri: Uri
    ): Result<Long> = runCatching {
        storageManager.ensureDeviceLayout(profile)
        val deviceRoot = storageManager.deviceRoot(profile.storageFolderName)
        val manifest = BackupManifest(
            hostModel = Build.MODEL,
            hostAndroidRelease = Build.VERSION.RELEASE,
            profile = profile.copy(isRunning = false),
            appCount = appCount
        )

        var bytesWritten = 0L
        context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
            ZipOutputStream(BufferedOutputStream(rawOut)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("droidspace_manifest.json"))
                val manifestBytes = manifestAdapter.toJson(manifest).toByteArray(Charsets.UTF_8)
                zipOut.write(manifestBytes)
                zipOut.closeEntry()
                bytesWritten += manifestBytes.size

                deviceRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                    val relPath = file.relativeTo(deviceRoot).path.replace(File.separatorChar, '/')
                    zipOut.putNextEntry(ZipEntry("device/$relPath"))
                    FileInputStream(file).use { input ->
                        bytesWritten += input.copyTo(zipOut)
                    }
                    zipOut.closeEntry()
                }
            }
        } ?: error("Could not open backup destination stream.")
        bytesWritten
    }

    fun restoreDeviceBackup(sourceUri: Uri): Result<VirtualDeviceProfile> = runCatching {
        val tempRoot = File(context.cacheDir, "restore_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var manifest: BackupManifest? = null
            context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
                ZipInputStream(BufferedInputStream(rawIn)).use { zipIn ->
                    var entry = zipIn.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name == "droidspace_manifest.json") {
                            val json = zipIn.readBytes().toString(Charsets.UTF_8)
                            manifest = manifestAdapter.fromJson(json)
                        } else if (name.startsWith("device/") && !entry.isDirectory) {
                            val rel = name.removePrefix("device/")
                            val target = File(tempRoot, rel).canonicalFile
                            // Zip Slip guard
                            require(target.path.startsWith(tempRoot.canonicalPath + File.separator)) {
                                "Blocked unsafe archive path: $name"
                            }
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out ->
                                zipIn.copyTo(out)
                            }
                        }
                        zipIn.closeEntry()
                        entry = zipIn.nextEntry
                    }
                }
            } ?: error("Could not open backup archive.")

            val parsed = manifest ?: error("Backup archive missing droidspace_manifest.json.")
            val restoredId = UUID.randomUUID().toString()
            val restoredFolder = VirtualStorageManager.sanitizeFolderName(
                "${parsed.profile.storageFolderName}_restored_${restoredId.take(4)}"
            )
            val restoredProfile = parsed.profile.copy(
                id = restoredId,
                name = "${parsed.profile.name} (Restored)",
                storageFolderName = restoredFolder,
                isRunning = false,
                createdAt = System.currentTimeMillis()
            )
            storageManager.ensureDeviceLayout(restoredProfile)
            val destRoot = storageManager.deviceRoot(restoredFolder)
            tempRoot.copyRecursively(destRoot, overwrite = true)
            storageManager.writeProfileConfig(restoredProfile)
            restoredProfile
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
