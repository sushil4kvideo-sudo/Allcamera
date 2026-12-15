package com.example.core.model

import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CrashDiagnosisReport(
    val id: String,
    val appName: String,
    val packageName: String,
    val deviceProfileName: String,
    val virtualDeviceModel: String,
    val errorHeadline: String,
    val stackTrace: String,
    val missingDeps: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val dataDir: String = ""
)

object CrashDiagnosisFormatter {

    fun extractHeadline(rawLog: String): String {
        val candidate = rawLog.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("Thread:") &&
                    !line.startsWith("Time:") &&
                    !line.startsWith("===") &&
                    !line.startsWith("---")
            }
        return (candidate ?: "Unknown guest runtime error").take(220)
    }

    fun formatForAi(
        report: CrashDiagnosisReport,
        hostCapabilities: HostCapabilities? = null
    ): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val formattedTime = formatter.format(Date(report.timestampMs))
        val hostManufacturer = hostCapabilities?.hostManufacturer ?: Build.MANUFACTURER
        val hostModel = hostCapabilities?.hostModel ?: Build.MODEL
        val hostRelease = hostCapabilities?.hostRelease ?: Build.VERSION.RELEASE
        val hostSdk = hostCapabilities?.hostApiLevel ?: Build.VERSION.SDK_INT
        val hostAbis = (hostCapabilities?.supportedAbis ?: Build.SUPPORTED_ABIS.toList())
            .joinToString()
            .ifBlank { "unknown" }

        return buildString {
            appendLine("=== DROID SPACE CRASH DIAGNOSIS ===")
            appendLine("App: ${report.appName} (${report.packageName})")
            if (report.deviceProfileName.isNotBlank() || report.virtualDeviceModel.isNotBlank()) {
                appendLine("Virtual Device: ${report.deviceProfileName} (${report.virtualDeviceModel})")
            }
            appendLine("Host Device: $hostManufacturer $hostModel (Android $hostRelease, SDK $hostSdk)")
            appendLine("Host ABIs: $hostAbis")
            appendLine("Timestamp: $formattedTime")
            if (report.missingDeps.isNotEmpty()) {
                appendLine("Missing Dependencies: ${report.missingDeps.joinToString()}")
            }
            appendLine("Error Summary: ${report.errorHeadline}")
            appendLine()
            appendLine("--- Stack Trace / Error Log ---")
            appendLine(report.stackTrace.trim().take(6000))
            appendLine()
            appendLine("--- Prompt for AI ---")
            append("Analyze this Android sandbox error log, explain the exact root cause, and suggest a fix or compatibility workaround.")
        }
    }

    fun formatCombinedDiagnosisForAi(
        reports: List<CrashDiagnosisReport>,
        logs: List<DiagnosticLogEntry>,
        hostCapabilities: HostCapabilities
    ): String {
        if (reports.size == 1 && logs.isEmpty()) {
            return formatForAi(reports.first(), hostCapabilities)
        }
        return buildString {
            appendLine("=== DROID SPACE DIAGNOSTIC BUNDLE ===")
            appendLine("Host: ${hostCapabilities.hostManufacturer} ${hostCapabilities.hostModel} (Android ${hostCapabilities.hostRelease}, SDK ${hostCapabilities.hostApiLevel})")
            appendLine("ABIs: ${hostCapabilities.supportedAbis.joinToString()}")
            appendLine("Samsung Framework Present: ${hostCapabilities.samsungFrameworkPresent}")
            appendLine()
            if (reports.isNotEmpty()) {
                appendLine("--- Captured App Crashes (${reports.size}) ---")
                reports.take(5).forEachIndexed { index, report ->
                    appendLine("[${index + 1}] ${report.appName} (${report.packageName})")
                    appendLine("Summary: ${report.errorHeadline}")
                    appendLine(report.stackTrace.trim().take(2000))
                    appendLine()
                }
            } else {
                appendLine("Captured App Crashes: None")
                appendLine()
            }
            val recentLogs = logs.take(15)
            if (recentLogs.isNotEmpty()) {
                appendLine("--- Recent Diagnostic Logs (${recentLogs.size}) ---")
                recentLogs.forEach { log ->
                    appendLine("[${log.status.label}] [${log.category}] ${log.title}: ${log.detail}")
                }
            }
        }.trim()
    }

    fun buildReportFromApp(
        app: VirtualAppInfo,
        profile: VirtualDeviceProfile?
    ): CrashDiagnosisReport? {
        val crashFile = File(app.dataDir, "last_crash.txt")
        val rawText = when {
            crashFile.exists() -> runCatching { crashFile.readText() }.getOrNull()?.takeIf { it.isNotBlank() }
            !app.lastCrashSummary.isNullOrBlank() -> app.lastCrashSummary
            else -> null
        } ?: return null

        val timestamp = if (crashFile.exists()) crashFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
        else app.lastLaunchedAt ?: System.currentTimeMillis()

        return CrashDiagnosisReport(
            id = app.id,
            appName = app.appName,
            packageName = app.packageName,
            deviceProfileName = profile?.name ?: app.deviceId,
            virtualDeviceModel = profile?.let { "${it.manufacturer} ${it.model}" } ?: "Sandbox",
            errorHeadline = extractHeadline(rawText),
            stackTrace = rawText,
            missingDeps = app.missingFrameworkDeps,
            timestampMs = timestamp,
            dataDir = app.dataDir
        )
    }
}
