package com.example.runtime

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.view.ContextThemeWrapper
import com.example.core.model.CompatibilityStatus
import java.lang.reflect.Method

/**
 * Hooks ActivityThread.mInstrumentation in `:sandbox` to intercept StubActivity launches,
 * instantiate the real guest Activity via its DexClassLoader, attach VirtualContextWrapper +
 * guest Resources/Application, and intercept internal startActivity() transitions.
 */
class VirtualInstrumentation(
    private val base: Instrumentation,
    private val appContext: Context
) : Instrumentation() {

    override fun newActivity(cl: ClassLoader?, className: String?, intent: Intent?): Activity {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (runtime != null && className != null && VirtualRuntimeRegistry.isStubActivity(className)) {
            val targetClass = intent?.getStringExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
                ?: runtime.appInfo.launchActivity
            if (!targetClass.isNullOrBlank()) {
                val guestClazz = runtime.dexClassLoader.loadClass(targetClass)
                val activity = guestClazz.getDeclaredConstructor().newInstance() as Activity
                runtime.instrumentationActive = true
                runtime.executionMode = "INSTRUMENTATION_NATIVE_WINDOW"
                return activity
            }
        }
        return base.newActivity(cl, className, intent)
    }

    override fun callActivityOnCreate(activity: Activity?, icicle: Bundle?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader) {
            patchGuestActivityContext(activity, runtime)
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_activity_execution",
                CompatibilityStatus.WORKING,
                "Launched ${activity.javaClass.name} via VirtualInstrumentation native Activity Window."
            )
        }
        base.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnResume(activity: Activity?) {
        super.callActivityOnResume(activity)
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader) {
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_ui_rendering",
                CompatibilityStatus.WORKING,
                "Guest UI active & resumed for ${activity.javaClass.simpleName} (${runtime.profile.name})."
            )
        }
    }

    /**
     * Intercepts Activity.startActivity() calls coming from inside the guest Activity
     * (e.g. GuestMainActivity -> GuestSettingsActivity) and routes them to a manifest-declared StubActivity.
     */
    @Suppress("unused")
    fun execStartActivity(
        who: Context,
        contextThread: IBinder,
        token: IBinder?,
        target: Activity?,
        intent: Intent,
        requestCode: Int,
        options: Bundle?
    ): ActivityResult? {
        val rewritten = VirtualRuntimeRegistry.rewriteGuestActivityIntent(who, intent)
        val method: Method = findExecStartActivityMethod(base.javaClass)
            ?: return null
        method.isAccessible = true
        return method.invoke(base, who, contextThread, token, target, rewritten, requestCode, options) as? ActivityResult
    }

    private fun findExecStartActivityMethod(clazz: Class<*>): Method? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            val found = cur.declaredMethods.firstOrNull {
                it.name == "execStartActivity" && it.parameterTypes.size == 7
            }
            if (found != null) return found
            cur = cur.superclass
        }
        return null
    }

    private fun patchGuestActivityContext(activity: Activity, runtime: LoadedGuestRuntime) {
        val vCtx = VirtualRuntimeRegistry.createActivityVirtualContext(activity.baseContext, runtime)

        // Patch ContextWrapper.mBase -> VirtualContextWrapper
        runCatching {
            val mBaseField = ContextWrapper::class.java.getDeclaredField("mBase")
            mBaseField.isAccessible = true
            mBaseField.set(activity, vCtx)
        }

        // Patch ContextThemeWrapper.mResources & apply safe Android framework theme so host 0x7f IDs don't collide
        if (runtime.guestResources != null) {
            runCatching {
                val mResField = ContextThemeWrapper::class.java.getDeclaredField("mResources")
                mResField.isAccessible = true
                mResField.set(activity, runtime.guestResources)

                val mThemeField = ContextThemeWrapper::class.java.getDeclaredField("mTheme")
                mThemeField.isAccessible = true
                mThemeField.set(activity, null)

                activity.setTheme(android.R.style.Theme_DeviceDefault)
            }
        }

        // Attach instantiated guest Application
        if (runtime.guestApplication != null) {
            runCatching {
                val mAppField = Activity::class.java.getDeclaredField("mApplication")
                mAppField.isAccessible = true
                mAppField.set(activity, runtime.guestApplication)
            }
        }
    }

    companion object {
        @Volatile
        private var installed = false

        @Volatile
        private var lastInstallFailure: String? = null

        fun installFailureReason(): String = lastInstallFailure
            ?: "Android did not expose the required ActivityThread instrumentation hook."

        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        fun installIfNeeded(context: Context): Boolean {
            if (installed) return true

            return try {
                val atClass = Class.forName("android.app.ActivityThread")
                val currentAtMethod = atClass.getDeclaredMethod("currentActivityThread")
                currentAtMethod.isAccessible = true
                val activityThread = currentAtMethod.invoke(null)
                    ?: error("ActivityThread.currentActivityThread() returned null.")

                val instrumentationField = atClass.getDeclaredField("mInstrumentation")
                instrumentationField.isAccessible = true
                val current = instrumentationField.get(activityThread) as? Instrumentation
                    ?: error("ActivityThread.mInstrumentation is null or unavailable.")

                if (current !is VirtualInstrumentation) {
                    instrumentationField.set(
                        activityThread,
                        VirtualInstrumentation(current, context.applicationContext)
                    )
                }

                check(instrumentationField.get(activityThread) is VirtualInstrumentation) {
                    "Android did not retain the VirtualInstrumentation replacement."
                }

                lastInstallFailure = null
                installed = true
                true
            } catch (failure: Throwable) {
                // This is a non-SDK hook. OEM/Android releases may block it; never report success
                // or continue into an invalid manually attached Activity when installation fails.
                val root = generateSequence(failure) { it.cause }.last()
                lastInstallFailure = "${root.javaClass.simpleName}: ${root.message ?: "No error message"}"
                installed = false
                false
            }
        }
    }
}
