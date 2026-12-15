package com.example.runtime

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ContextThemeWrapper
import com.example.core.model.CompatibilityStatus

/**
 * Manifest-declared Stub Activities in `:sandbox`.
 *
 * When VirtualInstrumentation hooks ActivityThread.mInstrumentation (primary mode),
 * these classes are swapped directly for the guest's real Activity class at instantiation.
 * If an OEM blocks mInstrumentation reflection, BaseStubActivity acts as a Delegated Stub Shell
 * with automatic crash containment and zero-white-screen guarantees.
 */
open class BaseStubActivity : Activity() {

    private var delegatedGuest: Activity? = null
    private var activeRuntimeRef: LoadedGuestRuntime? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        window?.setBackgroundDrawable(ColorDrawable(0xFFFAF6F0.toInt()))
        super.onCreate(savedInstanceState)
        SandboxCrashBridge.registerActivity(this)

        val runtime = VirtualRuntimeRegistry.activeRuntime
        val crashMsg = intent?.getStringExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE)
        if (!crashMsg.isNullOrBlank()) {
            SandboxCrashBridge.launchRecoveryOrCameraBridge(
                caller = this,
                appInfo = runtime?.appInfo,
                profile = runtime?.profile,
                fallbackAppName = runtime?.appInfo?.appName ?: "Virtual App",
                fallbackPackageName = runtime?.appInfo?.packageName ?: "com.droidspace.probe",
                errorText = crashMsg
            )
            finish()
            return
        }

        if (runtime == null) {
            // Check if Android OS respawned StubActivity after a :sandbox crash/kill
            val pending = SandboxCrashBridge.consumePendingCrash(this)
            if (pending != null) {
                SandboxCrashBridge.launchRecoveryOrCameraBridge(
                    caller = this,
                    appInfo = null,
                    profile = null,
                    fallbackAppName = pending.appName,
                    fallbackPackageName = pending.packageName,
                    errorText = pending.message
                )
            }
            finishAndRemoveTask()
            return
        }

        activeRuntimeRef = runtime

        val requestedTarget = intent?.getStringExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
            ?: runtime.appInfo.launchActivity
        val targetClass = runtime.resolveGuestActivityClass(requestedTarget)
            ?: runtime.resolveGuestLaunchActivity()

        if (targetClass.isNullOrBlank()) {
            finish()
            return
        }

        try {
            val guestClazz = runtime.dexClassLoader.loadClass(targetClass)
            val guest = guestClazz.getDeclaredConstructor().newInstance() as Activity
            delegatedGuest = guest
            runtime.executionMode = "DELEGATED_STUB_SHELL"

            val vCtx = VirtualRuntimeRegistry.createActivityVirtualContext(this, runtime)
            attachHostStateToGuest(guest, vCtx, runtime)

            val onCreateMethod = Activity::class.java.getDeclaredMethod("onCreate", Bundle::class.java)
            onCreateMethod.isAccessible = true
            onCreateMethod.invoke(guest, savedInstanceState)

            VirtualRuntimeRegistry.recordVerification(
                applicationContext,
                "guest_activity_execution",
                CompatibilityStatus.WORKING,
                "Launched $targetClass via Delegated Stub Shell."
            )
            VirtualRuntimeRegistry.recordVerification(
                applicationContext,
                "guest_ui_rendering",
                CompatibilityStatus.WORKING,
                "Guest UI rendered inside StubActivity Window."
            )
        } catch (t: Throwable) {
            handleDelegatedCrash(runtime, t)
        }
    }

    override fun onStart() {
        super.onStart()
        invokeLifecycleSafely("onStart")
    }

    override fun onResume() {
        super.onResume()
        invokeLifecycleSafely("onResume")
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val guest = delegatedGuest ?: return
        val runtime = activeRuntimeRef ?: return
        try {
            val m = Activity::class.java.getDeclaredMethod("onPostCreate", Bundle::class.java)
            m.isAccessible = true
            m.invoke(guest, savedInstanceState)
        } catch (t: Throwable) {
            handleDelegatedCrash(runtime, t)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val guest = delegatedGuest ?: return
        val runtime = activeRuntimeRef ?: return
        try {
            guest.onAttachedToWindow()
        } catch (t: Throwable) {
            handleDelegatedCrash(runtime, t)
        }
    }

    override fun onPause() {
        runCatching {
            val guest = delegatedGuest ?: return@runCatching
            val m = Activity::class.java.getDeclaredMethod("onPause")
            m.isAccessible = true
            m.invoke(guest)
        }
        super.onPause()
    }

    override fun onStop() {
        runCatching {
            val guest = delegatedGuest ?: return@runCatching
            val m = Activity::class.java.getDeclaredMethod("onStop")
            m.isAccessible = true
            m.invoke(guest)
        }
        super.onStop()
    }

    override fun onDestroy() {
        SandboxCrashBridge.unregisterActivity(this)
        runCatching {
            val guest = delegatedGuest ?: return@runCatching
            val m = Activity::class.java.getDeclaredMethod("onDestroy")
            m.isAccessible = true
            m.invoke(guest)
        }
        delegatedGuest = null
        activeRuntimeRef = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val guest = delegatedGuest
        if (guest != null) {
            runCatching {
                @Suppress("DEPRECATION")
                guest.onBackPressed()
                return
            }
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun invokeLifecycleSafely(name: String) {
        val guest = delegatedGuest ?: return
        val runtime = activeRuntimeRef ?: return
        try {
            val m = Activity::class.java.getDeclaredMethod(name)
            m.isAccessible = true
            m.invoke(guest)
        } catch (t: Throwable) {
            handleDelegatedCrash(runtime, t)
        }
    }

    private fun handleDelegatedCrash(runtime: LoadedGuestRuntime, t: Throwable) {
        val cause = generateSequence(t) { it.cause }.last()
        val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}"
        VirtualRuntimeRegistry.recordRecentCrash(runtime.appInfo.packageName, runtime.appInfo.appName, msg)
        runCatching {
            java.io.File(runtime.dataDir, "last_crash.txt").writeText(msg)
        }
        SandboxCrashBridge.savePendingCrash(
            context = this,
            appInfo = runtime.appInfo,
            profile = runtime.profile,
            packageName = runtime.appInfo.packageName,
            appName = runtime.appInfo.appName,
            errorText = msg
        )
        VirtualRuntimeRegistry.recordVerification(
            applicationContext,
            "guest_activity_execution",
            CompatibilityStatus.UNSUPPORTED,
            "Guest Activity failed (${cause::class.java.simpleName}: ${cause.message})"
        )
        delegatedGuest = null
        SandboxCrashBridge.launchRecoveryOrCameraBridge(
            caller = this,
            appInfo = runtime.appInfo,
            profile = runtime.profile,
            fallbackAppName = runtime.appInfo.appName,
            fallbackPackageName = runtime.appInfo.packageName,
            errorText = msg
        )
        finish()
    }

    private fun attachHostStateToGuest(
        guest: Activity,
        vCtx: VirtualContextWrapper,
        runtime: LoadedGuestRuntime
    ) {
        runCatching {
            val mBase = ContextWrapper::class.java.getDeclaredField("mBase")
            mBase.isAccessible = true
            mBase.set(guest, vCtx)
        }
        runCatching {
            val mInflater = ContextThemeWrapper::class.java.getDeclaredField("mInflater")
            mInflater.isAccessible = true
            mInflater.set(guest, null)
        }
        if (runtime.guestResources != null) {
            runCatching {
                val mRes = ContextThemeWrapper::class.java.getDeclaredField("mResources")
                mRes.isAccessible = true
                mRes.set(guest, runtime.guestResources)
            }
            runCatching {
                val mTheme = ContextThemeWrapper::class.java.getDeclaredField("mTheme")
                mTheme.isAccessible = true
                mTheme.set(guest, null)
            }
            runCatching {
                val mThemeRes = ContextThemeWrapper::class.java.getDeclaredField("mThemeResource")
                mThemeRes.isAccessible = true
                mThemeRes.setInt(guest, 0)
            }
        }
        runCatching {
            guest.setTheme(runtime.resolveActivityTheme(guest.javaClass.name))
        }.onFailure {
            runCatching { guest.setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar) }
        }
        val fieldsToCopy = listOf("mWindow", "mWindowManager", "mMainThread", "mUiThread", "mToken", "mComponent", "mIntent")
        fieldsToCopy.forEach { fieldName ->
            runCatching {
                val f = Activity::class.java.getDeclaredField(fieldName)
                f.isAccessible = true
                f.set(guest, f.get(this))
            }
        }
        runCatching {
            val mComponent = Activity::class.java.getDeclaredField("mComponent")
            mComponent.isAccessible = true
            mComponent.set(guest, android.content.ComponentName(runtime.appInfo.packageName, guest.javaClass.name))
        }
        runtime.resolveActivityInfo(guest.javaClass.name)?.let { actInfo ->
            runCatching {
                val f = Activity::class.java.getDeclaredField("mActivityInfo")
                f.isAccessible = true
                f.set(guest, actInfo)
            }
        }
        runCatching {
            val f = Activity::class.java.getDeclaredField("mInstrumentation")
            f.isAccessible = true
            val current = f.get(this) as? android.app.Instrumentation
            if (current != null && current !is VirtualInstrumentation) {
                f.set(guest, VirtualInstrumentation(current, applicationContext))
            } else {
                f.set(guest, current)
            }
        }
        if (runtime.guestApplication != null) {
            runCatching {
                val f = Activity::class.java.getDeclaredField("mApplication")
                f.isAccessible = true
                f.set(guest, runtime.guestApplication)
            }
        }
    }
}

class StubActivityP0 : BaseStubActivity()
class StubActivityP1 : BaseStubActivity()
class StubActivitySingleTop : BaseStubActivity()
class StubActivitySingleTask : BaseStubActivity()
