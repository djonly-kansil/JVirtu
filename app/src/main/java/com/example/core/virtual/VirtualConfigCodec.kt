package com.example.core.virtual

import com.example.core.model.VirtualAccountRecord
import com.example.core.model.VirtualDeviceIdentity
import java.io.File
import java.util.Locale
import java.util.Properties
import java.util.UUID
import kotlin.random.Random

data class PersistedUserEntry(
    val userId: Int,
    val label: String,
    val createdAt: Long,
    val gmsSynced: Boolean,
    val gsfSynced: Boolean,
)

data class PersistedPackageMeta(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val apkPath: String,
    val nativeLibDir: String,
    val supportedAbis: List<String>,
    val isGoogleCore: Boolean,
    val signatureSha256: String,
    val updatedAt: Long,
    val splitApkPaths: List<String> = emptyList(),
)

data class PersistedCloneBinding(
    val userId: Int,
    val packageName: String,
    val virtualUid: Int,
    val installedAt: Long,
    val gmsEnabled: Boolean,
)

/**
 * Reads and writes DualSpace-style INI and XML configuration files inside
 * virtual/data/system/users/ and virtual/data/app/system/.
 */
object VirtualConfigCodec {

    fun writeUserListXml(file: File, users: List<PersistedUserEntry>) {
        file.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n")
        sb.append("<users nextSerialNumber=\"${(users.maxOfOrNull { it.userId } ?: -1) + 1}\" version=\"1\">\n")
        users.sortedBy { it.userId }.forEach { u ->
            sb.append("    <user id=\"${u.userId}\" name=\"${escapeXml(u.label)}\" created=\"${u.createdAt}\" gmsSynced=\"${u.gmsSynced}\" gsfSynced=\"${u.gsfSynced}\" />\n")
        }
        sb.append("</users>\n")
        file.writeText(sb.toString())
    }

    fun readUserListXml(file: File): List<PersistedUserEntry> {
        if (!file.exists()) return emptyList()
        val content = file.readText()
        val regex = Regex("""<user\s+([^/>]+?)\s*/>""")
        return regex.findAll(content).mapNotNull { match ->
            val attrs = parseXmlAttributes(match.groupValues[1])
            val id = attrs["id"]?.toIntOrNull() ?: return@mapNotNull null
            PersistedUserEntry(
                userId = id,
                label = unescapeXml(attrs["name"] ?: "Virtual $id"),
                createdAt = attrs["created"]?.toLongOrNull() ?: System.currentTimeMillis(),
                gmsSynced = attrs["gmsSynced"]?.toBooleanStrictOrNull() ?: false,
                gsfSynced = attrs["gsfSynced"]?.toBooleanStrictOrNull() ?: false,
            )
        }.toList().sortedBy { it.userId }
    }

    fun writeUserProfileXml(file: File, entry: PersistedUserEntry) {
        file.parentFile?.mkdirs()
        val xml = buildString {
            append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n")
            append("<user id=\"${entry.userId}\" serialNumber=\"${entry.userId}\" flags=\"19\" created=\"${entry.createdAt}\" lastLoggedIn=\"${entry.createdAt}\">\n")
            append("    <name>${escapeXml(entry.label)}</name>\n")
            append("    <gmsSynced>${entry.gmsSynced}</gmsSynced>\n")
            append("    <gsfSynced>${entry.gsfSynced}</gsfSynced>\n")
            append("</user>\n")
        }
        file.writeText(xml)
    }

    fun writePackageIni(file: File, meta: PersistedPackageMeta) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            setProperty("package", meta.packageName)
            setProperty("appName", meta.appName)
            setProperty("versionName", meta.versionName)
            setProperty("versionCode", meta.versionCode.toString())
            setProperty("apkPath", meta.apkPath)
            setProperty("nativeLibDir", meta.nativeLibDir)
            setProperty("supportedAbis", meta.supportedAbis.joinToString(","))
            setProperty("isGoogleCore", meta.isGoogleCore.toString())
            setProperty("updatedAt", meta.updatedAt.toString())
            setProperty("splitApkPaths", meta.splitApkPaths.joinToString("|"))
        }
        file.outputStream().use { props.store(it, "JVirtu Package Metadata") }
    }

    fun readPackageIni(file: File): PersistedPackageMeta? {
        if (!file.exists()) return null
        val props = Properties().apply { file.inputStream().use { load(it) } }
        val pkg = props.getProperty("package") ?: return null
        return PersistedPackageMeta(
            packageName = pkg,
            appName = props.getProperty("appName", pkg),
            versionName = props.getProperty("versionName", "1.0"),
            versionCode = props.getProperty("versionCode", "1")?.toLongOrNull() ?: 1L,
            apkPath = props.getProperty("apkPath", ""),
            nativeLibDir = props.getProperty("nativeLibDir", ""),
            supportedAbis = props.getProperty("supportedAbis", "")
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() },
            isGoogleCore = props.getProperty("isGoogleCore", "false").toBoolean(),
            signatureSha256 = "",
            updatedAt = props.getProperty("updatedAt", "0")?.toLongOrNull() ?: 0L,
            splitApkPaths = props.getProperty("splitApkPaths", "")
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() },
        )
    }

    fun writeSignatureIni(file: File, packageName: String, sha256: String) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            setProperty("package", packageName)
            setProperty("sha256", sha256)
        }
        file.outputStream().use { props.store(it, "JVirtu Package Signature") }
    }

    fun writeUidListIni(uidFile: File, backupFile: File, uidMap: Map<String, Int>) {
        uidFile.parentFile?.mkdirs()
        if (uidFile.exists()) {
            uidFile.copyTo(backupFile, overwrite = true)
        }
        val props = Properties().apply {
            uidMap.entries.sortedBy { it.value }.forEach { (pkg, uid) ->
                setProperty(pkg, uid.toString())
            }
        }
        uidFile.outputStream().use { props.store(it, "JVirtu Virtual UID Allocation Table") }
    }

    fun readUidListIni(uidFile: File): MutableMap<String, Int> {
        val result = linkedMapOf<String, Int>()
        if (!uidFile.exists()) return result
        val props = Properties().apply { uidFile.inputStream().use { load(it) } }
        props.stringPropertyNames().forEach { pkg ->
            props.getProperty(pkg)?.toIntOrNull()?.let { uid -> result[pkg] = uid }
        }
        return result
    }

    fun writePackagesRegistryIni(file: File, bindings: List<PersistedCloneBinding>) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            bindings.sortedWith(compareBy({ it.userId }, { it.packageName })).forEach { b ->
                setProperty(
                    "${b.userId}:${b.packageName}",
                    "${b.virtualUid}|${b.installedAt}|${b.gmsEnabled}",
                )
            }
        }
        file.outputStream().use { props.store(it, "JVirtu Slot-to-Package Bindings") }
    }

    fun readPackagesRegistryIni(file: File): List<PersistedCloneBinding> {
        if (!file.exists()) return emptyList()
        val props = Properties().apply { file.inputStream().use { load(it) } }
        return props.stringPropertyNames().mapNotNull { key ->
            val parts = key.split(':', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val userId = parts[0].toIntOrNull() ?: return@mapNotNull null
            val pkg = parts[1]
            val values = props.getProperty(key).orEmpty().split('|')
            val uid = values.getOrNull(0)?.toIntOrNull() ?: 10001
            val installedAt = values.getOrNull(1)?.toLongOrNull() ?: 0L
            val gmsEnabled = values.getOrNull(2)?.toBooleanStrictOrNull() ?: true
            PersistedCloneBinding(
                userId = userId,
                packageName = pkg,
                virtualUid = uid,
                installedAt = installedAt,
                gmsEnabled = gmsEnabled,
            )
        }.sortedWith(compareBy({ it.userId }, { it.packageName }))
    }

    fun writeSystemStubFiles(paths: VirtualPaths) {
        paths.appSystemDir.mkdirs()
        paths.appSystemSyncDir.mkdirs()
        if (!paths.configsIni.exists()) {
            paths.configsIni.writeText(
                """
                # JVirtu Engine Configuration (Stage 1)
                engine.name=JVirtu
                engine.package=com.jvirtu.virtual
                engine.abis=arm64-v8a,armeabi-v7a
                gms.isolation=internal_only
                ext.isolation=per_slot_android_data
                """.trimIndent() + "\n"
            )
        }
        if (!paths.deviceConfigIni.exists()) {
            paths.deviceConfigIni.writeText(
                """
                # Host-Derived Virtual Device Profile
                sdk.min=29
                sdk.target=35
                abi.primary=arm64-v8a
                abi.secondary=armeabi-v7a
                """.trimIndent() + "\n"
            )
        }
        if (!paths.jobListIni.exists()) paths.jobListIni.writeText("# JVirtu Scheduled Jobs\n")
        if (!paths.notificationListIni.exists()) paths.notificationListIni.writeText("# JVirtu Notification Channels\n")
        if (!paths.virtualLocIni.exists()) paths.virtualLocIni.writeText("mockLocationEnabled=false\n")
        if (!paths.syncAccountsXml.exists()) {
            paths.syncAccountsXml.writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<accounts />\n")
        }
        if (!paths.syncPendingXml.exists()) {
            paths.syncPendingXml.writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<pending />\n")
        }
    }

    fun writeUserSystemStubFiles(paths: VirtualPaths, userId: Int, wifiMac: String) {
        paths.userSystemDir(userId).mkdirs()
        val settingsFile = paths.userSettingsIni(userId)
        if (!settingsFile.exists()) {
            settingsFile.writeText(
                """
                userId=$userId
                gmsEnabled=true
                gsfEnabled=true
                externalIsolation=true
                """.trimIndent() + "\n"
            )
        }
        val macFile = paths.userWifiMacFile(userId)
        if (!macFile.exists()) {
            macFile.writeText(wifiMac)
        }
        val identityFile = paths.userDeviceIdentityIni(userId)
        if (!identityFile.exists()) {
            writeDeviceIdentityIni(identityFile, generateDeterministicIdentity(userId, wifiMac))
        }
    }

    fun generateDeterministicIdentity(userId: Int, wifiMac: String): VirtualDeviceIdentity {
        val rng = Random(userId * 104729L + 0x4A564952L)
        val androidId = buildString {
            repeat(16) { append(rng.nextInt(0, 16).toString(16)) }
        }
        val gsfDecimal = (1000000000000000000L + rng.nextLong(0L, 7999999999999999999L)).toString()
        val btMac = List(6) { idx ->
            val raw = rng.nextInt(0, 256)
            val adj = if (idx == 0) (raw and 0xFC) or 0x02 else raw
            String.format(Locale.US, "%02x", adj)
        }.joinToString(":")
        val serial = "JV${String.format(Locale.US, "%04X", (userId + 1) * 7919 and 0xFFFF)}" +
            buildString { repeat(6) { append(rng.nextInt(0, 16).toString(16).uppercase(Locale.US)) } }
        val adId = UUID(rng.nextLong(), rng.nextLong()).toString()
        return VirtualDeviceIdentity(
            userId = userId,
            androidId = androidId,
            gsfDecimalId = gsfDecimal,
            wifiMacAddress = wifiMac,
            bluetoothMacAddress = btMac,
            serialNumber = serial,
            advertisingId = adId,
            createdAt = System.currentTimeMillis(),
        )
    }

    fun writeDeviceIdentityIni(file: File, identity: VirtualDeviceIdentity) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            setProperty("userId", identity.userId.toString())
            setProperty("androidId", identity.androidId)
            setProperty("gsfDecimalId", identity.gsfDecimalId)
            setProperty("wifiMacAddress", identity.wifiMacAddress)
            setProperty("bluetoothMacAddress", identity.bluetoothMacAddress)
            setProperty("serialNumber", identity.serialNumber)
            setProperty("advertisingId", identity.advertisingId)
            setProperty("createdAt", identity.createdAt.toString())
        }
        file.outputStream().use { props.store(it, "JVirtu Virtual Device Identity") }
    }

    fun readDeviceIdentityIni(file: File, userId: Int, fallbackWifiMac: String): VirtualDeviceIdentity {
        if (!file.exists()) {
            return generateDeterministicIdentity(userId, fallbackWifiMac).also {
                writeDeviceIdentityIni(file, it)
            }
        }
        val props = Properties().apply { file.inputStream().use { load(it) } }
        val generated = generateDeterministicIdentity(userId, fallbackWifiMac)
        return VirtualDeviceIdentity(
            userId = props.getProperty("userId")?.toIntOrNull() ?: userId,
            androidId = props.getProperty("androidId")?.takeIf { it.isNotBlank() } ?: generated.androidId,
            gsfDecimalId = props.getProperty("gsfDecimalId")?.takeIf { it.isNotBlank() } ?: generated.gsfDecimalId,
            wifiMacAddress = props.getProperty("wifiMacAddress")?.takeIf { it.isNotBlank() } ?: fallbackWifiMac,
            bluetoothMacAddress = props.getProperty("bluetoothMacAddress")?.takeIf { it.isNotBlank() } ?: generated.bluetoothMacAddress,
            serialNumber = props.getProperty("serialNumber")?.takeIf { it.isNotBlank() } ?: generated.serialNumber,
            advertisingId = props.getProperty("advertisingId")?.takeIf { it.isNotBlank() } ?: generated.advertisingId,
            createdAt = props.getProperty("createdAt")?.toLongOrNull() ?: generated.createdAt,
        )
    }

    fun writeGservicesIni(file: File, values: Map<String, String>) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            values.forEach { (k, v) -> setProperty(k, v) }
        }
        file.outputStream().use { props.store(it, "JVirtu Slot Gservices Store") }
    }

    fun readGservicesIni(file: File): MutableMap<String, String> {
        val out = linkedMapOf<String, String>()
        if (!file.exists()) return out
        val props = Properties().apply { file.inputStream().use { load(it) } }
        props.stringPropertyNames().forEach { key ->
            props.getProperty(key)?.let { value -> out[key] = value }
        }
        return out
    }

    fun writeAccountsXml(file: File, accounts: List<VirtualAccountRecord>) {
        file.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n")
        sb.append("<accounts version=\"2\">\n")
        accounts.sortedWith(compareBy({ it.userId }, { it.type }, { it.name })).forEach { acc ->
            sb.append(
                "    <account userId=\"${acc.userId}\" name=\"${escapeXml(acc.name)}\" " +
                    "type=\"${escapeXml(acc.type)}\" password=\"${escapeXml(acc.password)}\" " +
                    "updatedAt=\"${acc.updatedAt}\">\n",
            )
            acc.authTokens.forEach { (tokenType, tokenValue) ->
                sb.append("        <authtoken type=\"${escapeXml(tokenType)}\" value=\"${escapeXml(tokenValue)}\" />\n")
            }
            acc.userData.forEach { (key, value) ->
                sb.append("        <userdata key=\"${escapeXml(key)}\" value=\"${escapeXml(value)}\" />\n")
            }
            sb.append("    </account>\n")
        }
        sb.append("</accounts>\n")
        file.writeText(sb.toString())
    }

    fun readAccountsXml(file: File): List<VirtualAccountRecord> {
        if (!file.exists()) return emptyList()
        val content = file.readText()
        val blockRegex = Regex("""<account\s+([^>]+?)>(.*?)</account>""", RegexOption.DOT_MATCHES_ALL)
        val tokenRegex = Regex("""<authtoken\s+([^/>]+?)\s*/>""")
        val dataRegex = Regex("""<userdata\s+([^/>]+?)\s*/>""")

        return blockRegex.findAll(content).mapNotNull { match ->
            val attrs = parseXmlAttributes(match.groupValues[1])
            val userId = attrs["userId"]?.toIntOrNull() ?: return@mapNotNull null
            val name = unescapeXml(attrs["name"] ?: return@mapNotNull null)
            val type = unescapeXml(attrs["type"] ?: return@mapNotNull null)
            val password = unescapeXml(attrs["password"].orEmpty())
            val updatedAt = attrs["updatedAt"]?.toLongOrNull() ?: 0L
            val inner = match.groupValues[2]

            val tokens = linkedMapOf<String, String>()
            tokenRegex.findAll(inner).forEach { m ->
                val a = parseXmlAttributes(m.groupValues[1])
                val tType = a["type"]?.let(::unescapeXml)
                val tVal = a["value"]?.let(::unescapeXml)
                if (tType != null && tVal != null) tokens[tType] = tVal
            }

            val data = linkedMapOf<String, String>()
            dataRegex.findAll(inner).forEach { m ->
                val a = parseXmlAttributes(m.groupValues[1])
                val k = a["key"]?.let(::unescapeXml)
                val v = a["value"]?.let(::unescapeXml)
                if (k != null && v != null) data[k] = v
            }

            VirtualAccountRecord(
                userId = userId,
                name = name,
                type = type,
                password = password,
                authTokens = tokens,
                userData = data,
                updatedAt = updatedAt,
            )
        }.toList()
    }

    fun writeNotificationListIni(file: File, records: List<com.example.core.model.VirtualNotificationRecord>) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            records.sortedWith(compareBy({ it.userId }, { it.packageName }, { it.originalId })).forEach { r ->
                val key = "${r.userId}:${r.packageName}:${r.originalId}"
                setProperty(
                    key,
                    listOf(
                        r.virtualId.toString(),
                        r.tag.replace("|", "_"),
                        r.channelId.replace("|", "_"),
                        r.title.replace("|", "_"),
                        r.postedAt.toString(),
                    ).joinToString("|"),
                )
            }
        }
        file.outputStream().use { props.store(it, "JVirtu Slot Notification Registry") }
    }

    fun readNotificationListIni(file: File): List<com.example.core.model.VirtualNotificationRecord> {
        if (!file.exists()) return emptyList()
        val props = Properties().apply { file.inputStream().use { load(it) } }
        return props.stringPropertyNames().mapNotNull { key ->
            val parts = key.split(':', limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val userId = parts[0].toIntOrNull() ?: return@mapNotNull null
            val pkg = parts[1]
            val originalId = parts[2].toIntOrNull() ?: return@mapNotNull null
            val vals = props.getProperty(key).orEmpty().split('|')
            com.example.core.model.VirtualNotificationRecord(
                userId = userId,
                packageName = pkg,
                originalId = originalId,
                virtualId = vals.getOrNull(0)?.toIntOrNull() ?: originalId,
                tag = vals.getOrNull(1).orEmpty(),
                channelId = vals.getOrNull(2).orEmpty(),
                title = vals.getOrNull(3).orEmpty(),
                postedAt = vals.getOrNull(4)?.toLongOrNull() ?: 0L,
            )
        }
    }

    fun writeJobListIni(file: File, records: List<com.example.core.model.VirtualJobRecord>) {
        file.parentFile?.mkdirs()
        val props = Properties().apply {
            records.sortedWith(compareBy({ it.userId }, { it.packageName }, { it.originalJobId })).forEach { r ->
                val key = "${r.userId}:${r.packageName}:${r.originalJobId}"
                setProperty(
                    key,
                    listOf(
                        r.virtualJobId.toString(),
                        r.serviceClass.replace("|", "_"),
                        r.intervalMillis.toString(),
                        r.updatedAt.toString(),
                    ).joinToString("|"),
                )
            }
        }
        file.outputStream().use { props.store(it, "JVirtu Slot JobScheduler Registry") }
    }

    fun readJobListIni(file: File): List<com.example.core.model.VirtualJobRecord> {
        if (!file.exists()) return emptyList()
        val props = Properties().apply { file.inputStream().use { load(it) } }
        return props.stringPropertyNames().mapNotNull { key ->
            val parts = key.split(':', limit = 3)
            if (parts.size != 3) return@mapNotNull null
            val userId = parts[0].toIntOrNull() ?: return@mapNotNull null
            val pkg = parts[1]
            val origJobId = parts[2].toIntOrNull() ?: return@mapNotNull null
            val vals = props.getProperty(key).orEmpty().split('|')
            com.example.core.model.VirtualJobRecord(
                userId = userId,
                packageName = pkg,
                originalJobId = origJobId,
                virtualJobId = vals.getOrNull(0)?.toIntOrNull() ?: origJobId,
                serviceClass = vals.getOrNull(1).orEmpty(),
                intervalMillis = vals.getOrNull(2)?.toLongOrNull() ?: 0L,
                updatedAt = vals.getOrNull(3)?.toLongOrNull() ?: 0L,
            )
        }
    }

    private fun parseXmlAttributes(raw: String): Map<String, String> {
        val attrRegex = Regex("""(\w+)="([^"]*)"""")
        return attrRegex.findAll(raw).associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun escapeXml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun unescapeXml(input: String): String =
        input.replace("&quot;", "\"")
            .replace("&gt;", ">")
            .replace("&lt;", "<")
            .replace("&amp;", "&")
}
