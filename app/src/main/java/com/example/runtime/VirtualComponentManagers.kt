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
            val clazz = classLoader.loadClass(serviceClassName)
            val instance = clazz.getDeclaredConstructor().newInstance() as android.app.Service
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
                val r = classLoader.loadClass(targetClass).getDeclaredConstructor().newInstance() as BroadcastReceiver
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
 * Instantiates and routes guest ContentProviders by authority inside the virtual sandbox.
 */
object VirtualContentProviderHost {

    private val providersByAuthority = ConcurrentHashMap<String, ContentProvider>()

    fun registerManifestProviders(
        guestContext: VirtualContextWrapper,
        providerSpecs: List<String>,
        classLoader: ClassLoader,
        parsedProviders: Array<ProviderInfo>? = null
    ) {
        providerSpecs.forEach { spec ->
            val parts = spec.split("|")
            val className = parts.firstOrNull().orEmpty()
            val authority = parts.getOrNull(1).orEmpty()
            if (className.isBlank() || authority.isBlank()) return@forEach
            if (providersByAuthority.containsKey(authority)) return@forEach

            runCatching {
                val provider = classLoader.loadClass(className).getDeclaredConstructor().newInstance() as ContentProvider
                val parsed = parsedProviders?.firstOrNull {
                    it.name == className || it.authority == authority
                }
                val info = (parsed ?: ProviderInfo()).apply {
                    this.authority = authority
                    this.name = className
                    this.packageName = guestContext.packageName
                    this.applicationInfo = guestContext.applicationInfo
                }
                provider.attachInfo(guestContext, info)
                providersByAuthority[authority] = provider
            }
        }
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
