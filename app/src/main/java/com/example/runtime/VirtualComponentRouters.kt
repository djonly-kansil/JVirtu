package com.example.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.example.data.db.VirtualPackageEntity
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * Host-mediated Service lifecycle router for Guest Service components.
 * Note: Android OS sees HostProxyService under com.jvirtu.virtual, not independent Guest services.
 */
class VirtualServiceManager(
  private val hostContext: Context,
  private val logCallback: (String, String, String) -> Unit,
) {
  private val activeServices = ConcurrentHashMap<String, Service>()
  private val boundConnections = ConcurrentHashMap<ServiceConnection, ComponentName>()

  fun startGuestService(
    instanceId: String,
    guestContext: Context,
    guestClassLoader: ClassLoader,
    guestPackage: VirtualPackageEntity,
    intent: Intent,
  ): ComponentName? {
    val serviceClass = resolveServiceClass(guestPackage, intent) ?: return null
    val svc = getOrCreateService(instanceId, guestContext, guestClassLoader, serviceClass) ?: return null
    svc.onStartCommand(intent, 0, activeServices.size)
    logCallback(serviceClass, "Service.onStartCommand", "Started host-mediated service ($instanceId)")

    // Also notify HostProxyService so Host tracks active mediation count
    runCatching {
      val proxyIntent = Intent(hostContext, HostProxyService::class.java).apply {
        putExtra(HostProxyService.EXTRA_ACTIVE_INSTANCES, activeServices.size)
        putExtra(HostProxyService.EXTRA_LABEL, "${guestPackage.label} ($instanceId)")
      }
      hostContext.startService(proxyIntent)
    }
    return ComponentName(guestPackage.packageName, serviceClass)
  }

  fun stopGuestService(instanceId: String, guestPackage: VirtualPackageEntity, intent: Intent): Boolean {
    val serviceClass = resolveServiceClass(guestPackage, intent) ?: return false
    val key = "$instanceId:$serviceClass"
    val removed = activeServices.remove(key) ?: return false
    removed.onDestroy()
    logCallback(serviceClass, "Service.onDestroy", "Stopped host-mediated service")
    return true
  }

  fun bindGuestService(
    instanceId: String,
    guestContext: Context,
    guestClassLoader: ClassLoader,
    guestPackage: VirtualPackageEntity,
    intent: Intent,
    conn: ServiceConnection,
  ): Boolean {
    val serviceClass = resolveServiceClass(guestPackage, intent) ?: return false
    val svc = getOrCreateService(instanceId, guestContext, guestClassLoader, serviceClass) ?: return false
    val binder: IBinder = svc.onBind(intent) ?: Binder()
    val component = ComponentName(guestPackage.packageName, serviceClass)
    boundConnections[conn] = component
    conn.onServiceConnected(component, binder)
    logCallback(serviceClass, "Service.onBind", "Bound host-mediated service ($instanceId)")
    return true
  }

  fun unbindGuestService(conn: ServiceConnection) {
    val comp = boundConnections.remove(conn) ?: return
    conn.onServiceDisconnected(comp)
    logCallback(comp.className, "Service.onUnbind", "Unbound host-mediated service")
  }

  fun stopAllForInstance(instanceId: String) {
    val prefix = "$instanceId:"
    activeServices.keys.filter { it.startsWith(prefix) }.forEach { key ->
      activeServices.remove(key)?.let { svc ->
        runCatching { svc.onDestroy() }
      }
    }
  }

  private fun resolveServiceClass(guestPackage: VirtualPackageEntity, intent: Intent): String? {
    val explicit = intent.component?.className
    val declared = runCatching {
      val arr = JSONArray(guestPackage.servicesJson)
      List(arr.length()) { arr.getString(it) }
    }.getOrDefault(emptyList())
    return if (explicit != null && (declared.isEmpty() || explicit in declared)) explicit else null
  }

  private fun getOrCreateService(
    instanceId: String,
    guestContext: Context,
    guestClassLoader: ClassLoader,
    serviceClass: String,
  ): Service? {
    val key = "$instanceId:$serviceClass"
    activeServices[key]?.let { return it }
    return runCatching {
      val clazz = guestClassLoader.loadClass(serviceClass)
      val svc = clazz.getDeclaredConstructor().newInstance() as Service
      val attachMethod = android.content.ContextWrapper::class.java.getDeclaredMethod(
        "attachBaseContext",
        Context::class.java,
      )
      attachMethod.isAccessible = true
      attachMethod.invoke(svc, guestContext)
      svc.onCreate()
      activeServices[key] = svc
      logCallback(serviceClass, "Service.onCreate", "Created host-mediated service")
      svc
    }.onFailure { err ->
      logCallback(serviceClass, "Service.ERROR", "Failed creating service: ${err.message}")
    }.getOrNull()
  }
}

/**
 * Dispatches dynamic and Guest-manifest static BroadcastReceivers inside Host mediation.
 */
class VirtualBroadcastDispatcher(
  private val guestClassLoader: ClassLoader,
  private val guestPackage: VirtualPackageEntity,
  private val logCallback: (String, String, String) -> Unit,
) {
  private data class RegisteredDynamicReceiver(
    val receiver: BroadcastReceiver,
    val filter: IntentFilter,
  )

  private val dynamicReceivers = mutableListOf<RegisteredDynamicReceiver>()

  @Synchronized
  fun registerDynamic(receiver: BroadcastReceiver, filter: IntentFilter) {
    if (dynamicReceivers.none { it.receiver === receiver }) {
      dynamicReceivers += RegisteredDynamicReceiver(receiver, filter)
      logCallback(receiver.javaClass.name, "Receiver.register", "Registered dynamic receiver")
    }
  }

  @Synchronized
  fun unregisterDynamic(receiver: BroadcastReceiver) {
    dynamicReceivers.removeAll { it.receiver === receiver }
  }

  @Synchronized
  fun clearAll() {
    dynamicReceivers.clear()
  }

  fun dispatchGuestBroadcast(guestContext: Context, intent: Intent): Int {
    var delivered = 0
    val snapshot = synchronized(this) { dynamicReceivers.toList() }
    for (entry in snapshot) {
      val action = intent.action
      if (action == null || entry.filter.hasAction(action)) {
        runCatching {
          entry.receiver.onReceive(guestContext, intent)
          delivered++
        }.onFailure { err ->
          logCallback(entry.receiver.javaClass.name, "Receiver.ERROR", err.message ?: "Error")
        }
      }
    }

    // Dispatch declared static Guest receivers matching package/explicit component
    val declaredReceivers = runCatching {
      val arr = JSONArray(guestPackage.receiversJson)
      List(arr.length()) { arr.getString(it) }
    }.getOrDefault(emptyList())

    val targetPkg = intent.component?.packageName ?: intent.`package`
    if (targetPkg == null || targetPkg == guestPackage.packageName) {
      for (clsName in declaredReceivers) {
        val explicitCls = intent.component?.className
        if (explicitCls != null && explicitCls != clsName) continue
        runCatching {
          val receiver = guestClassLoader.loadClass(clsName).getDeclaredConstructor().newInstance()
            as BroadcastReceiver
          receiver.onReceive(guestContext, intent)
          delivered++
          logCallback(clsName, "StaticReceiver.onReceive", "Dispatched action=${intent.action}")
        }.onFailure { err ->
          logCallback(clsName, "StaticReceiver.ERROR", err.message ?: "Error")
        }
      }
    }
    return delivered
  }
}

/**
 * Public-SDK ContentResolver.wrap(CompositeGuestContentProvider) routing intra-instance Guest
 * provider authorities while falling back to Host ContentResolver for system authorities.
 */
class CompositeGuestContentProvider(
  private val hostFallbackResolver: ContentResolver,
  private val logCallback: (String, String, String) -> Unit,
) : ContentProvider() {
  private val guestProvidersByAuthority = ConcurrentHashMap<String, ContentProvider>()

  fun registerGuestProviders(
    guestContext: Context,
    guestClassLoader: ClassLoader,
    guestPackage: VirtualPackageEntity,
  ) {
    val providerClasses = runCatching {
      val arr = JSONArray(guestPackage.providersJson)
      List(arr.length()) { arr.getString(it) }
    }.getOrDefault(emptyList())

    val archiveInfo = runCatching {
      guestContext.packageManager.getPackageInfo(
        guestPackage.packageName,
        android.content.pm.PackageManager.PackageInfoFlags.of(
          android.content.pm.PackageManager.GET_PROVIDERS.toLong(),
        ),
      )
    }.getOrNull()

    val providerInfos = archiveInfo?.providers.orEmpty()
    for (clsName in providerClasses) {
      runCatching {
        val info = providerInfos.firstOrNull { it.name == clsName } ?: ProviderInfo().apply {
          name = clsName
          packageName = guestPackage.packageName
          authority = "${guestPackage.packageName}.provider"
        }
        val provider = guestClassLoader.loadClass(clsName).getDeclaredConstructor().newInstance()
          as ContentProvider
        provider.attachInfo(guestContext, info)
        info.authority?.split(";")?.forEach { auth ->
          if (auth.isNotBlank()) guestProvidersByAuthority[auth] = provider
        }
        logCallback(clsName, "Provider.onCreate", "Mounted authority=${info.authority}")
      }.onFailure { err ->
        logCallback(clsName, "Provider.ERROR", "Failed mounting provider: ${err.message}")
      }
    }
  }

  override fun onCreate(): Boolean = true

  private fun findGuestProvider(uri: Uri): ContentProvider? =
    uri.authority?.let { guestProvidersByAuthority[it] }

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor? {
    val guest = findGuestProvider(uri)
    return if (guest != null) {
      guest.query(uri, projection, selection, selectionArgs, sortOrder)
    } else {
      hostFallbackResolver.query(uri, projection, selection, selectionArgs, sortOrder)
    }
  }

  override fun getType(uri: Uri): String? =
    findGuestProvider(uri)?.getType(uri) ?: hostFallbackResolver.getType(uri)

  override fun insert(uri: Uri, values: ContentValues?): Uri? =
    findGuestProvider(uri)?.insert(uri, values) ?: hostFallbackResolver.insert(uri, values)

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
    findGuestProvider(uri)?.delete(uri, selection, selectionArgs)
      ?: hostFallbackResolver.delete(uri, selection, selectionArgs)

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int =
    findGuestProvider(uri)?.update(uri, values, selection, selectionArgs)
      ?: hostFallbackResolver.update(uri, values, selection, selectionArgs)

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
    val guest = findGuestProvider(uri)
    return if (guest != null) {
      guest.openFile(uri, mode)
    } else {
      hostFallbackResolver.openFileDescriptor(uri, mode)
    }
  }
}

/**
 * Host-mediated Notification tagging helper ensuring per-instance notification channels and IDs.
 */
object VirtualNotificationMediator {
  fun postInstanceNotification(
    hostContext: Context,
    instanceId: String,
    guestLabel: String,
    rawNotificationId: Int,
    title: String,
    body: String,
  ) {
    val nm = hostContext.getSystemService(NotificationManager::class.java) ?: return
    val channelId = "jvirtu_guest_$instanceId"
    nm.createNotificationChannel(
      NotificationChannel(
        channelId,
        "Guest: $guestLabel ($instanceId)",
        NotificationManager.IMPORTANCE_DEFAULT,
      ),
    )
    val namespacedId = (instanceId.hashCode() * 31) xor rawNotificationId
    val notification = Notification.Builder(hostContext, channelId)
      .setSmallIcon(android.R.drawable.stat_sys_warning)
      .setContentTitle("[$guestLabel] $title")
      .setContentText(body)
      .setAutoCancel(true)
      .build()
    nm.notify(namespacedId, notification)
  }
}
