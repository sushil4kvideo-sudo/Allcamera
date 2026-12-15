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
                return try {
                    val guestClazz = runtime.dexClassLoader.loadClass(targetClass)
                    val activity = guestClazz.getDeclaredConstructor().newInstance() as Activity
                    runtime.instrumentationActive = true
                    runtime.executionMode = "INSTRUMENTATION_NATIVE_WINDOW"
                    activity
                } catch (t: Throwable) {
                    val cause = generateSequence(t) { it.cause }.last()
                    val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}"
                    recordGuestCrash(runtime, msg, "Instantiation failed for $targetClass: ${cause::class.java.simpleName}")
                    intent?.putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE, msg)
                    base.newActivity(cl, className, intent)
                }
            }
        }
        return base.newActivity(cl, className, intent)
    }

    override fun callActivityOnCreate(activity: Activity?, icicle: Bundle?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        val isGuest = activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader
        if (isGuest && activity != null && runtime != null) {
            patchGuestActivityContext(activity, runtime)
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_activity_execution",
                CompatibilityStatus.WORKING,
                "Launched ${activity.javaClass.name} via VirtualInstrumentation native Activity Window."
            )
            try {
                base.callActivityOnCreate(activity, icicle)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t)
            }
            return
        }
        base.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnCreate(
        activity: Activity?,
        icicle: Bundle?,
        persistentState: android.os.PersistableBundle?
    ) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        val isGuest = activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader
        if (isGuest && activity != null && runtime != null) {
            patchGuestActivityContext(activity, runtime)
            try {
                base.callActivityOnCreate(activity, icicle, persistentState)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t)
            }
            return
        }
        base.callActivityOnCreate(activity, icicle, persistentState)
    }

    override fun callActivityOnStart(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity)
                return
            }
            try {
                base.callActivityOnStart(activity)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t)
            }
            return
        }
        base.callActivityOnStart(activity)
    }

    override fun callActivityOnResume(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (activity != null && runtime != null && activity.javaClass.classLoader === runtime.dexClassLoader) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity)
                return
            }
            try {
                base.callActivityOnResume(activity)
                VirtualRuntimeRegistry.recordVerification(
                    appContext,
                    "guest_ui_rendering",
                    CompatibilityStatus.WORKING,
                    "Guest UI active & resumed for ${activity.javaClass.simpleName} (${runtime.profile.name})."
                )
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t)
            }
            return
        }
        base.callActivityOnResume(activity)
    }

    override fun callActivityOnPause(activity: Activity?) {
        base.callActivityOnPause(activity)
    }

    override fun callActivityOnStop(activity: Activity?) {
        base.callActivityOnStop(activity)
    }

    override fun callActivityOnDestroy(activity: Activity?) {
        base.callActivityOnDestroy(activity)
    }

    override fun callActivityOnRestart(activity: Activity?) {
        base.callActivityOnRestart(activity)
    }

    override fun callActivityOnNewIntent(activity: Activity?, intent: Intent?) {
        base.callActivityOnNewIntent(activity, intent)
    }

    override fun callActivityOnSaveInstanceState(activity: Activity, outState: Bundle) {
        base.callActivityOnSaveInstanceState(activity, outState)
    }

    override fun callActivityOnRestoreInstanceState(activity: Activity, savedInstanceState: Bundle) {
        base.callActivityOnRestoreInstanceState(activity, savedInstanceState)
    }

    override fun onException(obj: Any?, e: Throwable?): Boolean {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (e != null && runtime != null && obj != null && obj.javaClass.classLoader === runtime.dexClassLoader) {
            if (obj is Activity) {
                handleGuestLifecycleCrash(obj, runtime, e)
                return true
            }
            val cause = generateSequence(e) { it.cause }.last()
            val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}"
            recordGuestCrash(runtime, msg, "Guest runtime exception: ${cause::class.java.simpleName}")
            launchCrashRecoveryScreen(appContext, runtime, msg)
            return true
        }
        return base.onException(obj, e)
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
        val method: Method = findExecStartActivityMethod(base.javaClass, Activity::class.java)
            ?: return null
        method.isAccessible = true
        return try {
            method.invoke(base, who, contextThread, token, target, rewritten, requestCode, options) as? ActivityResult
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.cause ?: e
        }
    }

    @Suppress("unused")
    fun execStartActivity(
        who: Context,
        contextThread: IBinder,
        token: IBinder?,
        target: String?,
        intent: Intent,
        requestCode: Int,
        options: Bundle?
    ): ActivityResult? {
        val rewritten = VirtualRuntimeRegistry.rewriteGuestActivityIntent(who, intent)
        val method: Method = findExecStartActivityMethod(base.javaClass, String::class.java)
            ?: return null
        method.isAccessible = true
        return try {
            method.invoke(base, who, contextThread, token, target, rewritten, requestCode, options) as? ActivityResult
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.cause ?: e
        }
    }

    private fun findExecStartActivityMethod(clazz: Class<*>, targetType: Class<*>): Method? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            val found = cur.declaredMethods.firstOrNull {
                it.name == "execStartActivity" &&
                    it.parameterTypes.size == 7 &&
                    it.parameterTypes[3] == targetType
            }
            if (found != null) return found
            cur = cur.superclass
        }
        return null
    }

    private fun handleGuestLifecycleCrash(activity: Activity, runtime: LoadedGuestRuntime, t: Throwable) {
        VirtualRuntimeRegistry.markActivityCrashed(activity)
        markActivityCalled(activity)
        val cause = generateSequence(t) { it.cause }.last()
        val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}"
        recordGuestCrash(runtime, msg, "Launch failed for ${runtime.appInfo.packageName}: ${cause::class.java.simpleName}: ${cause.message}")
        renderInlineCrashView(activity, runtime, msg)
        val launched = launchCrashRecoveryScreen(activity, runtime, msg)
        if (launched) {
            runCatching { activity.finish() }
        }
    }

    private fun markActivityCalled(activity: Activity) {
        runCatching {
            val f = Activity::class.java.getDeclaredField("mCalled")
            f.isAccessible = true
            f.setBoolean(activity, true)
        }
    }

    private fun renderInlineCrashView(activity: Activity, runtime: LoadedGuestRuntime, msg: String) {
        runCatching {
            val root = android.widget.ScrollView(appContext).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#FAF6F0"))
            }
            val col = android.widget.LinearLayout(appContext).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(48, 96, 48, 48)
            }
            val title = android.widget.TextView(appContext).apply {
                text = "CRASH DIAGNOSIS (${runtime.appInfo.appName})"
                textSize = 17f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(android.graphics.Color.parseColor("#B33A2E"))
            }
            val copyReport = com.example.core.model.CrashDiagnosisFormatter.formatForAi(
                com.example.core.model.CrashDiagnosisReport(
                    id = runtime.appInfo.id,
                    appName = runtime.appInfo.appName,
                    packageName = runtime.appInfo.packageName,
                    deviceProfileName = runtime.profile.name,
                    virtualDeviceModel = "${runtime.profile.manufacturer} ${runtime.profile.model}",
                    errorHeadline = com.example.core.model.CrashDiagnosisFormatter.extractHeadline(msg),
                    stackTrace = msg,
                    missingDeps = runtime.appInfo.missingFrameworkDeps,
                    dataDir = runtime.dataDir.absolutePath
                )
            )
            val copyBtn = android.widget.Button(appContext).apply {
                text = "Copy Error Log for AI"
                setBackgroundColor(android.graphics.Color.parseColor("#6F4E37"))
                setTextColor(android.graphics.Color.WHITE)
                setOnClickListener {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("DroidSpace Crash Diagnosis", copyReport))
                    text = "Copied for AI"
                }
            }
            val closeBtn = android.widget.Button(appContext).apply {
                text = "Close"
                setOnClickListener { activity.finish() }
            }
            val body = android.widget.TextView(appContext).apply {
                text = msg.take(3500)
                textSize = 12f
                setTextColor(android.graphics.Color.parseColor("#231914"))
                setPadding(0, 24, 0, 24)
            }
            col.addView(title)
            col.addView(copyBtn)
            col.addView(closeBtn)
            col.addView(body)
            root.addView(col)
            activity.setContentView(root)
        }
    }

    private fun recordGuestCrash(runtime: LoadedGuestRuntime, fullTrace: String, summary: String) {
        VirtualRuntimeRegistry.recordRecentCrash(runtime.appInfo.packageName, runtime.appInfo.appName, fullTrace)
        runCatching {
            java.io.File(runtime.dataDir, "last_crash.txt").writeText(fullTrace)
        }
        VirtualRuntimeRegistry.recordVerification(
            appContext,
            "guest_activity_execution",
            CompatibilityStatus.UNSUPPORTED,
            summary
        )
    }

    private fun launchCrashRecoveryScreen(caller: Context, runtime: LoadedGuestRuntime, msg: String): Boolean {
        val errIntent = Intent(caller, VirtualContainerActivity::class.java).apply {
            if (caller !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(VirtualContainerActivity.EXTRA_CRASH_ONLY_MESSAGE, msg)
            putExtra(VirtualContainerActivity.EXTRA_APP_NAME, runtime.appInfo.appName)
            putExtra(VirtualContainerActivity.EXTRA_PACKAGE_NAME, runtime.appInfo.packageName)
        }
        return runCatching {
            caller.startActivity(errIntent)
            true
        }.getOrDefault(false)
    }

    private fun patchGuestActivityContext(activity: Activity, runtime: LoadedGuestRuntime) {
        val rawBase = activity.baseContext
        if (rawBase is VirtualContextWrapper) return
        val vCtx = VirtualRuntimeRegistry.createActivityVirtualContext(rawBase, runtime)

        // 1. Patch ContextWrapper.mBase -> VirtualContextWrapper
        runCatching {
            val mBaseField = ContextWrapper::class.java.getDeclaredField("mBase")
            mBaseField.isAccessible = true
            mBaseField.set(activity, vCtx)
        }

        // 2. Reset ContextThemeWrapper.mInflater so LayoutInflater is never bound to stale host ContextImpl
        runCatching {
            val mInflaterField = ContextThemeWrapper::class.java.getDeclaredField("mInflater")
            mInflaterField.isAccessible = true
            mInflaterField.set(activity, null)
        }

        // 3. Patch ContextThemeWrapper.mResources, mTheme, mThemeResource independently
        // (On Android 14-16 some fields may be hidden-API gated; isolating each ensures setTheme() always runs!)
        if (runtime.guestResources != null) {
            runCatching {
                val mResField = ContextThemeWrapper::class.java.getDeclaredField("mResources")
                mResField.isAccessible = true
                mResField.set(activity, runtime.guestResources)
            }
            runCatching {
                val mThemeField = ContextThemeWrapper::class.java.getDeclaredField("mTheme")
                mThemeField.isAccessible = true
                mThemeField.set(activity, null)
            }
            runCatching {
                val mThemeResField = ContextThemeWrapper::class.java.getDeclaredField("mThemeResource")
                mThemeResField.isAccessible = true
                mThemeResField.setInt(activity, 0)
            }
        }

        val guestThemeRes = runtime.resolveActivityTheme(activity.javaClass.name)
        runCatching {
            activity.setTheme(guestThemeRes)
        }

        // 4. Refresh PhoneWindow's cached LayoutInflater & mWindowStyle
        runCatching {
            val window = activity.window
            if (window != null) {
                runCatching {
                    val mInflaterField = window.javaClass.getDeclaredField("mLayoutInflater")
                    mInflaterField.isAccessible = true
                    mInflaterField.set(window, android.view.LayoutInflater.from(vCtx).cloneInContext(activity))
                }
                runCatching {
                    val mStyleField = android.view.Window::class.java.getDeclaredField("mWindowStyle")
                    mStyleField.isAccessible = true
                    mStyleField.set(window, null)
                }
            }
        }

        // 5. Patch Activity.mComponent & Activity.mActivityInfo to guest component metadata
        runCatching {
            val mComponentField = Activity::class.java.getDeclaredField("mComponent")
            mComponentField.isAccessible = true
            mComponentField.set(
                activity,
                android.content.ComponentName(runtime.appInfo.packageName, activity.javaClass.name)
            )
        }
        runtime.resolveActivityInfo(activity.javaClass.name)?.let { guestActInfo ->
            runCatching {
                val mActInfoField = Activity::class.java.getDeclaredField("mActivityInfo")
                mActInfoField.isAccessible = true
                mActInfoField.set(activity, guestActInfo)
            }
        }

        // 6. Attach instantiated guest Application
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
