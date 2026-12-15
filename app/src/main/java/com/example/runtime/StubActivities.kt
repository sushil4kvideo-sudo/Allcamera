package com.example.runtime

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.view.ContextThemeWrapper
import com.example.core.model.CompatibilityStatus

/**
 * Manifest-declared Stub Activities in `:sandbox`.
 *
 * When VirtualInstrumentation hooks ActivityThread.mInstrumentation (primary mode),
 * these classes are swapped directly for the guest's real Activity class at instantiation.
 * If an OEM blocks mInstrumentation reflection, BaseStubActivity automatically acts as a
 * HostDelegatedActivity shell, forwarding Window, Context, Resources, and lifecycle callbacks
 * directly to the guest Activity instance.
 */
open class BaseStubActivity : Activity() {

    private var delegatedGuest: Activity? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val runtime = VirtualRuntimeRegistry.activeRuntime
        val crashMsg = intent?.getStringExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE)
        if (!crashMsg.isNullOrBlank()) {
            val errIntent = Intent(this, VirtualContainerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE, crashMsg)
                putExtra(VirtualContainerActivity.EXTRA_APP_NAME, runtime?.appInfo?.appName ?: "Virtual App")
                putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, runtime?.appInfo?.packageName ?: "com.droidspace.probe")
            }
            startActivity(errIntent)
            finish()
            return
        }

        if (runtime == null) {
            finish()
            return
        }

        // If Android created the StubActivity directly (Instrumentation hook unavailable),
        // delegate Window & lifecycle to the real guest Activity class.
        val targetClass = intent?.getStringExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
            ?: runtime.appInfo.launchActivity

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
            val cause = t.cause ?: t
            VirtualRuntimeRegistry.recordVerification(
                applicationContext,
                "guest_activity_execution",
                CompatibilityStatus.UNSUPPORTED,
                "Guest Activity failed (${cause::class.java.simpleName}: ${cause.message})"
            )
            val errIntent = Intent(this, VirtualContainerActivity::class.java).apply {
                putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE, "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}")
                putExtra(VirtualContainerActivity.EXTRA_APP_NAME, runtime.appInfo.appName)
                putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, runtime.appInfo.packageName)
            }
            startActivity(errIntent)
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        invokeLifecycle("onStart")
    }

    override fun onResume() {
        super.onResume()
        invokeLifecycle("onResume")
    }

    override fun onPause() {
        invokeLifecycle("onPause")
        super.onPause()
    }

    override fun onStop() {
        invokeLifecycle("onStop")
        super.onStop()
    }

    override fun onDestroy() {
        invokeLifecycle("onDestroy")
        delegatedGuest = null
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

    private fun invokeLifecycle(name: String) {
        val guest = delegatedGuest ?: return
        runCatching {
            val m = Activity::class.java.getDeclaredMethod(name)
            m.isAccessible = true
            m.invoke(guest)
        }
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
