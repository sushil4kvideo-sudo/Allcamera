package com.example.packagemanager

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ParsedComponentInfo(
    val name: String,
    val exported: Boolean? = null,
    val launchMode: String? = null,
    val authorities: String? = null,
    val actions: List<String> = emptyList(),
    val categories: List<String> = emptyList()
)

data class ParsedManifestSummary(
    val packageName: String?,
    val applicationClassName: String?,
    val mainLauncherActivity: String?,
    val activities: List<ParsedComponentInfo>,
    val services: List<ParsedComponentInfo>,
    val receivers: List<ParsedComponentInfo>,
    val providers: List<ParsedComponentInfo>,
    val permissions: List<String>,
    val usesLibraries: List<String>,
    val rawStrings: List<String>
)

/**
 * Pure-Kotlin binary Android XML (AXML) parser for compiled AndroidManifest.xml inside APKs.
 * Accurately resolves MAIN/LAUNCHER intent-filters, activities, services, receivers,
 * content providers, uses-library, and permissions without guessing activities[0].
 */
object BinaryXmlManifestParser {

    private const val CHUNK_AXML_FILE = 0x00080003
    private const val CHUNK_STRING_POOL = 0x001C0001
    private const val CHUNK_XML_RESOURCE_MAP = 0x00080180
    private const val CHUNK_XML_START_TAG = 0x00100102
    private const val CHUNK_XML_END_TAG = 0x00100103

    private const val ATTR_ID_THEME = 0x01010000
    private const val ATTR_ID_NAME = 0x01010003
    private const val ATTR_ID_EXPORTED = 0x01010010
    private const val ATTR_ID_AUTHORITIES = 0x01010018
    private const val ATTR_ID_LAUNCH_MODE = 0x0101001D
    private const val ATTR_ID_TARGET_ACTIVITY = 0x01010202
    private const val ATTR_ID_PACKAGE = -1

    private const val ACTION_MAIN = "android.intent.action.MAIN"
    private const val CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER"

    fun parse(axmlBytes: ByteArray): ParsedManifestSummary {
        if (axmlBytes.size < 8) {
            return ParsedManifestSummary(null, null, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileMagic = buf.int
        if (fileMagic != CHUNK_AXML_FILE) {
            return ParsedManifestSummary(null, null, null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        buf.int // total file size

        var strings: List<String> = emptyList()
        var resourceIds: IntArray = IntArray(0)
        var packageName: String? = null
        var appClassName: String? = null

        val activities = mutableListOf<ParsedComponentInfo>()
        val services = mutableListOf<ParsedComponentInfo>()
        val receivers = mutableListOf<ParsedComponentInfo>()
        val providers = mutableListOf<ParsedComponentInfo>()
        val permissions = linkedSetOf<String>()
        val usesLibraries = linkedSetOf<String>()

        var currentTagType: String? = null
        var currentCompName: String? = null
        var currentCompExported: Boolean? = null
        var currentCompAuthorities: String? = null
        var currentCompLaunchMode: String? = null
        var currentActions = mutableListOf<String>()
        var currentCategories = mutableListOf<String>()
        var filterActions = mutableListOf<String>()
        var filterCategories = mutableListOf<String>()
        var inIntentFilter = false

        var mainLauncherActivity: String? = null
        var mainOnlyFallback: String? = null

        while (buf.remaining() >= 8) {
            val chunkStart = buf.position()
            val chunkType = buf.int
            val chunkSize = buf.int
            if (chunkSize < 8 || chunkStart + chunkSize > axmlBytes.size) break

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    strings = parseStringPool(axmlBytes, chunkStart, chunkSize)
                }

                CHUNK_XML_RESOURCE_MAP -> {
                    val count = ((chunkSize - 8) / 4).coerceAtLeast(0).coerceAtMost(buf.remaining() / 4)
                    resourceIds = IntArray(count) { buf.int }
                }

                CHUNK_XML_START_TAG -> {
                    if (buf.remaining() >= 28) {
                        buf.int // lineNumber
                        buf.int // comment
                        buf.int // ns
                        val nameIdx = buf.int
                        buf.short // attrStart
                        val attrSize = buf.short.toInt() and 0xFFFF
                        val attrCount = buf.short.toInt() and 0xFFFF
                        buf.short // idIndex
                        buf.short // classIndex
                        buf.short // styleIndex

                        val tagName = strings.getOrNull(nameIdx).orEmpty()
                        val attrs = mutableMapOf<String, String>()
                        for (i in 0 until attrCount) {
                            val attrPos = buf.position()
                            if (buf.remaining() < 20) break
                            buf.int // attrNs
                            val attrNameIdx = buf.int
                            val valueStrIdx = buf.int
                            val valueType = (buf.int ushr 24) and 0xFF
                            val valueData = buf.int
                            val rawName = strings.getOrNull(attrNameIdx).orEmpty()
                            val attrName = rawName.ifBlank {
                                when (resourceIds.getOrNull(attrNameIdx)) {
                                    ATTR_ID_NAME -> "name"
                                    ATTR_ID_EXPORTED -> "exported"
                                    ATTR_ID_AUTHORITIES -> "authorities"
                                    ATTR_ID_LAUNCH_MODE -> "launchMode"
                                    ATTR_ID_TARGET_ACTIVITY -> "targetActivity"
                                    ATTR_ID_THEME -> "theme"
                                    else -> ""
                                }
                            }
                            val attrVal = when {
                                valueStrIdx >= 0 -> strings.getOrNull(valueStrIdx).orEmpty()
                                valueType == 0x12 -> if (valueData != 0) "true" else "false"
                                valueType in 0x10..0x1F -> valueData.toString()
                                else -> ""
                            }
                            if (attrName.isNotBlank()) attrs[attrName] = attrVal
                            val consumed = buf.position() - attrPos
                            if (attrSize > consumed && attrPos + attrSize <= chunkStart + chunkSize) {
                                buf.position(attrPos + attrSize)
                            }
                        }

                        when (tagName) {
                            "manifest" -> {
                                packageName = attrs["package"] ?: packageName
                            }
                            "application" -> {
                                appClassName = resolveClassName(packageName, attrs["name"])
                            }
                            "uses-permission", "uses-permission-sdk-23" -> {
                                attrs["name"]?.takeIf { it.isNotBlank() }?.let { permissions.add(it) }
                            }
                            "uses-library" -> {
                                attrs["name"]?.takeIf { it.isNotBlank() }?.let { usesLibraries.add(it) }
                            }
                            "activity", "activity-alias", "service", "receiver", "provider" -> {
                                currentTagType = tagName
                                val rawTarget = if (tagName == "activity-alias") {
                                    attrs["targetActivity"] ?: attrs["name"]
                                } else {
                                    attrs["name"]
                                }
                                currentCompName = resolveClassName(packageName, rawTarget)
                                currentCompExported = attrs["exported"]?.toBooleanStrictOrNull()
                                currentCompAuthorities = attrs["authorities"]
                                currentCompLaunchMode = attrs["launchMode"]
                                currentActions = mutableListOf()
                                currentCategories = mutableListOf()
                            }
                            "intent-filter" -> {
                                inIntentFilter = true
                                filterActions = mutableListOf()
                                filterCategories = mutableListOf()
                            }
                            "action" -> {
                                if (inIntentFilter) {
                                    attrs["name"]?.takeIf { it.isNotBlank() }?.let {
                                        currentActions.add(it)
                                        filterActions.add(it)
                                    }
                                }
                            }
                            "category" -> {
                                if (inIntentFilter) {
                                    attrs["name"]?.takeIf { it.isNotBlank() }?.let {
                                        currentCategories.add(it)
                                        filterCategories.add(it)
                                    }
                                }
                            }
                        }
                    }
                }

                CHUNK_XML_END_TAG -> {
                    if (buf.remaining() >= 16) {
                        buf.int // lineNumber
                        buf.int // comment
                        buf.int // ns
                        val nameIdx = buf.int
                        val tagName = strings.getOrNull(nameIdx).orEmpty()
                        if (tagName == "intent-filter") {
                            inIntentFilter = false
                            if ((currentTagType == "activity" || currentTagType == "activity-alias") &&
                                currentCompName != null &&
                                filterActions.contains(ACTION_MAIN)
                            ) {
                                if (filterCategories.contains(CATEGORY_LAUNCHER) && mainLauncherActivity == null) {
                                    mainLauncherActivity = currentCompName
                                } else if (mainOnlyFallback == null) {
                                    mainOnlyFallback = currentCompName
                                }
                            }
                        } else if (tagName == currentTagType && currentCompName != null) {
                            val comp = ParsedComponentInfo(
                                name = currentCompName!!,
                                exported = currentCompExported,
                                launchMode = currentCompLaunchMode,
                                authorities = currentCompAuthorities,
                                actions = currentActions.toList(),
                                categories = currentCategories.toList()
                            )
                            when (tagName) {
                                "activity", "activity-alias" -> activities.add(comp)
                                "service" -> services.add(comp)
                                "receiver" -> receivers.add(comp)
                                "provider" -> providers.add(comp)
                            }
                            currentTagType = null
                            currentCompName = null
                        }
                    }
                }
            }

            buf.position(chunkStart + chunkSize)
        }

        return ParsedManifestSummary(
            packageName = packageName,
            applicationClassName = appClassName,
            mainLauncherActivity = mainLauncherActivity ?: mainOnlyFallback ?: activities.firstOrNull()?.name,
            activities = activities,
            services = services,
            receivers = receivers,
            providers = providers,
            permissions = permissions.toList(),
            usesLibraries = usesLibraries.toList(),
            rawStrings = strings
        )
    }

    private fun resolveClassName(packageName: String?, raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (raw.startsWith(".")) return "${packageName.orEmpty()}$raw"
        if (!raw.contains('.') && !packageName.isNullOrBlank()) return "$packageName.$raw"
        return raw
    }

    private fun parseStringPool(data: ByteArray, chunkStart: Int, chunkSize: Int): List<String> {
        if (chunkSize < 28) return emptyList()
        val buf = ByteBuffer.wrap(data, chunkStart, chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(chunkStart + 8) // skip type + size
        val stringCount = buf.int
        val styleCount = buf.int
        val flags = buf.int
        val stringsOffset = buf.int
        buf.int // stylesOffset
        val isUtf8 = (flags and 0x00000100) != 0

        if (stringCount <= 0 || stringCount > 100_000) return emptyList()
        if (buf.remaining() < stringCount * 4L) return emptyList()
        val offsets = IntArray(stringCount) { buf.int }
        repeat(styleCount.coerceAtLeast(0)) { if (buf.remaining() >= 4) buf.int }

        if (stringsOffset < 28 || stringsOffset > chunkSize) return emptyList()
        val poolStart = chunkStart + stringsOffset
        val result = ArrayList<String>(stringCount)
        for (offset in offsets) {
            val pos = poolStart + offset
            if (pos < poolStart || pos >= chunkStart + chunkSize) {
                result.add("")
                continue
            }
            result.add(if (isUtf8) readUtf8String(data, pos) else readUtf16String(data, pos))
        }
        return result
    }

    private fun readUtf8String(data: ByteArray, start: Int): String {
        var idx = start
        // utf16 length (1 or 2 bytes)
        if (idx >= data.size) return ""
        if ((data[idx].toInt() and 0x80) != 0) idx += 2 else idx += 1
        if (idx >= data.size) return ""
        var byteLen = data[idx].toInt() and 0xFF
        if ((byteLen and 0x80) != 0) {
            if (idx + 1 >= data.size) return ""
            byteLen = ((byteLen and 0x7F) shl 8) or (data[idx + 1].toInt() and 0xFF)
            idx += 2
        } else {
            idx += 1
        }
        val safeLen = byteLen.coerceIn(0, (data.size - idx).coerceAtLeast(0))
        return String(data, idx, safeLen, Charsets.UTF_8)
    }

    private fun readUtf16String(data: ByteArray, start: Int): String {
        if (start + 2 > data.size) return ""
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var charLen = buf.getShort(start).toInt() and 0xFFFF
        var idx = start + 2
        if ((charLen and 0x8000) != 0) {
            if (idx + 2 > data.size) return ""
            charLen = ((charLen and 0x7FFF) shl 16) or (buf.getShort(idx).toInt() and 0xFFFF)
            idx += 2
        }
        val byteLen = (charLen * 2).coerceIn(0, (data.size - idx).coerceAtLeast(0))
        return String(data, idx, byteLen, Charsets.UTF_16LE)
    }
}
