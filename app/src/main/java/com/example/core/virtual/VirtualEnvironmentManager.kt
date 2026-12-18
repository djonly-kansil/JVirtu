package com.example.core.virtual

import android.content.Context
import android.net.Uri
import com.example.core.model.ClonedAppRecord
import com.example.core.model.HostGmsStatus
import com.example.core.model.InstalledHostApp
import com.example.core.model.StorageIsolationReport
import com.example.core.model.TreeCategory
import com.example.core.model.VirtualSpace
import com.example.core.model.VirtualTreeNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * Core Stage 1 Virtual Environment Manager for JVirtu.
 *
 * Manages DualSpace-compatible multi-user directory trees, deterministic UID allocation,
 * automatic host GMS/GSF internal provisioning per space, and isolated per-slot external storage.
 */
class VirtualEnvironmentManager(
    val paths: VirtualPaths,
    private val scanner: HostAppScanner,
) {

    constructor(context: Context, scanner: HostAppScanner) : this(
        paths = VirtualPaths(
            internalAppDataDir = context.dataDir,
            externalAppVirtualRoot = resolveExternalVirtualRoot(context),
        ),
        scanner = scanner,
    )

    suspend fun bootstrap(): HostGmsStatus = withContext(Dispatchers.IO) {
        ensureBaseSkeleton()

        var users = VirtualConfigCodec.readUserListXml(paths.userListXml)
        if (users.isEmpty()) {
            val defaultSpace = PersistedUserEntry(
                userId = 0,
                label = "Virtual 0",
                createdAt = System.currentTimeMillis(),
                gmsSynced = false,
                gsfSynced = false,
            )
            users = listOf(defaultSpace)
            VirtualConfigCodec.writeUserListXml(paths.userListXml, users)
            VirtualConfigCodec.writeUserProfileXml(paths.systemUserXml(0), defaultSpace)
            paths.systemUserDir(0).mkdirs()
            VirtualConfigCodec.writeUserSystemStubFiles(paths, 0, generateDeterministicMac(0))
        }

        users.forEach { user ->
            ensureUserDirectories(user.userId)
        }

        syncHostGmsAndGsfInternal()
    }

    suspend fun syncHostGmsAndGsfInternal(): HostGmsStatus = withContext(Dispatchers.IO) {
        val (gmsHost, gsfHost) = scanner.scanHostGoogleCore()
        val now = System.currentTimeMillis()

        val uidMap = VirtualConfigCodec.readUidListIni(paths.uidListIni)
        var uidChanged = false

        gmsHost?.let { gms ->
            if (!uidMap.containsKey(gms.packageName)) {
                uidMap[gms.packageName] = nextAvailableUid(uidMap)
                uidChanged = true
            }
            provisionPackageMetadata(gms, isGoogleCore = true)
        }

        gsfHost?.let { gsf ->
            if (!uidMap.containsKey(gsf.packageName)) {
                uidMap[gsf.packageName] = nextAvailableUid(uidMap)
                uidChanged = true
            }
            provisionPackageMetadata(gsf, isGoogleCore = true)
        }

        if (uidChanged) {
            VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
        }

        val currentUsers = VirtualConfigCodec.readUserListXml(paths.userListXml)
        val updatedUsers = currentUsers.map { user ->
            if (gmsHost != null) {
                provisionGmsUserTree(user.userId)
            }
            if (gsfHost != null) {
                provisionGsfUserTree(user.userId)
            }
            val updated = user.copy(
                gmsSynced = gmsHost != null,
                gsfSynced = gsfHost != null,
            )
            VirtualConfigCodec.writeUserProfileXml(paths.systemUserXml(user.userId), updated)
            updated
        }
        VirtualConfigCodec.writeUserListXml(paths.userListXml, updatedUsers)

        HostGmsStatus(
            gmsInstalled = gmsHost != null,
            gmsVersion = gmsHost?.versionName,
            gmsApkPath = gmsHost?.apkPath,
            gsfInstalled = gsfHost != null,
            gsfVersion = gsfHost?.versionName,
            gsfApkPath = gsfHost?.apkPath,
            lastSyncedAt = now,
        )
    }

    suspend fun createSpace(customLabel: String? = null): VirtualSpace = withContext(Dispatchers.IO) {
        ensureBaseSkeleton()
        val existing = VirtualConfigCodec.readUserListXml(paths.userListXml)
        val nextId = (existing.maxOfOrNull { it.userId } ?: -1) + 1
        val label = customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "Virtual $nextId"
        val mac = generateDeterministicMac(nextId)

        ensureUserDirectories(nextId)
        VirtualConfigCodec.writeUserSystemStubFiles(paths, nextId, mac)

        val (gmsHost, gsfHost) = scanner.scanHostGoogleCore()
        if (gmsHost != null) {
            provisionPackageMetadata(gmsHost, isGoogleCore = true)
            provisionGmsUserTree(nextId)
        }
        if (gsfHost != null) {
            provisionPackageMetadata(gsfHost, isGoogleCore = true)
            provisionGsfUserTree(nextId)
        }

        val entry = PersistedUserEntry(
            userId = nextId,
            label = label,
            createdAt = System.currentTimeMillis(),
            gmsSynced = gmsHost != null,
            gsfSynced = gsfHost != null,
        )
        VirtualConfigCodec.writeUserProfileXml(paths.systemUserXml(nextId), entry)
        VirtualConfigCodec.writeUserListXml(paths.userListXml, existing + entry)

        buildVirtualSpaceModel(entry, emptyList())
    }

    suspend fun renameSpace(userId: Int, newLabel: String): VirtualSpace? = withContext(Dispatchers.IO) {
        val trimmed = newLabel.trim()
        if (trimmed.isEmpty()) return@withContext null

        val users = VirtualConfigCodec.readUserListXml(paths.userListXml).toMutableList()
        val idx = users.indexOfFirst { it.userId == userId }
        if (idx < 0) return@withContext null

        val updatedEntry = users[idx].copy(label = trimmed)
        users[idx] = updatedEntry
        VirtualConfigCodec.writeUserProfileXml(paths.systemUserXml(userId), updatedEntry)
        VirtualConfigCodec.writeUserListXml(paths.userListXml, users)

        val bindings = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni)
            .filter { it.userId == userId }
        buildVirtualSpaceModel(updatedEntry, bindings)
    }

    suspend fun importApkUrisToSpace(
        context: Context,
        uris: List<Uri>,
        userId: Int,
    ): ClonedAppRecord = withContext(Dispatchers.IO) {
        val installer = VirtualApkInstaller(context, paths, scanner)
        val installed = installer.importFromUris(uris)
        cloneAppToSpace(installed, userId)
    }

    suspend fun installApkFilesToSpace(
        context: Context,
        files: List<File>,
        userId: Int,
    ): ClonedAppRecord = withContext(Dispatchers.IO) {
        val installer = VirtualApkInstaller(context, paths, scanner)
        val installed = installer.installFromLocalFiles(files)
        cloneAppToSpace(installed, userId)
    }

    suspend fun cloneAppToSpace(app: InstalledHostApp, userId: Int): ClonedAppRecord =
        withContext(Dispatchers.IO) {
            require(!VirtualPaths.isProtectedGoogleCore(app.packageName)) {
                "GMS dan GSF otomatis dikelola di root internal tiap ruang virtual."
            }
            ensureBaseSkeleton()
            ensureUserDirectories(userId)

            val resolvedAbis = scanner.inspectApkAbis(app.apkPath, app.nativeLibDir, app.splitApkPaths)
            val enrichedApp = app.copy(supportedAbis = resolvedAbis)
            provisionPackageMetadata(enrichedApp, isGoogleCore = false)

            val uidMap = VirtualConfigCodec.readUidListIni(paths.uidListIni)
            val uid = uidMap[app.packageName] ?: nextAvailableUid(uidMap).also { allocated ->
                uidMap[app.packageName] = allocated
                VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
            }

            val internalCe = paths.userAppDataDir(userId, app.packageName)
            val internalDe = paths.userDeAppDataDir(userId, app.packageName)
            val externalDir = paths.externalAppDataDir(userId, app.packageName)

            createStandardAppSubdirs(internalCe, includeWebView = true)
            createStandardAppSubdirs(internalDe, includeWebView = false)
            File(externalDir, "files").mkdirs()
            File(externalDir, "cache").mkdirs()

            val now = System.currentTimeMillis()
            val registry = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni).toMutableList()
            registry.removeAll { it.userId == userId && it.packageName == app.packageName }
            val binding = PersistedCloneBinding(
                userId = userId,
                packageName = app.packageName,
                virtualUid = uid,
                installedAt = now,
                gmsEnabled = true,
            )
            registry.add(binding)
            VirtualConfigCodec.writePackagesRegistryIni(paths.packagesIni, registry)

            ClonedAppRecord(
                packageName = app.packageName,
                userId = userId,
                virtualUid = uid,
                appName = app.appName,
                versionName = app.versionName,
                versionCode = app.versionCode,
                supportedAbis = resolvedAbis,
                gmsEnabled = true,
                internalDataPath = internalCe.absolutePath,
                internalDeDataPath = internalDe.absolutePath,
                externalDataPath = externalDir.absolutePath,
                installedAt = now,
                splitApkPaths = app.splitApkPaths,
            )
        }

    suspend fun clearCloneData(userId: Int, packageName: String) = withContext(Dispatchers.IO) {
        if (VirtualPaths.isProtectedGoogleCore(packageName)) return@withContext

        val internalCe = paths.userAppDataDir(userId, packageName)
        val internalDe = paths.userDeAppDataDir(userId, packageName)
        val externalDir = paths.externalAppDataDir(userId, packageName)

        internalCe.deleteRecursively()
        internalDe.deleteRecursively()
        externalDir.deleteRecursively()

        createStandardAppSubdirs(internalCe, includeWebView = true)
        createStandardAppSubdirs(internalDe, includeWebView = false)
        File(externalDir, "files").mkdirs()
        File(externalDir, "cache").mkdirs()

        com.example.core.runtime.hooks.VirtualNotificationStore(paths.notificationListIni)
            .clearClone(userId, packageName)
        com.example.core.runtime.hooks.VirtualJobStore(paths.jobListIni)
            .clearClone(userId, packageName)
    }

    suspend fun deleteSpace(userId: Int): Boolean = withContext(Dispatchers.IO) {
        if (userId <= 0) return@withContext false

        val users = VirtualConfigCodec.readUserListXml(paths.userListXml).toMutableList()
        val existed = users.removeAll { it.userId == userId }

        paths.userDir(userId).deleteRecursively()
        paths.userDeDir(userId).deleteRecursively()
        paths.externalSlotDir(userId).deleteRecursively()
        paths.systemUserDir(userId).deleteRecursively()
        paths.systemUserXml(userId).delete()

        val registry = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni).toMutableList()
        val removedPackages = registry.filter { it.userId == userId }.map { it.packageName }.distinct()
        registry.removeAll { it.userId == userId }
        VirtualConfigCodec.writePackagesRegistryIni(paths.packagesIni, registry)

        val uidMap = VirtualConfigCodec.readUidListIni(paths.uidListIni)
        var uidChanged = false
        removedPackages.forEach { pkg ->
            if (!VirtualPaths.isProtectedGoogleCore(pkg) && registry.none { it.packageName == pkg }) {
                paths.appPackageDir(pkg).deleteRecursively()
                if (uidMap.remove(pkg) != null) {
                    uidChanged = true
                }
            }
        }
        if (uidChanged) {
            VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
        }

        VirtualConfigCodec.writeUserListXml(paths.userListXml, users)
        com.example.core.runtime.hooks.VirtualAccountStore(paths.syncAccountsXml)
            .clearSlotAccounts(userId)
        com.example.core.runtime.hooks.VirtualNotificationStore(paths.notificationListIni)
            .clearSlot(userId)
        com.example.core.runtime.hooks.VirtualJobStore(paths.jobListIni)
            .clearSlot(userId)

        existed
    }

    suspend fun removeCloneFromSpace(userId: Int, packageName: String) = withContext(Dispatchers.IO) {
        if (VirtualPaths.isProtectedGoogleCore(packageName)) return@withContext

        paths.userAppDataDir(userId, packageName).deleteRecursively()
        paths.userDeAppDataDir(userId, packageName).deleteRecursively()
        paths.externalAppDataDir(userId, packageName).deleteRecursively()

        val registry = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni).toMutableList()
        registry.removeAll { it.userId == userId && it.packageName == packageName }
        VirtualConfigCodec.writePackagesRegistryIni(paths.packagesIni, registry)

        com.example.core.runtime.hooks.VirtualNotificationStore(paths.notificationListIni)
            .clearClone(userId, packageName)
        com.example.core.runtime.hooks.VirtualJobStore(paths.jobListIni)
            .clearClone(userId, packageName)

        val stillUsed = registry.any { it.packageName == packageName }
        if (!stillUsed) {
            paths.appPackageDir(packageName).deleteRecursively()
            val uidMap = VirtualConfigCodec.readUidListIni(paths.uidListIni)
            if (uidMap.remove(packageName) != null) {
                VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
            }
        }
    }

    suspend fun loadSpaces(): List<VirtualSpace> = withContext(Dispatchers.IO) {
        val users = VirtualConfigCodec.readUserListXml(paths.userListXml)
        val bindings = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni)
        users.map { user ->
            val slotClones = bindings.filter { it.userId == user.userId }
            buildVirtualSpaceModel(user, slotClones)
        }
    }

    suspend fun loadClones(): List<ClonedAppRecord> = withContext(Dispatchers.IO) {
        val bindings = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni)
        bindings.map { binding ->
            val meta = VirtualConfigCodec.readPackageIni(paths.appPackageIni(binding.packageName))
            ClonedAppRecord(
                packageName = binding.packageName,
                userId = binding.userId,
                virtualUid = binding.virtualUid,
                appName = meta?.appName ?: binding.packageName,
                versionName = meta?.versionName ?: "1.0",
                versionCode = meta?.versionCode ?: 1L,
                supportedAbis = meta?.supportedAbis ?: emptyList(),
                gmsEnabled = binding.gmsEnabled,
                internalDataPath = paths.userAppDataDir(binding.userId, binding.packageName).absolutePath,
                internalDeDataPath = paths.userDeAppDataDir(binding.userId, binding.packageName).absolutePath,
                externalDataPath = paths.externalAppDataDir(binding.userId, binding.packageName).absolutePath,
                installedAt = binding.installedAt,
                splitApkPaths = meta?.splitApkPaths ?: emptyList(),
            )
        }
    }

    suspend fun inspectVirtualTree(maxDepth: Int = 4): List<VirtualTreeNode> =
        withContext(Dispatchers.IO) {
            val nodes = mutableListOf<VirtualTreeNode>()
            if (paths.virtualRoot.exists()) {
                walkTree(
                    dir = paths.virtualRoot,
                    rootLabel = "internal/virtual",
                    relativeBase = "",
                    depth = 0,
                    maxDepth = maxDepth,
                    defaultCategory = TreeCategory.INTERNAL_ROOT,
                    out = nodes,
                )
            }
            if (paths.externalRoot.exists()) {
                walkTree(
                    dir = paths.externalRoot,
                    rootLabel = "sdcard/Android/data/com.jvirtu.virtual/virtual",
                    relativeBase = "",
                    depth = 0,
                    maxDepth = maxDepth,
                    defaultCategory = TreeCategory.EXTERNAL_SLOT,
                    out = nodes,
                )
            }
            nodes
        }

    suspend fun computeIsolationReport(): StorageIsolationReport = withContext(Dispatchers.IO) {
        val users = VirtualConfigCodec.readUserListXml(paths.userListXml)
        val clones = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni)

        var gmsInternalCount = 0
        var gsfInternalCount = 0
        users.forEach { user ->
            if (paths.userAppDataDir(user.userId, VirtualPaths.GMS_PACKAGE).exists()) gmsInternalCount++
            if (paths.userAppDataDir(user.userId, VirtualPaths.GSF_PACKAGE).exists()) gsfInternalCount++
        }

        val gmsLeakInExternal = users.any { user ->
            val slotExt = paths.externalSlotDir(user.userId)
            File(slotExt, VirtualPaths.GMS_PACKAGE).exists() ||
                File(slotExt, VirtualPaths.GSF_PACKAGE).exists()
        }

        StorageIsolationReport(
            internalVirtualRoot = paths.virtualRoot.absolutePath,
            externalVirtualRoot = paths.externalRoot.absolutePath,
            gmsInternalCount = gmsInternalCount,
            gsfInternalCount = gsfInternalCount,
            gmsLeakInExternal = gmsLeakInExternal,
            totalSpaces = users.size,
            totalClones = clones.size,
            totalInternalBytes = computeDirSize(paths.virtualRoot),
            totalExternalBytes = computeDirSize(paths.externalRoot),
        )
    }

    private fun ensureBaseSkeleton() {
        paths.virtualRoot.mkdirs()
        paths.dataRoot.mkdirs()
        paths.appRoot.mkdirs()
        paths.appSystemDir.mkdirs()
        paths.appSystemSyncDir.mkdirs()
        paths.systemRoot.mkdirs()
        paths.systemUsersDir.mkdirs()
        paths.userRoot.mkdirs()
        paths.userDeRoot.mkdirs()
        paths.frameworkLocationProviderDir.mkdirs()
        paths.optDir.mkdirs()
        paths.externalRoot.mkdirs()
        VirtualConfigCodec.writeSystemStubFiles(paths)
    }

    private fun ensureUserDirectories(userId: Int) {
        paths.systemUserDir(userId).mkdirs()
        paths.userDir(userId).mkdirs()
        paths.userDeDir(userId).mkdirs()
        paths.externalSlotDir(userId).mkdirs()
        val mac = generateDeterministicMac(userId)
        VirtualConfigCodec.writeUserSystemStubFiles(paths, userId, mac)
        val identity = VirtualConfigCodec.readDeviceIdentityIni(paths.userDeviceIdentityIni(userId), userId, mac)
        val gservicesFile = paths.userGservicesIni(userId)
        if (!gservicesFile.exists()) {
            VirtualConfigCodec.writeGservicesIni(
                gservicesFile,
                mapOf(
                    "android_id" to identity.gsfDecimalId,
                    "gms_isolation" to "internal_only",
                    "virtual_slot" to userId.toString(),
                ),
            )
        }
    }

    private fun provisionPackageMetadata(app: InstalledHostApp, isGoogleCore: Boolean) {
        paths.appPackageDir(app.packageName).mkdirs()
        val libDir = paths.appLibDir(app.packageName)
        libDir.mkdirs()
        app.supportedAbis.forEach { abi ->
            val abiFolderName = when (abi) {
                "arm64-v8a" -> "arm64"
                "armeabi-v7a" -> "arm"
                else -> abi
            }
            File(libDir, abiFolderName).mkdirs()
        }

        VirtualConfigCodec.writePackageIni(
            paths.appPackageIni(app.packageName),
            PersistedPackageMeta(
                packageName = app.packageName,
                appName = app.appName,
                versionName = app.versionName,
                versionCode = app.versionCode,
                apkPath = app.apkPath,
                nativeLibDir = app.nativeLibDir.orEmpty(),
                supportedAbis = app.supportedAbis,
                isGoogleCore = isGoogleCore,
                signatureSha256 = app.signatureSha256,
                updatedAt = System.currentTimeMillis(),
                splitApkPaths = app.splitApkPaths,
            ),
        )
        VirtualConfigCodec.writeSignatureIni(
            paths.appSignatureIni(app.packageName),
            app.packageName,
            app.signatureSha256,
        )
    }

    private fun provisionGmsUserTree(userId: Int) {
        val ce = paths.userAppDataDir(userId, VirtualPaths.GMS_PACKAGE)
        listOf(
            "app_APP",
            "app_chimera",
            "app_dg_cache",
            "app_pccache",
            "app_sslcache",
            "app_tmppccache",
            "cache",
            "code_cache",
            "databases",
            "files/phenotype/shared",
            "no_backup",
            "shared_prefs",
        ).forEach { File(ce, it).mkdirs() }

        val de = paths.userDeAppDataDir(userId, VirtualPaths.GMS_PACKAGE)
        listOf(
            "app_chimera/m",
            "app_chimera/modulesinit",
            "app_chimeradlm",
            "app_core_gcl",
            "app_extracted_libs",
            "cache",
            "databases",
            "files/phenotype/shared",
            "shared_prefs",
        ).forEach { File(de, it).mkdirs() }
    }

    private fun provisionGsfUserTree(userId: Int) {
        val ce = paths.userAppDataDir(userId, VirtualPaths.GSF_PACKAGE)
        listOf(
            "app_sslcache",
            "code_cache",
            "databases",
            "files/signatures",
            "shared_prefs",
        ).forEach { File(ce, it).mkdirs() }

        val de = paths.userDeAppDataDir(userId, VirtualPaths.GSF_PACKAGE)
        listOf("cache", "files", "shared_prefs").forEach { File(de, it).mkdirs() }
    }

    private fun createStandardAppSubdirs(baseDir: File, includeWebView: Boolean) {
        val dirs = mutableListOf("cache", "code_cache", "databases", "files", "shared_prefs", "no_backup")
        if (includeWebView) {
            dirs += listOf("app_webview", "app_textures")
        }
        dirs.forEach { File(baseDir, it).mkdirs() }
    }

    private fun buildVirtualSpaceModel(
        entry: PersistedUserEntry,
        slotClones: List<PersistedCloneBinding>,
    ): VirtualSpace {
        val macFile = paths.userWifiMacFile(entry.userId)
        val mac = if (macFile.exists()) macFile.readText().trim() else generateDeterministicMac(entry.userId)
        return VirtualSpace(
            userId = entry.userId,
            label = entry.label,
            createdAt = entry.createdAt,
            gmsSynced = paths.userAppDataDir(entry.userId, VirtualPaths.GMS_PACKAGE).exists(),
            gsfSynced = paths.userAppDataDir(entry.userId, VirtualPaths.GSF_PACKAGE).exists(),
            clonedCount = slotClones.size,
            internalBytes = computeDirSize(paths.userDir(entry.userId)) +
                computeDirSize(paths.userDeDir(entry.userId)),
            externalBytes = computeDirSize(paths.externalSlotDir(entry.userId)),
            wifiMacAddress = mac,
        )
    }

    private fun walkTree(
        dir: File,
        rootLabel: String,
        relativeBase: String,
        depth: Int,
        maxDepth: Int,
        defaultCategory: TreeCategory,
        out: MutableList<VirtualTreeNode>,
    ) {
        val displayName = if (depth == 0) rootLabel else dir.name
        val relPath = if (depth == 0) rootLabel else "$relativeBase/${dir.name}"
        val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: emptyList()

        val category = when {
            defaultCategory == TreeCategory.EXTERNAL_SLOT -> TreeCategory.EXTERNAL_SLOT
            relPath.contains(VirtualPaths.GMS_PACKAGE) || relPath.contains(VirtualPaths.GSF_PACKAGE) ->
                TreeCategory.GMS_GSF
            relPath.contains("/system") || relPath.endsWith(".ini") || relPath.endsWith(".xml") ->
                TreeCategory.SYSTEM_CONFIG
            relPath.contains("/user/") || relPath.contains("/user_de/") -> TreeCategory.USER_DATA
            else -> defaultCategory
        }

        out += VirtualTreeNode(
            name = displayName,
            relativePath = relPath,
            isDirectory = dir.isDirectory,
            sizeBytes = if (dir.isDirectory) 0L else dir.length(),
            childCount = children.size,
            category = category,
            depth = depth,
        )

        if (dir.isDirectory && depth < maxDepth) {
            children.take(28).forEach { child ->
                if (child.isDirectory) {
                    walkTree(child, rootLabel, relPath, depth + 1, maxDepth, defaultCategory, out)
                } else {
                    out += VirtualTreeNode(
                        name = child.name,
                        relativePath = "$relPath/${child.name}",
                        isDirectory = false,
                        sizeBytes = child.length(),
                        childCount = 0,
                        category = if (child.name.endsWith(".ini") || child.name.endsWith(".xml")) {
                            TreeCategory.SYSTEM_CONFIG
                        } else {
                            category
                        },
                        depth = depth + 1,
                    )
                }
            }
        }
    }

    private fun computeDirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { computeDirSize(it) } ?: 0L
    }

    private fun nextAvailableUid(uidMap: Map<String, Int>): Int {
        val currentMax = uidMap.values.maxOrNull() ?: 10000
        return currentMax + 1
    }

    private fun generateDeterministicMac(userId: Int): String {
        val rng = Random(userId * 7919L + 2026L)
        val octets = List(6) { idx ->
            val raw = rng.nextInt(0, 256)
            val adjusted = if (idx == 0) (raw and 0xFC) or 0x02 else raw
            String.format(Locale.US, "%02x", adjusted)
        }
        return octets.joinToString(":")
    }

    companion object {
        fun resolveExternalVirtualRoot(context: Context): File {
            val extFiles = context.getExternalFilesDir(null)
            return if (extFiles != null) {
                File(extFiles, "virtual")
            } else {
                File(context.filesDir, "virtual_external_fallback")
            }
        }
    }
}
