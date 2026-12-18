package com.example.core.runtime.hooks

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.example.core.model.VirtualNotificationRecord
import com.example.core.virtual.VirtualConfigCodec
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.abs

/**
 * Persists per-slot notification IDs and tags so notifications from identical cloned
 * packages in Virtual 0 and Virtual 1+ never overwrite each other on the host OS shade.
 */
class VirtualNotificationStore(private val notificationListFile: File) {

    private val lock = Any()

    fun computeVirtualId(userId: Int, packageName: String, originalId: Int): Int {
        val pkgHash = abs(packageName.hashCode()) % 4096
        val idPart = abs(originalId) % 256
        return 200_000 + (userId * 50_000) + (pkgHash * 10) + idPart
    }

    fun slotTag(userId: Int, packageName: String, originalTag: String?): String {
        val cleanOrig = originalTag?.takeIf { it.isNotBlank() } ?: packageName
        return "jv_u${userId}_$cleanOrig"
    }

    fun recordPosted(
        userId: Int,
        packageName: String,
        originalId: Int,
        originalTag: String?,
        channelId: String,
        title: String,
    ): VirtualNotificationRecord = synchronized(lock) {
        val virtualId = computeVirtualId(userId, packageName, originalId)
        val mappedTag = slotTag(userId, packageName, originalTag)
        val record = VirtualNotificationRecord(
            userId = userId,
            packageName = packageName,
            originalId = originalId,
            virtualId = virtualId,
            tag = mappedTag,
            channelId = channelId,
            title = title,
            postedAt = System.currentTimeMillis(),
        )
        val current = VirtualConfigCodec.readNotificationListIni(notificationListFile).toMutableList()
        current.removeAll { it.userId == userId && it.packageName == packageName && it.originalId == originalId }
        current.add(record)
        VirtualConfigCodec.writeNotificationListIni(notificationListFile, current)
        record
    }

    fun removePosted(userId: Int, packageName: String, originalId: Int): VirtualNotificationRecord? = synchronized(lock) {
        val current = VirtualConfigCodec.readNotificationListIni(notificationListFile).toMutableList()
        val match = current.firstOrNull {
            it.userId == userId && it.packageName == packageName && it.originalId == originalId
        }
        if (match != null) {
            current.remove(match)
            VirtualConfigCodec.writeNotificationListIni(notificationListFile, current)
        }
        match
    }

    fun listForSlot(userId: Int): List<VirtualNotificationRecord> = synchronized(lock) {
        VirtualConfigCodec.readNotificationListIni(notificationListFile)
            .filter { it.userId == userId }
    }

    fun clearSlot(userId: Int): List<VirtualNotificationRecord> = synchronized(lock) {
        val current = VirtualConfigCodec.readNotificationListIni(notificationListFile).toMutableList()
        val removed = current.filter { it.userId == userId }
        if (removed.isNotEmpty()) {
            current.removeAll { it.userId == userId }
            VirtualConfigCodec.writeNotificationListIni(notificationListFile, current)
        }
        removed
    }

    fun clearClone(userId: Int, packageName: String): List<VirtualNotificationRecord> = synchronized(lock) {
        val current = VirtualConfigCodec.readNotificationListIni(notificationListFile).toMutableList()
        val removed = current.filter { it.userId == userId && it.packageName == packageName }
        if (removed.isNotEmpty()) {
            current.removeAll { it.userId == userId && it.packageName == packageName }
            VirtualConfigCodec.writeNotificationListIni(notificationListFile, current)
        }
        removed
    }
}

/**
 * Wraps `android.app.INotificationManager` inside `:vK` processes to isolate notification IDs,
 * tags, and calling packages per slot while prefixing notification titles with `[Virtual X]`.
 */
object VirtualNotificationHook {

    @Volatile
    var activeStore: VirtualNotificationStore? = null
        private set

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null
        private set

    fun install(
        context: Context,
        store: VirtualNotificationStore,
        profile: VirtualRuntimeProfile,
    ): Boolean {
        activeStore = store
        activeProfile = profile
        return runCatching {
            val nmClass = NotificationManager::class.java
            val getService = nmClass.getDeclaredMethod("getService").apply { isAccessible = true }
            val originalService = getService.invoke(null) ?: return false

            val sServiceField = nmClass.getDeclaredField("sService").apply { isAccessible = true }
            if (isOurProxy(originalService)) return true

            val iNmClass = Class.forName("android.app.INotificationManager")
            val proxy = createNotificationManagerProxy(
                original = originalService,
                interfaces = arrayOf(iNmClass),
                context = context,
                store = store,
                profileProvider = { activeProfile },
            )
            sServiceField.set(null, proxy)
            true
        }.getOrDefault(false)
    }

    fun clear() {
        activeStore = null
        activeProfile = null
    }

    fun cancelSlotNotifications(
        context: Context,
        notificationListFile: File,
        userId: Int,
        packageName: String? = null,
    ): Int {
        val store = VirtualNotificationStore(notificationListFile)
        val removed = if (packageName != null) {
            store.clearClone(userId, packageName)
        } else {
            store.clearSlot(userId)
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        removed.forEach { rec ->
            runCatching {
                nm?.cancel(rec.tag, rec.virtualId)
                nm?.cancel(rec.virtualId)
            }
        }
        return removed.size
    }

    fun badgeNotification(notification: Notification?, userId: Int): Notification? {
        if (notification == null) return null
        val badge = "[Virtual $userId]"
        val extras = notification.extras
        val currentTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        if (!currentTitle.startsWith("[Virtual ")) {
            val badgedTitle = if (currentTitle.isBlank()) badge else "$badge $currentTitle"
            extras.putCharSequence(Notification.EXTRA_TITLE, badgedTitle)
        }
        if (extras.getCharSequence(Notification.EXTRA_SUB_TEXT).isNullOrBlank()) {
            extras.putCharSequence(Notification.EXTRA_SUB_TEXT, "Virtual $userId")
        }
        return notification
    }

    internal fun createNotificationManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
        store: VirtualNotificationStore,
        profileProvider: () -> VirtualRuntimeProfile?,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            NotificationManagerHandler(original, store, profileProvider),
        )
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        return Proxy.getInvocationHandler(instance) is NotificationManagerHandler
    }

    private class NotificationManagerHandler(
        private val original: Any,
        private val store: VirtualNotificationStore,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = profileProvider() ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()
            rewriteCallerAndSlotUser(mutableArgs, profile)

            when {
                method.name == "enqueueNotificationWithTag" -> {
                    if (mutableArgs != null) {
                        val notifIdx = mutableArgs.indexOfFirst { it is Notification }
                        val idIdx = findIntIndexBefore(mutableArgs, notifIdx)
                        val tagIdx = idIdx - 1
                        val originalId = (mutableArgs.getOrNull(idIdx) as? Int) ?: 0
                        val originalTag = mutableArgs.getOrNull(tagIdx) as? String
                        val notif = mutableArgs.getOrNull(notifIdx) as? Notification
                        badgeNotification(notif, profile.userId)
                        val channelId = runCatching { notif?.channelId.orEmpty() }.getOrDefault("")
                        val title = notif?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                        val rec = store.recordPosted(
                            userId = profile.userId,
                            packageName = profile.virtualPackageName,
                            originalId = originalId,
                            originalTag = originalTag,
                            channelId = channelId,
                            title = title,
                        )
                        if (idIdx >= 0) mutableArgs[idIdx] = rec.virtualId
                        if (tagIdx >= 0 && (mutableArgs[tagIdx] == null || mutableArgs[tagIdx] is String)) {
                            mutableArgs[tagIdx] = rec.tag
                        }
                    }
                }

                method.name == "cancelNotificationWithTag" -> {
                    if (mutableArgs != null) {
                        // Signature variants: (pkg, opPkg, tag, id, userId) or (pkg, tag, id, userId)
                        val idIdx = findNotificationIdIndexForCancel(mutableArgs)
                        val tagIdx = idIdx - 1
                        val originalId = (mutableArgs.getOrNull(idIdx) as? Int) ?: 0
                        val originalTag = mutableArgs.getOrNull(tagIdx) as? String
                        val removed = store.removePosted(profile.userId, profile.virtualPackageName, originalId)
                        val mappedId = removed?.virtualId
                            ?: store.computeVirtualId(profile.userId, profile.virtualPackageName, originalId)
                        val mappedTag = removed?.tag
                            ?: store.slotTag(profile.userId, profile.virtualPackageName, originalTag)
                        if (idIdx >= 0) mutableArgs[idIdx] = mappedId
                        if (tagIdx >= 0 && (mutableArgs[tagIdx] == null || mutableArgs[tagIdx] is String)) {
                            mutableArgs[tagIdx] = mappedTag
                        }
                    }
                }

                method.name == "cancelAllNotifications" -> {
                    store.clearClone(profile.userId, profile.virtualPackageName)
                }
            }

            return invokeOriginal(method, mutableArgs)
        }

        private fun findIntIndexBefore(args: Array<Any?>, limitIdx: Int): Int {
            val end = if (limitIdx > 0) limitIdx else args.size
            for (i in (end - 1) downTo 0) {
                if (args[i] is Int) return i
            }
            return -1
        }

        private fun findNotificationIdIndexForCancel(args: Array<Any?>): Int {
            // In cancelNotificationWithTag(..., tag, id, userId): first Int is id, last Int is userId
            return args.indexOfFirst { it is Int }
        }

        private fun rewriteCallerAndSlotUser(args: Array<Any?>?, profile: VirtualRuntimeProfile) {
            if (args == null) return
            for (i in args.indices) {
                if (args[i] == profile.virtualPackageName) {
                    args[i] = profile.hostPackageName
                } else if (profile.userId != 0 && args[i] == profile.userId && i == args.lastIndex) {
                    args[i] = 0
                }
            }
        }

        private fun invokeOriginal(method: Method, args: Array<Any?>?): Any? {
            return try {
                if (args == null) {
                    method.invoke(original)
                } else {
                    method.invoke(original, *args)
                }
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }
    }
}
