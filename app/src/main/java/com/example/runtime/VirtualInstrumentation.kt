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
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.example.core.model.CompatibilityStatus
import com.example.core.model.CrashDiagnosisFormatter
import com.example.core.model.CrashDiagnosisReport
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hooks ActivityThread.mInstrumentation in `:sandbox` to intercept StubActivity launches,
 * instantiate the real guest Activity via its DexClassLoader, attach VirtualContextWrapper +
 * guest Resources/Application, and intercept internal startActivity() transitions.
 */
class VirtualInstrumentation(
    private val base: Instrumentation,
    private val appContext: Context
) : Instrumentation() {

    private val firstDrawMonitors = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    private enum class LifecyclePhase {
        CREATE, START, RESUME, POST_CREATE, POST_RESUME, PAUSE, STOP, DESTROY, RESTART, NEW_INTENT, SAVE_STATE, RESTORE_STATE
    }

    override fun newActivity(cl: ClassLoader?, className: String?, intent: Intent?): Activity {
        val runtime = VirtualRuntimeRegistry.activeRuntime
        if (runtime != null && className != null && VirtualRuntimeRegistry.isStubActivity(className)) {
            val requestedTarget = intent?.getStringExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY)
                ?: runtime.appInfo.launchActivity
            val targetClass = runtime.resolveGuestActivityClass(requestedTarget)
                ?: runtime.resolveGuestLaunchActivity()
                ?: throw IllegalStateException(
                    "Invalid guest Activity target '" + requestedTarget + "' for " +
                        runtime.appInfo.packageName + ". Declared Activities=" +
                        runtime.appInfo.declaredActivities.joinToString()
                )
            if (!requestedTarget.isNullOrBlank() && requestedTarget != targetClass) {
                VirtualRuntimeRegistry.recordVerification(
                    appContext,
                    "guest_activity_target",
                    CompatibilityStatus.PARTIALLY_WORKING,
                    "Rejected non-guest Activity target '" + requestedTarget +
                        "'; routed to declared guest Activity '" + targetClass + "'."
                )
            }
            if (targetClass.isNotBlank()) {
                intent?.putExtra(VirtualRuntimeRegistry.EXTRA_TARGET_ACTIVITY, targetClass)
                return try {
                    val guestIntent = GuestActivityIntentMapper.toGuestIntent(
                        sourceIntent = intent,
                        guestPackageName = runtime.appInfo.packageName,
                        targetActivity = targetClass
                    )
                    val activity = GuestAppComponentFactory.instantiateActivity(
                        factory = runtime.guestComponentFactory,
                        classLoader = runtime.dexClassLoader,
                        className = targetClass,
                        intent = guestIntent
                    )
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
            try {
                patchGuestActivityContext(activity, runtime)
                VirtualRuntimeRegistry.recordVerification(
                    appContext,
                    "guest_activity_execution",
                    CompatibilityStatus.WORKING,
                    "Attached guest Activity " + activity.javaClass.name + " to its virtual Context and Window."
                )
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
            try {
                patchGuestActivityContext(activity, runtime)
                VirtualRuntimeRegistry.recordVerification(
                    appContext,
                    "guest_activity_execution",
                    CompatibilityStatus.WORKING,
                    "Attached guest Activity " + activity.javaClass.name + " to its virtual Context and Window."
                )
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
                monitorGuestFirstDraw(activity, runtime)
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
        if (activity != null) {
            SandboxCrashBridge.unregisterActivity(activity)
            synchronized(firstDrawMonitors) { firstDrawMonitors.remove(activity) }
        }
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
     * Resume is not proof of a visible UI. Only record guest_ui_rendering as WORKING after the
     * framework reports a real decor draw containing guest content.
     */
    private fun monitorGuestFirstDraw(activity: Activity, runtime: LoadedGuestRuntime) {
        val decor = activity.window?.decorView
        if (decor == null) {
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_ui_rendering",
                CompatibilityStatus.PARTIALLY_WORKING,
                "Guest Activity resumed, but its Window/DecorView is unavailable."
            )
            return
        }
        synchronized(firstDrawMonitors) {
            if (!firstDrawMonitors.add(activity)) return
        }

        val completed = AtomicBoolean(false)
        lateinit var listener: ViewTreeObserver.OnDrawListener
        fun removeListener() {
            runCatching {
                if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnDrawListener(listener)
            }
        }
        listener = ViewTreeObserver.OnDrawListener {
            val content = decor.findViewById<ViewGroup>(android.R.id.content)
            val hasContent = content != null && content.childCount > 0
            if (decor.width > 0 && decor.height > 0 && hasContent && completed.compareAndSet(false, true)) {
                decor.post {
                    removeListener()
                    VirtualRuntimeRegistry.recordVerification(
                        appContext,
                        "guest_ui_rendering",
                        CompatibilityStatus.WORKING,
                        "First guest window draw completed for " + activity.javaClass.name +
                            "; content views=" + (content?.childCount ?: 0) + "."
                    )
                }
            }
        }
        runCatching { decor.viewTreeObserver.addOnDrawListener(listener) }.onFailure {
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_ui_rendering",
                CompatibilityStatus.PARTIALLY_WORKING,
                "Could not attach first-draw listener: " + it.javaClass.simpleName + ": " + it.message
            )
            return
        }

        Handler(Looper.getMainLooper()).postDelayed({
            if (completed.compareAndSet(false, true)) {
                removeListener()
                val contentCount = runCatching {
                    decor.findViewById<ViewGroup>(android.R.id.content)?.childCount ?: 0
                }.getOrDefault(-1)
                VirtualRuntimeRegistry.recordVerification(
                    appContext,
                    "guest_ui_rendering",
                    CompatibilityStatus.PARTIALLY_WORKING,
                    "Guest Activity resumed but no content window draw was observed within 6 seconds. " +
                        "decor=" + decor.width + "x" + decor.height +
                        ", contentChildren=" + contentCount +
                        ". Check guest Activity attachment, theme/resources, permissions and rendering dependencies."
                )
            }
        }, 6_000L)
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
        val vCtx = rawBase as? VirtualContextWrapper
            ?: VirtualRuntimeRegistry.createActivityVirtualContext(rawBase, runtime)
        val requiredFailures = mutableListOf<String>()

        fun assignField(owner: Class<*>, fieldName: String, value: Any?, required: Boolean) {
            try {
                val field = owner.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(activity, value)
            } catch (failure: Throwable) {
                if (required) {
                    requiredFailures += owner.name + "." + fieldName + ": " +
                        failure.javaClass.simpleName + ": " + failure.message
                }
            }
        }

        // This is the central guest/host boundary. Continuing after this fails produces a guest
        // Activity whose package, resources, files and PackageManager still point at Droid Space.
        assignField(ContextWrapper::class.java, "mBase", vCtx, required = true)

        runCatching {
            val inflaterField = ContextThemeWrapper::class.java.getDeclaredField("mInflater")
            inflaterField.isAccessible = true
            inflaterField.set(activity, null)
        }

        if (runtime.guestResources != null) {
            assignField(ContextThemeWrapper::class.java, "mResources", runtime.guestResources, required = true)
        }
        runCatching {
            val themeField = ContextThemeWrapper::class.java.getDeclaredField("mTheme")
            themeField.isAccessible = true
            themeField.set(activity, null)
        }
        runCatching {
            val themeResField = ContextThemeWrapper::class.java.getDeclaredField("mThemeResource")
            themeResField.isAccessible = true
            themeResField.setInt(activity, 0)
        }

        val guestTheme = runtime.resolveActivityTheme(activity.javaClass.name)
        runCatching { activity.setTheme(guestTheme) }.onFailure {
            runCatching { activity.setTheme(android.R.style.Theme_DeviceDefault_Light_NoActionBar) }
                .onFailure { fallback ->
                    requiredFailures += "Activity theme: " + fallback.javaClass.simpleName + ": " + fallback.message
                }
        }

        val window = activity.window
        if (window == null) {
            requiredFailures += "Activity Window is null after framework attach."
        } else {
            runCatching { window.setBackgroundDrawable(ColorDrawable(0xFFFAF6F0.toInt())) }
            // PhoneWindow caches its inflater before we replace the stub Activity base context.
            try {
                val inflaterField = window.javaClass.getDeclaredField("mLayoutInflater")
                inflaterField.isAccessible = true
                inflaterField.set(window, android.view.LayoutInflater.from(vCtx).cloneInContext(activity))
            } catch (failure: Throwable) {
                requiredFailures += "Window.mLayoutInflater: " +
                    failure.javaClass.simpleName + ": " + failure.message
            }
            // Make DecorView/window-owned views use the guest Activity context too.
            runCatching {
                val contextField = android.view.Window::class.java.getDeclaredField("mContext")
                contextField.isAccessible = true
                contextField.set(window, activity)
            }
            runCatching {
                val styleField = android.view.Window::class.java.getDeclaredField("mWindowStyle")
                styleField.isAccessible = true
                styleField.set(window, null)
            }
        }

        assignField(
            Activity::class.java,
            "mComponent",
            android.content.ComponentName(runtime.appInfo.packageName, activity.javaClass.name),
            required = true
        )

        runtime.resolveActivityInfo(activity.javaClass.name)?.let { guestActivityInfo ->
            guestActivityInfo.applicationInfo = runtime.guestApplicationInfo
            guestActivityInfo.packageName = runtime.appInfo.packageName
            assignField(Activity::class.java, "mActivityInfo", guestActivityInfo, required = true)
        }

        runtime.guestApplication?.let { guestApplication ->
            assignField(Activity::class.java, "mApplication", guestApplication, required = true)
        } ?: run {
            requiredFailures += "Guest Application instance was not created."
        }

        // Do not leak Intent(this, StubActivityPx) into Activity.getIntent().
        val guestIntent = GuestActivityIntentMapper.toGuestIntent(
            sourceIntent = activity.intent,
            guestPackageName = runtime.appInfo.packageName,
            targetActivity = activity.javaClass.name
        )
        assignField(Activity::class.java, "mIntent", guestIntent, required = true)

        // Preserve internal startActivity() routing through the sandbox Instrumentation hook.
        runCatching {
            val field = Activity::class.java.getDeclaredField("mInstrumentation")
            field.isAccessible = true
            val current = field.get(activity) as? android.app.Instrumentation
            if (current != null && current !is VirtualInstrumentation) {
                field.set(activity, VirtualInstrumentation(current, appContext))
            }
        }

        if (requiredFailures.isNotEmpty()) {
            val detail = buildString {
                appendLine("Guest Activity attachment incomplete for " +
                    runtime.appInfo.packageName + "/" + activity.javaClass.name)
                appendLine("Required attachment failures:")
                requiredFailures.forEach { appendLine(" - " + it) }
                appendLine("API level: " + android.os.Build.VERSION.SDK_INT)
                appendLine("Guest resources available: " + (runtime.guestResources != null))
                appendLine("Guest Application available: " + (runtime.guestApplication != null))
            }
            runCatching { java.io.File(runtime.dataDir, "guest_attach_errors.txt").writeText(detail) }
            VirtualRuntimeRegistry.recordVerification(
                appContext,
                "guest_activity_attachment",
                CompatibilityStatus.UNSUPPORTED,
                detail
            )
            throw IllegalStateException(detail)
        }

        VirtualRuntimeRegistry.recordVerification(
            appContext,
            "guest_activity_attachment",
            CompatibilityStatus.WORKING,
            "Guest Context, Window inflater, resources, Application, component metadata and launch Intent attached."
        )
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
