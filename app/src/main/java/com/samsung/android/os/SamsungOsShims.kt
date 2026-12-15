package com.samsung.android.os

import android.content.Context

/**
 * Compatibility shims for Samsung performance & DVFS framework classes inside `:sandbox`.
 */
object SemPerfManager {
    @JvmStatic
    fun onSmoothScrollEvent(enable: Boolean) = Unit

    @JvmStatic
    fun sendCommandToSsrm(type: String?, value: String?) = Unit
}

open class SemDvfsManager protected constructor() {
    open fun acquire() = Unit
    open fun acquire(timeout: Int) = Unit
    open fun acquire(pkg: String?) = Unit
    open fun release() = Unit
    open fun addResourceValue(type: Int, value: Int) = Unit
    open fun setHint(hint: Int) = Unit
    open fun getSupportedFrequency(): IntArray? = null

    companion object {
        @JvmStatic
        fun createInstance(context: Context?, tag: String?, type: Int): SemDvfsManager = object : SemDvfsManager() {}

        @JvmStatic
        fun createInstance(context: Context?, tag: String?): SemDvfsManager = object : SemDvfsManager() {}
    }
}
