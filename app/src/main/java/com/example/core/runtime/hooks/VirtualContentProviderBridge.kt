package com.example.core.runtime.hooks

import android.content.AttributionSource
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.example.core.virtual.VirtualConfigCodec
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Intercepts ContentProvider lookups (`settings`, `com.google.android.gsf.gservices`, and
 * `com.google.android.gms.*` / `com.google.android.gsf.*`) inside isolated `:vK` processes so
 * cloned apps observe slot-deterministic ANDROID_ID, GSF ID, MAC, and isolated Gservices values
 * stored strictly inside JVirtu's internal GSF directory.
 */
object VirtualContentProviderBridge {

    const val AUTHORITY_SETTINGS = "settings"
    const val AUTHORITY_GSERVICES = "com.google.android.gsf.gservices"

    @Volatile
    var activeGservicesFile: File? = null
        private set

    @Volatile
    var bridgeActive: Boolean = false
        private set

    fun activate(gservicesFile: File) {
        activeGservicesFile = gservicesFile
        bridgeActive = true
    }

    fun clear() {
        activeGservicesFile = null
        bridgeActive = false
    }

    fun shouldInterceptAuthority(authority: String?): Boolean {
        if (authority.isNullOrBlank()) return false
        return authority == AUTHORITY_SETTINGS ||
            authority == AUTHORITY_GSERVICES ||
            authority == "com.google.android.gms" ||
            authority.startsWith("com.google.android.gms.") ||
            authority == "com.google.android.gsf" ||
            authority.startsWith("com.google.android.gsf.")
    }

    fun wrapContentProviderHolder(
        holder: Any?,
        authority: String?,
        context: Context,
        profile: VirtualRuntimeProfile,
        gservicesFile: File? = activeGservicesFile,
    ): Any? {
        if (holder == null || !shouldInterceptAuthority(authority)) return holder
        val resolvedGservices = gservicesFile ?: defaultGservicesFile(profile)
        runCatching {
            val providerField = findFieldRecursive(holder.javaClass, "provider") ?: return holder
            providerField.isAccessible = true
            val originalProvider = providerField.get(holder) ?: return holder
            if (isOurProxy(originalProvider)) return holder

            val iContentProviderClass = Class.forName("android.content.IContentProvider")
            val proxy = createContentProviderProxy(
                original = originalProvider,
                interfaces = arrayOf(iContentProviderClass),
                authority = authority,
                context = context,
                profile = profile,
                gservicesFile = resolvedGservices,
            )
            providerField.set(holder, proxy)
        }
        return holder
    }

    internal fun createContentProviderProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        authority: String?,
        context: Context,
        profile: VirtualRuntimeProfile,
        gservicesFile: File,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            ContentProviderHandler(original, authority, profile, gservicesFile),
        )
    }

    fun queryVirtualProvider(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        profile: VirtualRuntimeProfile,
        gservicesFile: File,
    ): Cursor? {
        val identity = profile.deviceIdentity ?: return null
        val authority = uri.authority ?: return null

        if (authority == AUTHORITY_SETTINGS) {
            val table = uri.pathSegments.firstOrNull().orEmpty()
            val keyFromPath = uri.pathSegments.getOrNull(1)
            val requestedKey = keyFromPath
                ?: selectionArgs?.firstOrNull()
                ?: extractNameFromSelection(selection)
                ?: return null

            val spoofedValue = when (requestedKey) {
                "android_id" -> identity.androidId
                "bluetooth_address" -> identity.bluetoothMacAddress
                "wifi_mac_address" -> identity.wifiMacAddress
                "serial_number" -> identity.serialNumber
                "advertising_id" -> identity.advertisingId
                else -> return null
            }

            if (table == "secure" || table == "global" || table == "system" || table.isEmpty()) {
                return buildKeyValueCursor(projection, listOf(requestedKey to spoofedValue))
            }
        }

        if (authority == AUTHORITY_GSERVICES) {
            val stored = VirtualConfigCodec.readGservicesIni(gservicesFile)
            stored["android_id"] = identity.gsfDecimalId
            stored.putIfAbsent("gms_isolation", "internal_only")
            stored.putIfAbsent("virtual_slot", profile.userId.toString())

            val requestedKeys = selectionArgs?.filter { it.isNotBlank() }.orEmpty()
            val rows = if (requestedKeys.isNotEmpty()) {
                requestedKeys.mapNotNull { key ->
                    stored[key]?.let { value -> key to value }
                }
            } else {
                stored.entries.map { it.key to it.value }
            }
            return buildKeyValueCursor(projection, rows)
        }

        return null
    }

    fun handleVirtualCall(
        authority: String?,
        method: String,
        arg: String?,
        extras: Bundle?,
        profile: VirtualRuntimeProfile,
        gservicesFile: File,
    ): Bundle? {
        val identity = profile.deviceIdentity ?: return null

        if (authority == AUTHORITY_SETTINGS) {
            if (method.startsWith("GET_") && arg != null) {
                val spoofed = when (arg) {
                    "android_id" -> identity.androidId
                    "bluetooth_address" -> identity.bluetoothMacAddress
                    "wifi_mac_address" -> identity.wifiMacAddress
                    "serial_number" -> identity.serialNumber
                    "advertising_id" -> identity.advertisingId
                    else -> null
                }
                if (spoofed != null) {
                    return Bundle().apply { putString("value", spoofed) }
                }
            }
            if (method.startsWith("PUT_") && arg != null) {
                // Swallow virtual writes to protected identity keys so host settings remain untouched
                if (arg == "android_id" || arg == "bluetooth_address" || arg == "serial_number") {
                    return Bundle.EMPTY
                }
            }
        }

        if (authority == AUTHORITY_GSERVICES) {
            val stored = VirtualConfigCodec.readGservicesIni(gservicesFile)
            stored["android_id"] = identity.gsfDecimalId
            if (arg != null && (method.startsWith("GET_") || method == "get")) {
                val valStr = stored[arg] ?: return null
                return Bundle().apply { putString("value", valStr) }
            }
            if (extras != null && method.startsWith("PUT_")) {
                val key = arg ?: extras.getString("name")
                val value = extras.getString("value")
                if (!key.isNullOrBlank() && value != null && key != "android_id") {
                    stored[key] = value
                    VirtualConfigCodec.writeGservicesIni(gservicesFile, stored)
                }
                return Bundle.EMPTY
            }
        }

        return null
    }

    fun upsertGservices(gservicesFile: File, values: Map<String, String>) {
        val current = VirtualConfigCodec.readGservicesIni(gservicesFile)
        values.forEach { (k, v) ->
            if (k != "android_id") {
                current[k] = v
            }
        }
        VirtualConfigCodec.writeGservicesIni(gservicesFile, current)
    }

    private fun buildKeyValueCursor(
        projection: Array<String>?,
        rows: List<Pair<String, String>>,
    ): MatrixCursor {
        val cols = if (projection != null && projection.size == 1 && projection[0] == "value") {
            arrayOf("value")
        } else {
            arrayOf("name", "value")
        }
        val cursor = MatrixCursor(cols, rows.size)
        rows.forEach { (k, v) ->
            if (cols.size == 1) {
                cursor.addRow(arrayOf(v))
            } else {
                cursor.addRow(arrayOf(k, v))
            }
        }
        return cursor
    }

    private fun extractNameFromSelection(selection: String?): String? {
        if (selection.isNullOrBlank()) return null
        val match = Regex("""name\s*=\s*['"]([^'"]+)['"]""").find(selection)
        return match?.groupValues?.getOrNull(1)
    }

    private fun defaultGservicesFile(profile: VirtualRuntimeProfile): File {
        return File(File(profile.gsfInternalDePath, "files"), "gservices.ini")
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        return Proxy.getInvocationHandler(instance) is ContentProviderHandler
    }

    private fun findFieldRecursive(startClass: Class<*>, fieldName: String): java.lang.reflect.Field? {
        var current: Class<*>? = startClass
        while (current != null && current != Any::class.java) {
            val found = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (found != null) return found
            current = current.superclass
        }
        return null
    }

    private class ContentProviderHandler(
        private val original: Any,
        private val authority: String?,
        private val profile: VirtualRuntimeProfile,
        private val gservicesFile: File,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val mutableArgs = rewriteCallerAttribution(args)

            when (method.name) {
                "query" -> {
                    val uri = mutableArgs?.firstOrNull { it is Uri } as? Uri
                    if (uri != null) {
                        val projection = mutableArgs.firstOrNull { it is Array<*> && it.isArrayOf<String>() }
                            ?.let {
                                @Suppress("UNCHECKED_CAST")
                                it as Array<String>
                            }
                        val queryArgs = mutableArgs.firstOrNull { it is Bundle } as? Bundle
                        val selection = mutableArgs.firstOrNull { it is String } as? String
                            ?: queryArgs?.getString("android:query-arg-sql-selection")
                        val selectionArgs = queryArgs?.getStringArray("android:query-arg-sql-selection-args")
                            ?: extractSecondStringArray(mutableArgs)

                        queryVirtualProvider(uri, projection, selection, selectionArgs, profile, gservicesFile)
                            ?.let { return it }
                    }
                }

                "call" -> {
                    val methodStrings = mutableArgs?.filterIsInstance<String>().orEmpty()
                    val extras = mutableArgs?.firstOrNull { it is Bundle } as? Bundle
                    val resolvedAuthority = authority ?: methodStrings.firstOrNull { shouldInterceptAuthority(it) }
                    val callMethod: String?
                    val callArg: String?

                    if (methodStrings.size >= 3 && methodStrings[0] == resolvedAuthority) {
                        callMethod = methodStrings[1]
                        callArg = methodStrings[2]
                    } else if (methodStrings.size >= 2 && methodStrings[0].startsWith("GET_") ||
                        (methodStrings.size >= 2 && methodStrings[0].startsWith("PUT_"))
                    ) {
                        callMethod = methodStrings[0]
                        callArg = methodStrings[1]
                    } else if (methodStrings.size >= 3) {
                        // Legacy: call(callingPkg, method, arg, extras) or call(callingPkg, authority, method, arg, extras)
                        val hasAuthority = methodStrings.size >= 4 && shouldInterceptAuthority(methodStrings[1])
                        callMethod = if (hasAuthority) methodStrings[2] else methodStrings[1]
                        callArg = if (hasAuthority) methodStrings[3] else methodStrings[2]
                    } else {
                        callMethod = methodStrings.getOrNull(0)
                        callArg = methodStrings.getOrNull(1)
                    }

                    if (!callMethod.isNullOrBlank()) {
                        handleVirtualCall(resolvedAuthority, callMethod, callArg, extras, profile, gservicesFile)
                            ?.let { return it }
                    }
                }

                "insert" -> {
                    val uri = mutableArgs?.firstOrNull { it is Uri } as? Uri
                    val values = mutableArgs?.firstOrNull { it is ContentValues } as? ContentValues
                    if (uri?.authority == AUTHORITY_GSERVICES && values != null) {
                        val map = linkedMapOf<String, String>()
                        val name = values.getAsString("name")
                        val value = values.getAsString("value")
                        if (!name.isNullOrBlank() && value != null) {
                            map[name] = value
                        } else {
                            values.keySet().forEach { k ->
                                values.getAsString(k)?.let { v -> map[k] = v }
                            }
                        }
                        if (map.isNotEmpty()) {
                            upsertGservices(gservicesFile, map)
                        }
                        return uri
                    }
                }
            }

            return try {
                if (mutableArgs == null) {
                    method.invoke(original)
                } else {
                    method.invoke(original, *mutableArgs)
                }
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }

        private fun extractSecondStringArray(args: Array<Any?>?): Array<String>? {
            if (args == null) return null
            var seenFirst = false
            for (item in args) {
                if (item is Array<*> && item.isArrayOf<String>()) {
                    if (!seenFirst) {
                        seenFirst = true
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        return item as Array<String>
                    }
                }
            }
            return null
        }

        private fun rewriteCallerAttribution(args: Array<Any?>?): Array<Any?>? {
            if (args == null) return null
            val copy = args.copyOf()
            for (i in copy.indices) {
                val item = copy[i]
                if (item == profile.virtualPackageName) {
                    copy[i] = profile.hostPackageName
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && item is AttributionSource) {
                    if (item.packageName == profile.virtualPackageName) {
                        copy[i] = AttributionSource.Builder(android.os.Process.myUid())
                            .setPackageName(profile.hostPackageName)
                            .setAttributionTag(item.attributionTag)
                            .build()
                    }
                }
            }
            return copy
        }
    }
}
