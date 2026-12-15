package com.example.runtime

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages virtual guest Service lifecycles (`onCreate`, `onStartCommand`, `onBind`, `onDestroy`)
 * backed by manifest-declared StubServiceP0 in `:sandbox`.
 */
object VirtualServiceManager {

    private val runningServices = ConcurrentHashMap<String, android.app.Service>()

    fun startVirtualService(
        guestContext: VirtualContextWrapper,
        serviceClassName: String,
        intent: Intent
    ): ComponentName? {
        val classLoader = guestContext.classLoader
        val service = runningServices.getOrPut(serviceClassName) {
            val instance = GuestAppComponentFactory.instantiateService(
                factory = guestContext.guestComponentFactory,
                classLoader = classLoader,
                className = serviceClassName,
                intent = intent
            )
            val attachMethod = android.app.Service::class.java.declaredMethods.firstOrNull {
                it.name == "attach"
            }
            if (attachMethod != null) {
                attachMethod.isAccessible = true
                runCatching {
                    // Best-effort framework attach; fallback to attachBaseContext below
                    val contextWrapperAttach = android.content.ContextWrapper::class.java
                        .getDeclaredMethod("attachBaseContext", Context::class.java)
                    contextWrapperAttach.isAccessible = true
                    contextWrapperAttach.invoke(instance, guestContext)
                }
            } else {
                val cwAttach = android.content.ContextWrapper::class.java
                    .getDeclaredMethod("attachBaseContext", Context::class.java)
                cwAttach.isAccessible = true
                cwAttach.invoke(instance, guestContext)
            }
            instance.onCreate()
            instance
        }
        service.onStartCommand(intent, 0, runningServices.size)
        return ComponentName(guestContext.packageName, serviceClassName)
    }

    fun stopVirtualService(serviceClassName: String): Boolean {
        val svc = runningServices.remove(serviceClassName) ?: return false
        runCatching { svc.onDestroy() }
        return true
    }

    fun bindVirtualService(
        guestContext: VirtualContextWrapper,
        serviceClassName: String,
        intent: Intent,
        conn: ServiceConnection
    ): Boolean {
        startVirtualService(guestContext, serviceClassName, intent)
        val svc = runningServices[serviceClassName] ?: return false
        val binder = svc.onBind(intent) ?: Binder()
        conn.onServiceConnected(ComponentName(guestContext.packageName, serviceClassName), binder)
        return true
    }

    fun stopAll() {
        runningServices.values.forEach { svc -> runCatching { svc.onDestroy() } }
        runningServices.clear()
    }

    fun activeServiceNames(): List<String> = runningServices.keys.toList()
}

class StubServiceP0 : android.app.Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

/**
 * Dispatches guest dynamic & manifest-declared BroadcastReceivers strictly inside the active guest context.
 */
object VirtualBroadcastRouter {

    private data class RegisteredEntry(
        val receiver: BroadcastReceiver,
        val filter: IntentFilter,
        val context: Context
    )

    private val dynamicReceivers = mutableListOf<RegisteredEntry>()

    @Synchronized
    fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter) {
        dynamicReceivers.add(RegisteredEntry(receiver, filter, context))
    }

    @Synchronized
    fun unregister(receiver: BroadcastReceiver) {
        dynamicReceivers.removeAll { it.receiver === receiver }
    }

    @Synchronized
    fun dispatch(senderContext: Context, intent: Intent, manifestReceivers: List<String>, classLoader: ClassLoader): Int {
        var delivered = 0
        val action = intent.action
        dynamicReceivers.toList().forEach { entry ->
            val actionMatches = action == null || entry.filter.countActions() == 0 || entry.filter.hasAction(action)
            if (actionMatches) {
                runCatching {
                    entry.receiver.onReceive(entry.context, intent)
                    delivered++
                }
            }
        }
        val targetClass = intent.component?.className
        if (!targetClass.isNullOrBlank() && targetClass in manifestReceivers) {
            runCatching {
                val factory = (senderContext as? VirtualContextWrapper)?.guestComponentFactory
                val r = GuestAppComponentFactory.instantiateReceiver(
                    factory = factory,
                    classLoader = classLoader,
                    className = targetClass,
                    intent = intent
                )
                r.onReceive(senderContext, intent)
                delivered++
            }
        }
        return delivered
    }

    @Synchronized
    fun clear() {
        dynamicReceivers.clear()
    }
}

/**
 * One successfully attached guest provider. The provider instance itself remains private to the
 * host so callers cannot accidentally bypass authority routing.
 */
data class ProviderRegistrationSuccess(
    val providerClassName: String,
    val authority: String
)

/**
 * Failure details are stored as strings rather than Throwable references so the per-ClassLoader
 * failure ledger does not keep a failed guest ClassLoader alive.
 */
data class ProviderRegistrationFailure(
    val providerClassName: String,
    val authority: String,
    val exceptionType: String,
    val message: String,
    val causeChain: String,
    val stackTrace: String
) {
    fun toDiagnosticString(): String = buildString {
        appendLine("Provider class: $providerClassName")
        appendLine("Authority: $authority")
        appendLine("Failure: $exceptionType: $message")
        appendLine("Cause chain: $causeChain")
        appendLine("Complete stack trace:")
        appendLine(stackTrace)
    }

    companion object {
        fun fromThrowable(
            providerClassName: String,
            authority: String,
            failure: Throwable
        ): ProviderRegistrationFailure {
            val visited = HashSet<Throwable>()
            val causes = mutableListOf<String>()
            var current: Throwable? = failure
            while (current != null && visited.add(current)) {
                causes += "${current::class.java.name}: ${current.message.orEmpty()}"
                current = current.cause
            }
            return ProviderRegistrationFailure(
                providerClassName = providerClassName,
                authority = authority,
                exceptionType = failure::class.java.name,
                message = failure.message.orEmpty(),
                causeChain = causes.joinToString(" -> "),
                stackTrace = failure.stackTraceToString()
            )
        }

        fun fromMessage(
            providerClassName: String,
            authority: String,
            message: String
        ): ProviderRegistrationFailure = ProviderRegistrationFailure(
            providerClassName = providerClassName,
            authority = authority,
            exceptionType = IllegalStateException::class.java.name,
            message = message,
            causeChain = message,
            stackTrace = message
        )
    }
}

/** Structured result: a provider is successful only after attachInfo() has returned. */
data class ProviderRegistrationResult(
    val successfulProviders: List<ProviderRegistrationSuccess>,
    val failedProviders: List<ProviderRegistrationFailure>
) {
    val allSucceeded: Boolean
        get() = failedProviders.isEmpty()

    fun toDiagnosticString(): String = buildString {
        appendLine("Guest ContentProvider registration")
        appendLine("Successful providers: ${successfulProviders.size}")
        successfulProviders.forEach {
            appendLine("  OK ${it.providerClassName} [${it.authority}]")
        }
        appendLine("Failed providers: ${failedProviders.size}")
        failedProviders.forEachIndexed { index, failure ->
            appendLine("--- Provider failure ${index + 1} ---")
            appendLine(failure.toDiagnosticString())
        }
    }.trim()
}

class ProviderInitializationException(
    val registrationResult: ProviderRegistrationResult
) : IllegalStateException(registrationResult.toDiagnosticString())

/**
 * Instantiates and routes guest ContentProviders by authority inside the virtual sandbox.
 *
 * Attempts are recorded per guest ClassLoader before any guest code is loaded. A provider that
 * failed during class initialization, construction, or attachInfo() is never invoked again with
 * that same ClassLoader (a failed JVM class initializer cannot be safely retried).
 */
object VirtualContentProviderHost {

    private data class ProviderAttempt(
        val failure: ProviderRegistrationFailure? = null,
        val inProgress: Boolean = false
    )

    private val providersByAuthority = ConcurrentHashMap<String, ContentProvider>()

    // Weak keys avoid retaining old guest ClassLoaders; values contain diagnostics only.
    private val attemptsByClassLoader =
        WeakHashMap<ClassLoader, MutableMap<String, ProviderAttempt>>()

    @Synchronized
    fun registerManifestProviders(
        guestContext: VirtualContextWrapper,
        providerSpecs: List<String>,
        classLoader: ClassLoader,
        parsedProviders: Array<ProviderInfo>? = null
    ): ProviderRegistrationResult {
        val successful = mutableListOf<ProviderRegistrationSuccess>()
        val failed = mutableListOf<ProviderRegistrationFailure>()
        val attempts = attemptsByClassLoader.getOrPut(classLoader) { mutableMapOf() }

        providerSpecs.forEach { spec ->
            val parts = spec.split("|", limit = 2)
            val className = parts.firstOrNull().orEmpty().trim()
            val authority = parts.getOrNull(1).orEmpty().trim()

            if (className.isBlank() || authority.isBlank()) {
                failed += ProviderRegistrationFailure.fromMessage(
                    className,
                    authority,
                    "Malformed manifest provider specification: $spec"
                )
                return@forEach
            }

            val attemptKey = "$className|$authority"
            val previousAttempt = attempts[attemptKey]
            if (previousAttempt != null) {
                val priorFailure = previousAttempt.failure
                when {
                    priorFailure != null -> failed += priorFailure.copy(
                        message = "Not retried for this guest ClassLoader. Original failure: ${priorFailure.message}"
                    )
                    previousAttempt.inProgress -> failed += ProviderRegistrationFailure.fromMessage(
                        className,
                        authority,
                        "Reentrant provider initialization detected; provider was not initialized again."
                    )
                    providersByAuthority.containsKey(authority) -> successful +=
                        ProviderRegistrationSuccess(className, authority)
                    else -> failed += ProviderRegistrationFailure.fromMessage(
                        className,
                        authority,
                        "Provider was initialized previously but its runtime registration was cleared. " +
                            "Refusing to initialize it a second time with the same guest ClassLoader."
                    )
                }
                return@forEach
            }

            if (providersByAuthority.containsKey(authority)) {
                val failure = ProviderRegistrationFailure.fromMessage(
                    className,
                    authority,
                    "Authority is already registered by another guest provider."
                )
                attempts[attemptKey] = ProviderAttempt(failure = failure)
                failed += failure
                return@forEach
            }

            // Mark the attempt before loadClass()/constructor/attachInfo() can run guest code.
            attempts[attemptKey] = ProviderAttempt(inProgress = true)
            try {
                val provider = GuestAppComponentFactory.instantiateProvider(
                    factory = guestContext.guestComponentFactory,
                    classLoader = classLoader,
                    className = className
                )

                val parsed = parsedProviders?.firstOrNull {
                    it.name == className && (it.authority == authority || it.authority.isNullOrBlank())
                } ?: parsedProviders?.firstOrNull { it.authority == authority }

                val info = (parsed ?: ProviderInfo()).apply {
                    this.authority = authority
                    this.name = className
                    this.packageName = guestContext.packageName
                    this.applicationInfo = guestContext.applicationInfo
                }

                // attachInfo() invokes provider.onCreate(); only publish the authority after it succeeds.
                provider.attachInfo(guestContext, info)
                providersByAuthority[authority] = provider
                attempts[attemptKey] = ProviderAttempt()
                successful += ProviderRegistrationSuccess(className, authority)
            } catch (failure: Throwable) {
                val detail = ProviderRegistrationFailure.fromThrowable(
                    providerClassName = className,
                    authority = authority,
                    failure = failure
                )
                attempts[attemptKey] = ProviderAttempt(failure = detail)
                failed += detail
            }
        }

        return ProviderRegistrationResult(
            successfulProviders = successful.distinctBy { it.authority },
            failedProviders = failed
        )
    }

    fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val (provider, forwardedUri) = resolveProvider(uri) ?: return null
        return provider.query(forwardedUri, projection, selection, selectionArgs, sortOrder)
    }

    fun getType(uri: Uri): String? {
        val (provider, forwardedUri) = resolveProvider(uri) ?: return null
        return provider.getType(forwardedUri)
    }

    fun insert(uri: Uri, values: ContentValues?): Uri? {
        val (provider, forwardedUri) = resolveProvider(uri) ?: return null
        return provider.insert(forwardedUri, values)
    }

    fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        val (provider, forwardedUri) = resolveProvider(uri) ?: return 0
        return provider.delete(forwardedUri, selection, selectionArgs)
    }

    fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        val (provider, forwardedUri) = resolveProvider(uri) ?: return 0
        return provider.update(forwardedUri, values, selection, selectionArgs)
    }

    private fun resolveProvider(uri: Uri): Pair<ContentProvider, Uri>? {
        val direct = uri.authority?.let { providersByAuthority[it] }
        if (direct != null) return direct to uri

        if (uri.authority?.endsWith(".vprovider") == true) {
            val segments = uri.pathSegments
            val targetAuth = segments.firstOrNull() ?: return null
            val provider = providersByAuthority[targetAuth] ?: return null
            val remainingPath = segments.drop(1).joinToString("/")
            val rebuilt = Uri.Builder()
                .scheme("content")
                .authority(targetAuth)
                .apply {
                    if (remainingPath.isNotEmpty()) path(remainingPath)
                    uri.encodedQuery?.let { encodedQuery(it) }
                }
                .build()
            return provider to rebuilt
        }
        return null
    }

    fun registeredAuthorities(): List<String> = providersByAuthority.keys.toList()

    fun clear() {
        providersByAuthority.clear()
    }
}

/**
 * Proxy ContentProvider registered in AndroidManifest.xml to forward virtual URIs safely.
 */
class DroidSpaceProviderProxy : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? =
        VirtualContentProviderHost.query(uri, projection, selection, selectionArgs, sortOrder)
    override fun getType(uri: Uri): String? = VirtualContentProviderHost.getType(uri)
    override fun insert(uri: Uri, values: ContentValues?): Uri? = VirtualContentProviderHost.insert(uri, values)
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int =
        VirtualContentProviderHost.delete(uri, selection, selectionArgs)
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
        VirtualContentProviderHost.update(uri, values, selection, selectionArgs)
}
