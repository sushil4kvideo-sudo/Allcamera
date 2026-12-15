package com.example.runtime

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.IBinder
import android.os.PersistableBundle
import android.view.ContextThemeWrapper
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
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

    private enum class LifecyclePhase {
        CREATE, START, RESUME, POST_CREATE, POST_RESUME, PAUSE, STOP, DESTROY, RESTART, NEW_INTENT, SAVE_STATE, RESTORE_STATE
    }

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
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            SandboxCrashBridge.registerActivity(activity)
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
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.CREATE)
            }
            return
        }
        base.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnCreate(
        activity: Activity?,
        icicle: Bundle?,
        persistentState: PersistableBundle?
    ) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            SandboxCrashBridge.registerActivity(activity)
            patchGuestActivityContext(activity, runtime)
            try {
                base.callActivityOnCreate(activity, icicle, persistentState)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.CREATE)
            }
            return
        }
        base.callActivityOnCreate(activity, icicle, persistentState)
    }

    override fun callActivityOnStart(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.START)
                return
            }
            try {
                base.callActivityOnStart(activity)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.START)
            }
            return
        }
        base.callActivityOnStart(activity)
    }

    override fun callActivityOnResume(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.RESUME)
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
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.RESUME)
            }
            return
        }
        base.callActivityOnResume(activity)
    }

    override fun callActivityOnPostCreate(activity: Activity, savedInstanceState: Bundle?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.POST_CREATE)
                return
            }
            try {
                base.callActivityOnPostCreate(activity, savedInstanceState)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.POST_CREATE)
            }
            return
        }
        base.callActivityOnPostCreate(activity, savedInstanceState)
    }

    override fun callActivityOnPostCreate(
        activity: Activity,
        savedInstanceState: Bundle?,
        persistentState: PersistableBundle?
    ) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.POST_CREATE)
                return
            }
            try {
                base.callActivityOnPostCreate(activity, savedInstanceState, persistentState)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.POST_CREATE)
            }
            return
        }
        base.callActivityOnPostCreate(activity, savedInstanceState, persistentState)
    }

    override fun callActivityOnPause(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.PAUSE)
                return
            }
            runCatching { base.callActivityOnPause(activity) }
                .onFailure { markActivityCalled(activity, LifecyclePhase.PAUSE) }
            return
        }
        base.callActivityOnPause(activity)
    }

    override fun callActivityOnStop(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.STOP)
                return
            }
            runCatching { base.callActivityOnStop(activity) }
                .onFailure { markActivityCalled(activity, LifecyclePhase.STOP) }
            return
        }
        base.callActivityOnStop(activity)
    }

    override fun callActivityOnDestroy(activity: Activity?) {
        if (activity != null) SandboxCrashBridge.unregisterActivity(activity)
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.DESTROY)
                return
            }
            runCatching { base.callActivityOnDestroy(activity) }
                .onFailure { markActivityCalled(activity, LifecyclePhase.DESTROY) }
            return
        }
        base.callActivityOnDestroy(activity)
    }

    override fun callActivityOnRestart(activity: Activity?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) {
                markActivityCalled(activity, LifecyclePhase.RESTART)
                return
            }
            try {
                base.callActivityOnRestart(activity)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.RESTART)
            }
            return
        }
        base.callActivityOnRestart(activity)
    }

    override fun callActivityOnNewIntent(activity: Activity?, intent: Intent?) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && activity != null && runtime != null) {
            if (VirtualRuntimeRegistry.isActivityCrashed(activity)) return
            try {
                base.callActivityOnNewIntent(activity, intent)
            } catch (t: Throwable) {
                handleGuestLifecycleCrash(activity, runtime, t, LifecyclePhase.NEW_INTENT)
            }
            return
        }
        base.callActivityOnNewIntent(activity, intent)
    }

    override fun callActivityOnSaveInstanceState(activity: Activity, outState: Bundle) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && VirtualRuntimeRegistry.isActivityCrashed(activity)) {
            return
        }
        runCatching { base.callActivityOnSaveInstanceState(activity, outState) }
    }

    override fun callActivityOnRestoreInstanceState(activity: Activity, savedInstanceState: Bundle) {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (VirtualRuntimeRegistry.belongsToGuestRuntime(activity, runtime) && VirtualRuntimeRegistry.isActivityCrashed(activity)) {
            return
        }
        runCatching { base.callActivityOnRestoreInstanceState(activity, savedInstanceState) }
    }

    override fun onException(obj: Any?, e: Throwable?): Boolean {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (e != null && runtime != null && obj != null) {
            val isGuestObj = obj.javaClass.classLoader === runtime.dexClassLoader ||
                (obj is Activity && VirtualRuntimeRegistry.belongsToGuestRuntime(obj, runtime))
            if (isGuestObj) {
                if (obj is Activity) {
                    handleGuestLifecycleCrash(obj, runtime, e, LifecyclePhase.CREATE)
                    return true
                }
                val cause = generateSequence(e) { it.cause }.last()
                val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${cause.stackTraceToString()}"
                recordGuestCrash(runtime, msg, "Guest runtime exception: ${cause::class.java.simpleName}")
                SandboxCrashBridge.launchRecoveryOrCameraBridge(
                    caller = SandboxCrashBridge.topResumedOrActiveActivity() ?: appContext,
                    appInfo = runtime.appInfo,
                    profile = runtime.profile,
                    fallbackAppName = runtime.appInfo.appName,
                    fallbackPackageName = runtime.appInfo.packageName,
                    errorText = msg
                )
                return true
            }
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

    private fun handleGuestLifecycleCrash(
        activity: Activity,
        runtime: LoadedGuestRuntime,
        t: Throwable,
        phase: LifecyclePhase
    ) {
        VirtualRuntimeRegistry.markActivityCrashed(activity)
        markActivityCalled(activity, phase)

        val cause = generateSequence(t) { it.cause }.last()
        val msg = "${cause::class.java.simpleName}: ${cause.message}\n\n${t.stackTraceToString()}"
        recordGuestCrash(runtime, msg, "Launch failed for ${runtime.appInfo.packageName}: ${cause::class.java.simpleName}: ${cause.message}")

        renderSafeDecorFallback(activity, runtime, msg)

        val launched = SandboxCrashBridge.launchRecoveryOrCameraBridge(
            caller = activity,
            appInfo = runtime.appInfo,
            profile = runtime.profile,
            fallbackAppName = runtime.appInfo.appName,
            fallbackPackageName = runtime.appInfo.packageName,
            errorText = msg
        )
        if (launched) {
            runCatching { activity.finish() }
        }
    }

    /**
     * Marks Android's internal Activity.mCalled flag = true legally on Android 14-16 without
     * relying solely on hidden field reflection, preventing SuperNotCalledException from masking
     * the genuine guest crash cause.
     */
    private fun markActivityCalled(activity: Activity, phase: LifecyclePhase) {
        val fieldSet = runCatching {
            val f = Activity::class.java.getDeclaredField("mCalled")
            f.isAccessible = true
            f.setBoolean(activity, true)
            true
        }.getOrDefault(false)

        if (fieldSet) return

        runCatching {
            when (phase) {
                LifecyclePhase.CREATE -> {
                    val m = Activity::class.java.getDeclaredMethod("onCreate", Bundle::class.java)
                    m.isAccessible = true
                    m.invoke(activity, null)
                }
                LifecyclePhase.START -> {
                    val m = Activity::class.java.getDeclaredMethod("onStart")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.RESUME -> {
                    val m = Activity::class.java.getDeclaredMethod("onResume")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.POST_CREATE -> {
                    val m = Activity::class.java.getDeclaredMethod("onPostCreate", Bundle::class.java)
                    m.isAccessible = true
                    m.invoke(activity, null)
                }
                LifecyclePhase.POST_RESUME -> {
                    val m = Activity::class.java.getDeclaredMethod("onPostResume")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.PAUSE -> {
                    val m = Activity::class.java.getDeclaredMethod("onPause")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.STOP -> {
                    val m = Activity::class.java.getDeclaredMethod("onStop")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.DESTROY -> {
                    val m = Activity::class.java.getDeclaredMethod("onDestroy")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.RESTART -> {
                    val m = Activity::class.java.getDeclaredMethod("onRestart")
                    m.isAccessible = true
                    m.invoke(activity)
                }
                LifecyclePhase.NEW_INTENT,
                LifecyclePhase.SAVE_STATE,
                LifecyclePhase.RESTORE_STATE -> Unit
            }
        }
    }

    /**
     * Paints a Cream/Brown fallback directly into Window/DecorView without touching AppCompatDelegate
     * (which may be the broken component), guaranteeing zero blank white frames before transition.
     */
    private fun renderSafeDecorFallback(activity: Activity, runtime: LoadedGuestRuntime, msg: String) {
        runCatching {
            activity.window?.setBackgroundDrawable(ColorDrawable(0xFFFAF6F0.toInt()))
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
            val copyReport = CrashDiagnosisFormatter.formatForAi(
                CrashDiagnosisReport(
                    id = runtime.appInfo.id,
                    appName = runtime.appInfo.appName,
                    packageName = runtime.appInfo.packageName,
                    deviceProfileName = runtime.profile.name,
                    virtualDeviceModel = "${runtime.profile.manufacturer} ${runtime.profile.model}",
                    errorHeadline = CrashDiagnosisFormatter.extractHeadline(msg),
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

            val contentGroup = activity.window?.decorView?.findViewById<android.view.ViewGroup>(android.R.id.content)
            if (contentGroup != null) {
                contentGroup.removeAllViews()
                contentGroup.addView(root)
            } else {
                activity.setContentView(root)
            }
        }
    }

    private fun recordGuestCrash(runtime: LoadedGuestRuntime, fullTrace: String, summary: String) {
        VirtualRuntimeRegistry.recordRecentCrash(runtime.appInfo.packageName, runtime.appInfo.appName, fullTrace)
        runCatching {
            java.io.File(runtime.dataDir, "last_crash.txt").writeText(fullTrace)
        }
        SandboxCrashBridge.savePendingCrash(
            context = appContext,
            appInfo = runtime.appInfo,
            profile = runtime.profile,
            packageName = runtime.appInfo.packageName,
            appName = runtime.appInfo.appName,
            errorText = fullTrace
        )
        VirtualRuntimeRegistry.recordVerification(
            appContext,
            "guest_activity_execution",
            CompatibilityStatus.UNSUPPORTED,
            summary
        )
    }

    private fun patchGuestActivityContext(activity: Activity, runtime: LoadedGuestRuntime) {
        val rawBase = activity.baseContext
        if (rawBase is VirtualContextWrapper) return
        val vCtx = VirtualRuntimeRegistry.createActivityVirtualContext(rawBase, runtime)

        // Ensure window never starts blank stark white
        runCatching {
            activity.window?.setBackgroundDrawable(ColorDrawable(0xFFFAF6F0.toInt()))
        }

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
        }.onFailure {
            runCatching { activity.setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar) }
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
                val root = generateSequence(failure) { it.cause }.last()
                lastInstallFailure = "${root.javaClass.simpleName}: ${root.message ?: "No error message"}"
                installed = false
                false
            }
        }
    }
}
