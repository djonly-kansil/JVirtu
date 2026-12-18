package com.example.registry

import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class VirtualRegistryRepository(private val storageManager: VirtualStorageManager) {
  private val lock = Any()
  private val packagesFile = File(storageManager.registryDir(), "packages.json")
  private val instancesFile = File(storageManager.registryDir(), "instances.json")

  private val _packages = MutableStateFlow<List<VirtualPackageRecord>>(emptyList())
  val packages: StateFlow<List<VirtualPackageRecord>> = _packages.asStateFlow()

  private val _instances = MutableStateFlow<List<VirtualInstanceRecord>>(emptyList())
  val instances: StateFlow<List<VirtualInstanceRecord>> = _instances.asStateFlow()

  init {
    loadAll()
  }

  fun upsertPackage(pkg: VirtualPackageRecord) {
    synchronized(lock) {
      val updated =
        _packages.value.filterNot {
          it.virtualPackageId == pkg.virtualPackageId || it.packageName == pkg.packageName
        } + pkg
      _packages.value = updated
      savePackagesLocked(updated)
    }
  }

  fun deletePackageIfUnused(virtualPackageId: String): Result<Unit> = synchronized(lock) {
    val activeRefs = _instances.value.count { it.virtualPackageId == virtualPackageId }
    if (activeRefs > 0) {
      return@synchronized Result.failure(
        IllegalStateException("Cannot delete package: $activeRefs instance(s) still depend on it.")
      )
    }
    storageManager.deleteVirtualPackageStorage(virtualPackageId)
    val updated = _packages.value.filterNot { it.virtualPackageId == virtualPackageId }
    _packages.value = updated
    savePackagesLocked(updated)
    Result.success(Unit)
  }

  fun createEmptyInstance(virtualPackageId: String, displayName: String? = null): VirtualInstanceRecord {
    return synchronized(lock) {
      val existingCount = _instances.value.count { it.virtualPackageId == virtualPackageId }
      val id = "inst_${UUID.randomUUID().toString().take(8)}"
      val label = displayName?.takeIf { it.isNotBlank() } ?: "Instance ${existingCount + 1}"
      storageManager.instancePaths(id)
      val instance =
        VirtualInstanceRecord(
          instanceId = id,
          virtualPackageId = virtualPackageId,
          displayName = label,
          createdAtMillis = System.currentTimeMillis(),
          lastLaunchedAtMillis = null,
          status = InstanceStatus.STOPPED,
        )
      val updated = _instances.value + instance
      _instances.value = updated
      saveInstancesLocked(updated)
      instance
    }
  }

  fun updateInstanceState(
    instanceId: String,
    status: InstanceStatus,
    lastLaunchedAtMillis: Long? = null,
    lastError: String? = null,
  ) {
    synchronized(lock) {
      val updated =
        _instances.value.map { inst ->
          if (inst.instanceId == instanceId) {
            inst.copy(
              status = status,
              lastLaunchedAtMillis = lastLaunchedAtMillis ?: inst.lastLaunchedAtMillis,
              lastError = lastError,
            )
          } else {
            inst
          }
        }
      _instances.value = updated
      saveInstancesLocked(updated)
    }
  }

  fun deleteInstance(instanceId: String) {
    synchronized(lock) {
      storageManager.deleteInstanceStorage(instanceId)
      val updated = _instances.value.filterNot { it.instanceId == instanceId }
      _instances.value = updated
      saveInstancesLocked(updated)
    }
  }

  fun findPackage(virtualPackageId: String): VirtualPackageRecord? =
    _packages.value.firstOrNull { it.virtualPackageId == virtualPackageId }

  fun findPackageByPackageName(packageName: String): VirtualPackageRecord? =
    _packages.value.firstOrNull { it.packageName == packageName }

  fun findInstance(instanceId: String): VirtualInstanceRecord? =
    _instances.value.firstOrNull { it.instanceId == instanceId }

  private fun loadAll() {
    synchronized(lock) {
      _packages.value = readPackagesLocked()
      _instances.value =
        readInstancesLocked().map { inst ->
          if (inst.status == InstanceStatus.RUNNING) inst.copy(status = InstanceStatus.STOPPED) else inst
        }
      saveInstancesLocked(_instances.value)
    }
  }

  private fun readPackagesLocked(): List<VirtualPackageRecord> {
    if (!packagesFile.exists()) return emptyList()
    return runCatching {
      val arr = JSONArray(packagesFile.readText(Charsets.UTF_8))
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          val importedAt = o.getLong("importedAtMillis")
          add(
            VirtualPackageRecord(
              virtualPackageId = o.getString("virtualPackageId"),
              packageName = o.getString("packageName"),
              label = o.getString("label"),
              versionCode = o.getLong("versionCode"),
              versionName = o.getString("versionName"),
              minSdk = o.getInt("minSdk"),
              targetSdk = o.getInt("targetSdk"),
              applicationClassName = o.optString("applicationClassName").takeIf { it.isNotBlank() },
              appComponentFactoryClassName =
                o.optString("appComponentFactoryClassName").takeIf { it.isNotBlank() },
              launchActivityClassName =
                o.optString("launchActivityClassName").takeIf { it.isNotBlank() },
              declaredActivities = o.optJSONArray("declaredActivities").toStringList(),
              signerDigests = o.optJSONArray("signerDigests").toStringList(),
              supportedAbisInApk = o.optJSONArray("supportedAbisInApk").toStringList(),
              apkSha256 = o.getString("apkSha256"),
              apkSizeBytes = o.getLong("apkSizeBytes"),
              baseApkPath = o.getString("baseApkPath"),
              splitNames = o.optJSONArray("splitNames").toStringList(),
              splitApkPaths = o.optJSONArray("splitApkPaths").toStringList(),
              requestedPermissions = o.optJSONArray("requestedPermissions").toStringList(),
              compatibilityNotes = o.optJSONArray("compatibilityNotes").toStringList(),
              importedAtMillis = importedAt,
              updatedAtMillis = o.optLong("updatedAtMillis", importedAt),
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun savePackagesLocked(list: List<VirtualPackageRecord>) {
    val arr = JSONArray()
    list.forEach { p ->
      arr.put(
        JSONObject().apply {
          put("virtualPackageId", p.virtualPackageId)
          put("packageName", p.packageName)
          put("label", p.label)
          put("versionCode", p.versionCode)
          put("versionName", p.versionName)
          put("minSdk", p.minSdk)
          put("targetSdk", p.targetSdk)
          put("applicationClassName", p.applicationClassName.orEmpty())
          put("appComponentFactoryClassName", p.appComponentFactoryClassName.orEmpty())
          put("launchActivityClassName", p.launchActivityClassName.orEmpty())
          put("declaredActivities", JSONArray(p.declaredActivities))
          put("signerDigests", JSONArray(p.signerDigests))
          put("supportedAbisInApk", JSONArray(p.supportedAbisInApk))
          put("apkSha256", p.apkSha256)
          put("apkSizeBytes", p.apkSizeBytes)
          put("baseApkPath", p.baseApkPath)
          put("splitNames", JSONArray(p.splitNames))
          put("splitApkPaths", JSONArray(p.splitApkPaths))
          put("requestedPermissions", JSONArray(p.requestedPermissions))
          put("compatibilityNotes", JSONArray(p.compatibilityNotes))
          put("importedAtMillis", p.importedAtMillis)
          put("updatedAtMillis", p.updatedAtMillis)
        }
      )
    }
    storageManager.writeAtomicText(packagesFile, arr.toString(2))
  }

  private fun readInstancesLocked(): List<VirtualInstanceRecord> {
    if (!instancesFile.exists()) return emptyList()
    return runCatching {
      val arr = JSONArray(instancesFile.readText(Charsets.UTF_8))
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          add(
            VirtualInstanceRecord(
              instanceId = o.getString("instanceId"),
              virtualPackageId = o.getString("virtualPackageId"),
              displayName = o.getString("displayName"),
              createdAtMillis = o.getLong("createdAtMillis"),
              lastLaunchedAtMillis =
                if (o.isNull("lastLaunchedAtMillis")) null else o.getLong("lastLaunchedAtMillis"),
              status =
                runCatching { InstanceStatus.valueOf(o.getString("status")) }
                  .getOrDefault(InstanceStatus.STOPPED),
              lastError = o.optString("lastError").takeIf { it.isNotBlank() },
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun saveInstancesLocked(list: List<VirtualInstanceRecord>) {
    val arr = JSONArray()
    list.forEach { inst ->
      arr.put(
        JSONObject().apply {
          put("instanceId", inst.instanceId)
          put("virtualPackageId", inst.virtualPackageId)
          put("displayName", inst.displayName)
          put("createdAtMillis", inst.createdAtMillis)
          put("lastLaunchedAtMillis", inst.lastLaunchedAtMillis ?: JSONObject.NULL)
          put("status", inst.status.name)
          put("lastError", inst.lastError.orEmpty())
        }
      )
    }
    storageManager.writeAtomicText(instancesFile, arr.toString(2))
  }

  private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList {
      for (i in 0 until length()) {
        add(getString(i))
      }
    }
  }
}
