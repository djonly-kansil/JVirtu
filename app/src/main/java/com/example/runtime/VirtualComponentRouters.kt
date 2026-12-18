package com.example.runtime

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.IBinder
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.VirtualProviderEntry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Host-declared stub Service backing Guest service routing when needed.
 */
class HostStubService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    return START_NOT_STICKY
  }
}

/**
 * Host-declared stub ContentProvider allowing URI mediation via:
 * content://<hostApplicationId>.virtual.provider/<instanceId>/<guestAuthority>/<path>
 */
class HostStubContentProvider : ContentProvider() {
  override fun onCreate(): Boolean = true

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor? {
    val target = VirtualProviderRouter.resolveRoutedUri(uri) ?: return null
    val provider = VirtualProviderRouter.findProviderByAuthority(target.first, target.second) ?: return null
    return provider.query(target.third, projection, selection, selectionArgs, sortOrder)
  }

  override fun getType(uri: Uri): String? {
    val target = VirtualProviderRouter.resolveRoutedUri(uri) ?: return null
    val provider = VirtualProviderRouter.findProviderByAuthority(target.first, target.second) ?: return null
    return provider.getType(target.third)
  }

  override fun insert(uri: Uri, values: ContentValues?): Uri? {
    val target = VirtualProviderRouter.resolveRoutedUri(uri) ?: return null
    val provider = VirtualProviderRouter.findProviderByAuthority(target.first, target.second) ?: return null
    return provider.insert(target.third, values)
  }

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
    val target = VirtualProviderRouter.resolveRoutedUri(uri) ?: return 0
    val provider = VirtualProviderRouter.findProviderByAuthority(target.first, target.second) ?: return 0
    return provider.delete(target.third, selection, selectionArgs)
  }

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int {
    val target = VirtualProviderRouter.resolveRoutedUri(uri) ?: return 0
    val provider = VirtualProviderRouter.findProviderByAuthority(target.first, target.second) ?: return 0
    return provider.update(target.third, values, selection, selectionArgs)
  }
}

/**
 * Stage 7.1 Host-Mediated Guest Service Router.
 */
object VirtualServiceRouter {
  private val startIdCounter = AtomicInteger(1)
  private val runningServices = ConcurrentHashMap<String, Service>()
  private val activeBindings = ConcurrentHashMap<ServiceConnection, Pair<String, IBinder?>>()

  private fun key(instanceId: String, serviceClass: String): String = "$instanceId::$serviceClass"

  fun startService(
    session: GuestRuntimeSession,
    guestContext: Context,
    intent: Intent,
  ): ComponentName? {
    val targetClass = resolveServiceClass(session, intent) ?: return null
    val k = key(session.instanceId, targetClass)
    val service = runningServices.getOrPut(k) { instantiateAndAttachService(session, guestContext, targetClass) }
    val startId = startIdCounter.getAndIncrement()
    service.onStartCommand(intent, 0, startId)
    session.recordProbe(
      AdapterProbeResult(
        component = "VirtualServiceRouter",
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "Started $targetClass (startId=$startId)",
      )
    )
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = targetClass,
      event = "GUEST_SERVICE_STARTED",
      detail = "startId=$startId",
    )
    return ComponentName(session.packageRecord.packageName, targetClass)
  }

  fun stopService(session: GuestRuntimeSession, intent: Intent): Boolean {
    val targetClass = resolveServiceClass(session, intent) ?: return false
    val removed = runningServices.remove(key(session.instanceId, targetClass)) ?: return false
    runCatching { removed.onDestroy() }
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = targetClass,
      event = "GUEST_SERVICE_STOPPED",
    )
    return true
  }

  fun bindService(
    session: GuestRuntimeSession,
    guestContext: Context,
    intent: Intent,
    conn: ServiceConnection,
  ): Boolean {
    val targetClass = resolveServiceClass(session, intent) ?: return false
    val k = key(session.instanceId, targetClass)
    val service = runningServices.getOrPut(k) { instantiateAndAttachService(session, guestContext, targetClass) }
    val binder = service.onBind(intent)
    val componentName = ComponentName(session.packageRecord.packageName, targetClass)
    activeBindings[conn] = k to binder
    if (binder != null) {
      conn.onServiceConnected(componentName, binder)
    } else {
      conn.onNullBinding(componentName)
    }
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = targetClass,
      event = "GUEST_SERVICE_BOUND",
      detail = "binder=${binder != null}",
    )
    return true
  }

  fun unbindService(session: GuestRuntimeSession, conn: ServiceConnection) {
    val binding = activeBindings.remove(conn) ?: return
    val service = runningServices[binding.first]
    runCatching { service?.onUnbind(Intent()) }
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = binding.first.substringAfter("::"),
      event = "GUEST_SERVICE_UNBOUND",
    )
  }

  fun stopAllForInstance(instanceId: String) {
    val prefix = "$instanceId::"
    val keys = runningServices.keys.filter { it.startsWith(prefix) }
    keys.forEach { k ->
      runningServices.remove(k)?.let { runCatching { it.onDestroy() } }
    }
    activeBindings.entries.removeIf { it.value.first.startsWith(prefix) }
  }

  fun activeServiceCount(instanceId: String): Int =
    runningServices.keys.count { it.startsWith("$instanceId::") }

  private fun resolveServiceClass(session: GuestRuntimeSession, intent: Intent): String? {
    val cls = intent.component?.className ?: return null
    val declared = session.packageRecord.declaredServices.map { it.className }
    if (declared.isNotEmpty() && cls !in declared) {
      RuntimeLogStore.log(
        level = LogLevel.WARN,
        packageId = session.packageRecord.virtualPackageId,
        instanceId = session.instanceId,
        sessionId = session.sessionId,
        component = cls,
        event = "UNDECLARED_GUEST_SERVICE",
      )
    }
    return cls
  }

  private fun instantiateAndAttachService(
    session: GuestRuntimeSession,
    guestContext: Context,
    serviceClassName: String,
  ): Service {
    val clazz = session.guestClassLoader.loadClass(serviceClassName)
    val service = clazz.getDeclaredConstructor().newInstance() as Service
    runCatching {
      val mBase = ContextWrapper::class.java.getDeclaredField("mBase")
      mBase.isAccessible = true
      mBase.set(service, guestContext)
    }
    runCatching {
      val mApp = Service::class.java.getDeclaredField("mApplication")
      mApp.isAccessible = true
      mApp.set(service, session.guestApplication)
    }
    service.onCreate()
    return service
  }
}

/**
 * Stage 7.2 Virtual Broadcast Router for dynamic receivers & declared static receivers.
 */
object VirtualBroadcastRouter {
  data class RegisteredReceiver(
    val id: String,
    val instanceId: String,
    val receiver: BroadcastReceiver,
    val filter: IntentFilter,
    val exported: Boolean,
  )

  private val dynamicReceivers = ConcurrentHashMap<String, MutableList<RegisteredReceiver>>()

  fun registerReceiver(
    session: GuestRuntimeSession,
    receiver: BroadcastReceiver?,
    filter: IntentFilter,
    flags: Int,
  ): Intent? {
    if (receiver == null) return null
    val exported = (flags and Context.RECEIVER_EXPORTED) != 0
    val list = dynamicReceivers.getOrPut(session.instanceId) { mutableListOf() }
    synchronized(list) {
      list.removeAll { it.receiver === receiver }
      list.add(
        RegisteredReceiver(
          id = UUID.randomUUID().toString(),
          instanceId = session.instanceId,
          receiver = receiver,
          filter = filter,
          exported = exported,
        )
      )
    }
    session.recordProbe(
      AdapterProbeResult(
        component = "VirtualBroadcastRouter",
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "Registered dynamic ${receiver.javaClass.simpleName} (exported=$exported)",
      )
    )
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = receiver.javaClass.name,
      event = "DYNAMIC_RECEIVER_REGISTERED",
      detail = "exported=$exported actions=${filter.countActions()}",
    )
    return null
  }

  fun unregisterReceiver(instanceId: String, receiver: BroadcastReceiver) {
    val list = dynamicReceivers[instanceId] ?: return
    synchronized(list) {
      list.removeAll { it.receiver === receiver }
    }
  }

  fun sendBroadcast(
    session: GuestRuntimeSession,
    guestContext: Context,
    intent: Intent,
  ): Int {
    var delivered = 0
    val action = intent.action
    val list = dynamicReceivers[session.instanceId]
    val matchingDynamic =
      if (list != null) {
        synchronized(list) {
          list.filter { reg ->
            val resolver = guestContext.contentResolver
            reg.filter.match(resolver, intent, false, "JVirtuBroadcast") >= 0
          }
        }
      } else {
        emptyList()
      }

    matchingDynamic.forEach { reg ->
      runCatching { reg.receiver.onReceive(guestContext, intent) }
        .onSuccess { delivered++ }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            packageId = session.packageRecord.virtualPackageId,
            instanceId = session.instanceId,
            sessionId = session.sessionId,
            component = reg.receiver.javaClass.name,
            event = "DYNAMIC_RECEIVER_FAILED",
            throwable = err,
          )
        }
    }

    // Dispatch to matching static receivers declared in Guest manifest
    val targetComponentClass = intent.component?.className
    session.packageRecord.declaredReceivers
      .filter { entry ->
        targetComponentClass == entry.className ||
          (action != null && entry.actions.contains(action))
      }
      .forEach { entry ->
        runCatching {
          val cls = session.guestClassLoader.loadClass(entry.className)
          val staticReceiver = cls.getDeclaredConstructor().newInstance() as BroadcastReceiver
          staticReceiver.onReceive(guestContext, intent)
          delivered++
        }.onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            packageId = session.packageRecord.virtualPackageId,
            instanceId = session.instanceId,
            sessionId = session.sessionId,
            component = entry.className,
            event = "STATIC_RECEIVER_FAILED",
            throwable = err,
          )
        }
      }

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = "VirtualBroadcastRouter",
      event = "BROADCAST_DISPATCHED",
      detail = "action=${action ?: targetComponentClass} delivered=$delivered",
    )
    return delivered
  }

  fun clearForInstance(instanceId: String) {
    dynamicReceivers.remove(instanceId)
  }
}

/**
 * Stage 7.3 Virtual ContentProvider Registry & Mediator.
 */
object VirtualProviderRouter {
  private val providersByKey = ConcurrentHashMap<String, ContentProvider>()
  private val hostAuthoritySuffix = ".virtual.provider"

  private fun key(instanceId: String, authority: String): String = "$instanceId::$authority"

  fun initializeProviders(
    session: GuestRuntimeSession,
    guestContext: Context,
  ): AdapterProbeResult {
    val declared = session.packageRecord.declaredProviders
    if (declared.isEmpty()) {
      return AdapterProbeResult(
        component = "VirtualProviderRouter",
        status = CompatibilityStatus.WORKING,
        detail = "Guest declares 0 ContentProviders",
      )
    }

    val archiveProvidersByName =
      runCatching {
        val archiveFlags =
          android.content.pm.PackageManager.GET_PROVIDERS or android.content.pm.PackageManager.GET_META_DATA
        val pkgInfo =
          if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            guestContext.packageManager.getPackageArchiveInfo(
              session.packageRecord.baseApkPath,
              android.content.pm.PackageManager.PackageInfoFlags.of(archiveFlags.toLong()),
            )
          } else {
            @Suppress("DEPRECATION")
            guestContext.packageManager.getPackageArchiveInfo(session.packageRecord.baseApkPath, archiveFlags)
          }
        pkgInfo?.providers?.associateBy {
          com.example.registry.AxmlManifestParser.resolveClassName(session.packageRecord.packageName, it.name)
            ?: it.name
        }.orEmpty()
      }.getOrDefault(emptyMap())

    var initializedCount = 0
    var failedCount = 0
    declared.forEach { entry: VirtualProviderEntry ->
      runCatching {
        val cls = session.guestClassLoader.loadClass(entry.className)
        val provider = cls.getDeclaredConstructor().newInstance() as ContentProvider
        val primaryAuthority = entry.authorities.firstOrNull() ?: "${session.packageRecord.packageName}.provider"
        val info =
          if (VirtualRuntimeManager.isInitialized()) {
            VirtualRuntimeManager.packageManagerFacade.buildProviderInfo(
              pkg = session.packageRecord,
              entry = entry,
              appInfo = session.guestApplicationInfo,
            )
          } else {
            val archiveProvider = archiveProvidersByName[entry.className]
            val shouldGrantUri =
              entry.grantUriPermissions ||
                archiveProvider?.grantUriPermissions == true ||
                entry.className.contains("FileProvider", ignoreCase = true) ||
                entry.className.contains("CameraUIProvider", ignoreCase = true)
            val mergedMeta = android.os.Bundle()
            archiveProvider?.metaData?.let { mergedMeta.putAll(it) }
            entry.metaDataStrings.forEach { (k, v) -> mergedMeta.putString(k, v) }
            entry.metaDataXmlResources.forEach { (k, v) -> if (v != 0) mergedMeta.putInt(k, v) }
            ProviderInfo().apply {
              packageName = session.packageRecord.packageName
              name = entry.className
              authority = entry.authorities.joinToString(";")
              exported = entry.exported
              grantUriPermissions = shouldGrantUri
              metaData = if (mergedMeta.isEmpty) archiveProvider?.metaData else mergedMeta
              uriPermissionPatterns = archiveProvider?.uriPermissionPatterns
              pathPermissions = archiveProvider?.pathPermissions
              applicationInfo = session.guestApplicationInfo
            }
          }
        provider.attachInfo(guestContext, info)
        entry.authorities.ifEmpty { listOf(primaryAuthority) }.forEach { auth ->
          providersByKey[key(session.instanceId, auth)] = provider
        }
        initializedCount++
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          packageId = session.packageRecord.virtualPackageId,
          instanceId = session.instanceId,
          sessionId = session.sessionId,
          component = entry.className,
          event = "GUEST_PROVIDER_INITIALIZED",
          detail =
            "authorities=${entry.authorities.joinToString()} metaKeys=${info.metaData?.keySet()?.joinToString().orEmpty()}",
        )
      }.onFailure { err ->
        failedCount++
        RuntimeLogStore.log(
          level = LogLevel.ERROR,
          packageId = session.packageRecord.virtualPackageId,
          instanceId = session.instanceId,
          sessionId = session.sessionId,
          component = entry.className,
          event = "GUEST_PROVIDER_INIT_FAILED",
          throwable = err,
        )
      }
    }

    return AdapterProbeResult(
      component = "VirtualProviderRouter",
      status = if (failedCount == 0) CompatibilityStatus.EXPERIMENTAL else CompatibilityStatus.PARTIAL,
      detail = "Initialized $initializedCount/${declared.size} Guest ContentProvider(s) (internal authority mediation)",
    )
  }

  fun findProviderByAuthority(instanceId: String, authority: String): ContentProvider? =
    providersByKey[key(instanceId, authority)]

  fun buildHostRoutedUri(
    hostPackageName: String,
    instanceId: String,
    guestAuthority: String,
    relativePath: String,
  ): Uri {
    val cleanRel = relativePath.trimStart('/')
    return Uri.parse("content://$hostPackageName$hostAuthoritySuffix/$instanceId/$guestAuthority/$cleanRel")
  }

  fun resolveRoutedUri(uri: Uri): Triple<String, String, Uri>? {
    val segments = uri.pathSegments
    if (segments.size < 2) return null
    val instanceId = segments[0]
    val guestAuthority = segments[1]
    val remainder = segments.drop(2).joinToString("/")
    val guestUri =
      Uri.Builder()
        .scheme("content")
        .authority(guestAuthority)
        .apply {
          if (remainder.isNotEmpty()) appendEncodedPath(remainder)
          uri.encodedQuery?.let { encodedQuery(it) }
        }
        .build()
    return Triple(instanceId, guestAuthority, guestUri)
  }

  fun clearForInstance(instanceId: String) {
    val prefix = "$instanceId::"
    providersByKey.keys.filter { it.startsWith(prefix) }.forEach { k ->
      providersByKey.remove(k)?.let { runCatching { it.shutdown() } }
    }
  }
}
