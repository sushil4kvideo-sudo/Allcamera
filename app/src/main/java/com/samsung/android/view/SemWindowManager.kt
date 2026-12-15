package com.samsung.android.view

import android.view.View

/**
 * Compatibility shim for Samsung `SemWindowManager` inside `:sandbox`.
 */
class SemWindowManager private constructor() {

    fun getSupportsFlexMode(): Boolean = false

    fun isFolded(): Boolean = false

    fun setDeadZone(view: View?, left: Int, top: Int, right: Int, bottom: Int) = Unit

    fun isSystemKeyEventRequested(keyCode: Int, componentName: android.content.ComponentName?): Boolean = false

    fun requestSystemKeyEvent(keyCode: Int, componentName: android.content.ComponentName?, request: Boolean): Boolean = false

    companion object {
        @JvmStatic
        private val instance = SemWindowManager()

        @JvmStatic
        fun getInstance(): SemWindowManager = instance
    }
}
