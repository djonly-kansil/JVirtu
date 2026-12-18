package com.example.registry

import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

class VirtualRegistryRepository(private val storageManager: VirtualStorageManager) {
  private val lock = Any()
  private val packagesFile = File(storageManager.registryDir(), "packages.json")
  private val instancesFile = File(storageManager.registryDir(), "instances.json")

  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val packageListAdapter =
    moshi.adapter<List<VirtualPackageRecord>>(
      Types.newParameterizedType(List::class.java, VirtualPackageRecord::class.java)
    ).indent("  ")
  private val instanceListAdapter =
    moshi.adapter<List<VirtualInstanceRecord>>(
      Types.newParameterizedType(List::class.java, VirtualInstanceRecord::class.java)
    ).indent("  ")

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
      val pkgName = resolvePackageNameLocked(virtualPackageId)
      val slotIndex = nextAvailableSlotLocked(virtualPackageId, pkgName)
      val existingCount = _instances.value.count { it.virtualPackageId == virtualPackageId }
      val id = "inst_${UUID.randomUUID().toString().take(8)}"
      val label = displayName?.takeIf { it.isNotBlank() } ?: "Instance ${slotIndex + 1}"
      storageManager.registerInstanceSlot(id, slotIndex, pkgName)
      storageManager.instancePaths(id)
      val instance =
        VirtualInstanceRecord(
          instanceId = id,
          virtualPackageId = virtualPackageId,
          displayName = label,
          badgeColorIndex = (existingCount + slotIndex) % 6,
          slotIndex = slotIndex,
          packageName = pkgName,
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

  fun duplicateWithData(
    sourceInstanceId: String,
    newDisplayName: String? = null,
  ): Result<VirtualInstanceRecord> = synchronized(lock) {
    val source =
      _instances.value.firstOrNull { it.instanceId == sourceInstanceId }
        ?: return@synchronized Result.failure(IllegalArgumentException("Source instance not found"))

    val pkgName =
      source.packageName.takeIf { it.isNotBlank() } ?: resolvePackageNameLocked(source.virtualPackageId)
    val slotIndex = nextAvailableSlotLocked(source.virtualPackageId, pkgName)
    val newId = "inst_${UUID.randomUUID().toString().take(8)}"
    val label =
      newDisplayName?.takeIf { it.isNotBlank() } ?: "${source.displayName} (Copy)"
    val result = runCatching {
      storageManager.registerInstanceSlot(newId, slotIndex, pkgName)
      storageManager.duplicateInstanceData(source.instanceId, newId)
      val copy =
        VirtualInstanceRecord(
          instanceId = newId,
          virtualPackageId = source.virtualPackageId,
          displayName = label,
          badgeColorIndex = (source.badgeColorIndex + 1) % 6,
          slotIndex = slotIndex,
          packageName = pkgName,
          createdAtMillis = System.currentTimeMillis(),
          lastLaunchedAtMillis = null,
          status = InstanceStatus.STOPPED,
        )
      val updated = _instances.value + copy
      _instances.value = updated
      saveInstancesLocked(updated)
      copy
    }
    if (result.isFailure) {
      storageManager.deleteInstanceStorage(newId)
    }
    result
  }

  fun renameInstance(instanceId: String, newName: String) {
    val trimmed = newName.trim()
    if (trimmed.isEmpty()) return
    synchronized(lock) {
      val updated =
        _instances.value.map { if (it.instanceId == instanceId) it.copy(displayName = trimmed) else it }
      _instances.value = updated
      saveInstancesLocked(updated)
    }
  }

  fun updateInstanceBadgeColor(instanceId: String, badgeColorIndex: Int) {
    synchronized(lock) {
      val updated =
        _instances.value.map {
          if (it.instanceId == instanceId) it.copy(badgeColorIndex = badgeColorIndex) else it
        }
      _instances.value = updated
      saveInstancesLocked(updated)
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

  private fun resolvePackageNameLocked(virtualPackageId: String): String {
    val pkg = _packages.value.firstOrNull { it.virtualPackageId == virtualPackageId }
    if (pkg != null && pkg.packageName.isNotBlank()) return pkg.packageName
    // Fallback: strip trailing _<8hex> hash if package record not found
    val candidate = virtualPackageId.replace(Regex("_[0-9a-fA-F]{8}$"), "")
    return candidate.ifBlank { virtualPackageId }
  }

  private fun nextAvailableSlotLocked(virtualPackageId: String, packageName: String): Int {
    val usedSlots =
      _instances.value
        .filter {
          it.virtualPackageId == virtualPackageId ||
            (packageName.isNotBlank() && it.packageName == packageName)
        }
        .map { it.slotIndex }
        .toSet()
    var slot = 0
    while (slot in usedSlots) {
      slot++
    }
    return slot
  }

  private fun loadAll() {
    synchronized(lock) {
      _packages.value = readPackagesLocked()
      val rawInstances = readInstancesLocked()
      val assignedByPkg = mutableMapOf<String, MutableSet<Int>>()

      val normalized =
        rawInstances.map { raw ->
          val resolvedPkg =
            raw.packageName.takeIf { it.isNotBlank() } ?: resolvePackageNameLocked(raw.virtualPackageId)
          val used = assignedByPkg.getOrPut(resolvedPkg) { mutableSetOf() }
          val resolvedSlot =
            if (raw.packageName.isNotBlank() && raw.slotIndex !in used) {
              raw.slotIndex
            } else {
              var s = 0
              while (s in used) s++
              s
            }
          used.add(resolvedSlot)
          storageManager.registerInstanceSlot(raw.instanceId, resolvedSlot, resolvedPkg)
          storageManager.instancePaths(raw.instanceId)
          val stopped = if (raw.status == InstanceStatus.RUNNING) InstanceStatus.STOPPED else raw.status
          raw.copy(
            slotIndex = resolvedSlot,
            packageName = resolvedPkg,
            status = stopped,
          )
        }

      _instances.value = normalized
      saveInstancesLocked(normalized)
    }
  }

  private fun readPackagesLocked(): List<VirtualPackageRecord> {
    if (!packagesFile.exists()) return emptyList()
    return runCatching {
      packageListAdapter.fromJson(packagesFile.readText(Charsets.UTF_8)) ?: emptyList()
    }.getOrDefault(emptyList())
  }

  private fun savePackagesLocked(list: List<VirtualPackageRecord>) {
    storageManager.writeAtomicText(packagesFile, packageListAdapter.toJson(list))
  }

  private fun readInstancesLocked(): List<VirtualInstanceRecord> {
    if (!instancesFile.exists()) return emptyList()
    return runCatching {
      instanceListAdapter.fromJson(instancesFile.readText(Charsets.UTF_8)) ?: emptyList()
    }.getOrDefault(emptyList())
  }

  private fun saveInstancesLocked(list: List<VirtualInstanceRecord>) {
    storageManager.writeAtomicText(instancesFile, instanceListAdapter.toJson(list))
  }
}
