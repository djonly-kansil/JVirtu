package com.example.core.runtime.hooks

import android.app.AlarmManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.example.core.model.VirtualJobRecord
import com.example.core.virtual.VirtualConfigCodec
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.abs

/**
 * Stage 7 Broadcast Isolation:
 * Tags every clone-originated Intent with its originating virtual slot ID and filters
 * incoming clone broadcasts so signals never leak across virtual slots.
 */
object VirtualBroadcastRouter {

    const val EXTRA_VIRTUAL_SLOT_SENDER = "jvirtu_broadcast_slot_sender"
    const val EXTRA_VIRTUAL_SOURCE_PKG = "jvirtu_broadcast_source_pkg"
    const val EXTRA_VIRTUAL_TARGET_PKG = "jvirtu_broadcast_target_pkg"

    private const val HOST_IPC_ACTION_PREFIX = "com.jvirtu.virtual.action."

    fun sealOutgoingBroadcast(intent: Intent, profile: VirtualRuntimeProfile): Intent {
        val action = intent.action.orEmpty()
        if (action.startsWith(HOST_IPC_ACTION_PREFIX)) {
            return intent
        }
        intent.putExtra(EXTRA_VIRTUAL_SLOT_SENDER, profile.userId)
        intent.putExtra(EXTRA_VIRTUAL_SOURCE_PKG, profile.virtualPackageName)
        if (intent.`package` == profile.virtualPackageName) {
            intent.putExtra(EXTRA_VIRTUAL_TARGET_PKG, profile.virtualPackageName)
            intent.setPackage(profile.hostPackageName)
        }
        return intent
    }

    fun sealOutgoingBroadcast(intent: Intent, userId: Int, virtualPackageName: String, hostPackageName: String): Intent {
        val action = intent.action.orEmpty()
        if (action.startsWith(HOST_IPC_ACTION_PREFIX)) {
            return intent
        }
        intent.putExtra(EXTRA_VIRTUAL_SLOT_SENDER, userId)
        intent.putExtra(EXTRA_VIRTUAL_SOURCE_PKG, virtualPackageName)
        if (intent.`package` == virtualPackageName) {
            intent.putExtra(EXTRA_VIRTUAL_TARGET_PKG, virtualPackageName)
            intent.setPackage(hostPackageName)
        }
        return intent
    }

    fun shouldDeliverBroadcast(intent: Intent?, receiverUserId: Int): Boolean {
        if (intent == null) return false
        if (!intent.hasExtra(EXTRA_VIRTUAL_SLOT_SENDER)) {
            return true
        }
        val senderSlot = intent.getIntExtra(EXTRA_VIRTUAL_SLOT_SENDER, -1)
        return senderSlot == receiverUserId
    }

    fun sealIntentArgs(args: Array<Any?>?, profile: VirtualRuntimeProfile) {
        if (args == null) return
        for (i in args.indices) {
            val item = args[i]
            if (item is Intent) {
                sealOutgoingBroadcast(item, profile)
            }
        }
    }

    fun wrapReceiver(receiver: BroadcastReceiver?, slotUserId: Int): BroadcastReceiver? {
        if (receiver == null || receiver is SlotScopedBroadcastReceiver) return receiver
        return SlotScopedBroadcastReceiver(receiver, slotUserId)
    }

    class SlotScopedBroadcastReceiver(
        private val delegate: BroadcastReceiver,
        private val slotUserId: Int,
    ) : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!shouldDeliverBroadcast(intent, slotUserId)) {
                return
            }
            delegate.onReceive(context, intent)
        }
    }
}

/**
 * Persists deterministic per-slot JobScheduler IDs (`job-list.ini`) so identical packages
 * across Virtual 0 and Virtual 1+ never overwrite or cancel each other's scheduled background jobs.
 */
class VirtualJobStore(private val jobListFile: File) {

    private val lock = Any()

    fun computeVirtualJobId(userId: Int, packageName: String, originalJobId: Int): Int {
        val slotBase = (userId + 1) * 1_000_000
        val pkgHash = (abs(packageName.hashCode()) % 1_000) * 1_000
        val origPart = abs(originalJobId) % 1_000
        return slotBase + pkgHash + origPart
    }

    fun recordScheduled(
        userId: Int,
        packageName: String,
        originalJobId: Int,
        serviceClass: String,
        intervalMillis: Long,
    ): VirtualJobRecord = synchronized(lock) {
        val virtualJobId = computeVirtualJobId(userId, packageName, originalJobId)
        val record = VirtualJobRecord(
            userId = userId,
            packageName = packageName,
            originalJobId = originalJobId,
            virtualJobId = virtualJobId,
            serviceClass = serviceClass,
            intervalMillis = intervalMillis,
            updatedAt = System.currentTimeMillis(),
        )
        val current = VirtualConfigCodec.readJobListIni(jobListFile).toMutableList()
        current.removeAll {
            it.userId == userId && it.packageName == packageName && it.originalJobId == originalJobId
        }
        current.add(record)
        VirtualConfigCodec.writeJobListIni(jobListFile, current)
        record
    }

    fun removeJob(userId: Int, packageName: String, originalJobId: Int): VirtualJobRecord? = synchronized(lock) {
        val current = VirtualConfigCodec.readJobListIni(jobListFile).toMutableList()
        val match = current.firstOrNull {
            it.userId == userId && it.packageName == packageName && it.originalJobId == originalJobId
        }
        if (match != null) {
            current.remove(match)
            VirtualConfigCodec.writeJobListIni(jobListFile, current)
        }
        match
    }

    fun listForSlot(userId: Int): List<VirtualJobRecord> = synchronized(lock) {
        VirtualConfigCodec.readJobListIni(jobListFile).filter { it.userId == userId }
    }

    fun clearSlot(userId: Int): List<VirtualJobRecord> = synchronized(lock) {
        val current = VirtualConfigCodec.readJobListIni(jobListFile).toMutableList()
        val removed = current.filter { it.userId == userId }
        if (removed.isNotEmpty()) {
            current.removeAll { it.userId == userId }
            VirtualConfigCodec.writeJobListIni(jobListFile, current)
        }
        removed
    }

    fun clearClone(userId: Int, packageName: String): List<VirtualJobRecord> = synchronized(lock) {
        val current = VirtualConfigCodec.readJobListIni(jobListFile).toMutableList()
        val removed = current.filter { it.userId == userId && it.packageName == packageName }
        if (removed.isNotEmpty()) {
            current.removeAll { it.userId == userId && it.packageName == packageName }
            VirtualConfigCodec.writeJobListIni(jobListFile, current)
        }
        removed
    }
}

/**
 * Wraps `android.app.job.IJobScheduler` inside `:vK` so background job IDs, pending job queries,
 * and `cancelAll()` calls are strictly scoped to the active virtual slot.
 */
object VirtualJobSchedulerHook {

    @Volatile
    var activeStore: VirtualJobStore? = null
        private set

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null
        private set

    fun install(
        context: Context,
        store: VirtualJobStore,
        profile: VirtualRuntimeProfile,
    ): Boolean {
        activeStore = store
        activeProfile = profile
        return runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return false
            val binderField = findFieldRecursive(scheduler.javaClass, "mBinder") ?: return false
            binderField.isAccessible = true
            val original = binderField.get(scheduler) ?: return false
            if (isOurProxy(original)) return true

            val iJobSchedulerClass = Class.forName("android.app.job.IJobScheduler")
            val proxy = createJobSchedulerProxy(
                original = original,
                interfaces = arrayOf(iJobSchedulerClass),
                context = context,
                store = store,
                profileProvider = { activeProfile },
            )
            binderField.set(scheduler, proxy)
            true
        }.getOrDefault(false)
    }

    fun clear() {
        activeStore = null
        activeProfile = null
    }

    fun cancelSlotJobs(
        context: Context,
        jobListFile: File,
        userId: Int,
        packageName: String? = null,
    ): Int {
        val store = VirtualJobStore(jobListFile)
        val removed = if (packageName != null) {
            store.clearClone(userId, packageName)
        } else {
            store.clearSlot(userId)
        }
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        removed.forEach { record ->
            runCatching { scheduler?.cancel(record.virtualJobId) }
        }
        return removed.size
    }

    internal fun createJobSchedulerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
        store: VirtualJobStore,
        profileProvider: () -> VirtualRuntimeProfile?,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            JobSchedulerHandler(original, store, profileProvider),
        )
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        return Proxy.getInvocationHandler(instance) is JobSchedulerHandler
    }

    private class JobSchedulerHandler(
        private val original: Any,
        private val store: VirtualJobStore,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = profileProvider() ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()
            rewritePackageArgs(mutableArgs, profile)

            when (method.name) {
                "schedule", "scheduleAsPackage", "enqueue" -> {
                    val jobIdx = mutableArgs?.indexOfFirst { it is JobInfo } ?: -1
                    if (mutableArgs != null && jobIdx >= 0) {
                        val jobInfo = mutableArgs[jobIdx] as JobInfo
                        val origId = jobInfo.id
                        val serviceName = jobInfo.service?.className.orEmpty()
                        val interval = jobInfo.intervalMillis
                        val record = store.recordScheduled(
                            userId = profile.userId,
                            packageName = profile.virtualPackageName,
                            originalJobId = origId,
                            serviceClass = serviceName,
                            intervalMillis = interval,
                        )
                        rewriteJobInfoIdAndPackage(jobInfo, record.virtualJobId, profile)
                    } else if (mutableArgs != null) {
                        val firstIntIdx = mutableArgs.indexOfFirst { it is Int }
                        if (firstIntIdx >= 0) {
                            val origId = mutableArgs[firstIntIdx] as Int
                            val record = store.recordScheduled(
                                userId = profile.userId,
                                packageName = profile.virtualPackageName,
                                originalJobId = origId,
                                serviceClass = "",
                                intervalMillis = 0L,
                            )
                            mutableArgs[firstIntIdx] = record.virtualJobId
                        }
                    }
                }

                "cancel" -> {
                    val idIdx = mutableArgs?.indexOfFirst { it is Int } ?: -1
                    if (mutableArgs != null && idIdx >= 0) {
                        val origId = mutableArgs[idIdx] as Int
                        val removed = store.removeJob(profile.userId, profile.virtualPackageName, origId)
                        mutableArgs[idIdx] = removed?.virtualJobId
                            ?: store.computeVirtualJobId(profile.userId, profile.virtualPackageName, origId)
                    }
                }

                "cancelAll" -> {
                    val cleared = store.clearClone(profile.userId, profile.virtualPackageName)
                    val cancelMethod = runCatching {
                        original.javaClass.getMethod("cancel", Int::class.javaPrimitiveType)
                    }.getOrNull()
                    if (cancelMethod != null) {
                        cleared.forEach { rec ->
                            runCatching { cancelMethod.invoke(original, rec.virtualJobId) }
                        }
                        return null
                    }
                }

                "getPendingJob" -> {
                    val idIdx = mutableArgs?.indexOfFirst { it is Int } ?: -1
                    if (mutableArgs != null && idIdx >= 0) {
                        val origId = mutableArgs[idIdx] as Int
                        mutableArgs[idIdx] = store.computeVirtualJobId(
                            profile.userId,
                            profile.virtualPackageName,
                            origId,
                        )
                    }
                }

                "getAllPendingJobs" -> {
                    val result = invokeOriginal(method, mutableArgs)
                    val slotIds = store.listForSlot(profile.userId).map { it.virtualJobId }.toSet()
                    if (result is List<*>) {
                        return result.filter { item ->
                            item is JobInfo && item.id in slotIds
                        }
                    }
                    return result
                }
            }

            return invokeOriginal(method, mutableArgs)
        }

        private fun rewriteJobInfoIdAndPackage(
            jobInfo: JobInfo,
            virtualJobId: Int,
            profile: VirtualRuntimeProfile,
        ) {
            findFieldRecursive(jobInfo.javaClass, "jobId")?.apply {
                isAccessible = true
                setInt(jobInfo, virtualJobId)
            }
            val serviceComp = jobInfo.service
            if (serviceComp != null && serviceComp.packageName == profile.virtualPackageName) {
                findFieldRecursive(jobInfo.javaClass, "service")?.apply {
                    isAccessible = true
                    set(jobInfo, ComponentName(profile.hostPackageName, serviceComp.className))
                }
            }
        }

        private fun rewritePackageArgs(args: Array<Any?>?, profile: VirtualRuntimeProfile) {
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
                if (args == null) method.invoke(original) else method.invoke(original, *args)
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }
    }
}

/**
 * Wraps `android.app.IAlarmManager` inside `:vK` so alarms scheduled by cloned apps rewrite
 * caller package identity to JVirtu while namespacing listener tags strictly per virtual slot.
 */
object VirtualAlarmManagerHook {

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null
        private set

    fun slotAlarmTag(userId: Int, originalTag: String?): String? {
        if (originalTag.isNullOrBlank()) return originalTag
        return if (originalTag.startsWith("jv_u")) originalTag else "jv_u${userId}_$originalTag"
    }

    fun install(context: Context, profile: VirtualRuntimeProfile): Boolean {
        activeProfile = profile
        return runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            val serviceField = findFieldRecursive(am.javaClass, "mService") ?: return false
            serviceField.isAccessible = true
            val original = serviceField.get(am) ?: return false
            if (isOurProxy(original)) return true

            val iAlarmClass = Class.forName("android.app.IAlarmManager")
            val proxy = createAlarmManagerProxy(
                original = original,
                interfaces = arrayOf(iAlarmClass),
                context = context,
                profileProvider = { activeProfile },
            )
            serviceField.set(am, proxy)
            true
        }.getOrDefault(false)
    }

    fun clear() {
        activeProfile = null
    }

    internal fun createAlarmManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
        profileProvider: () -> VirtualRuntimeProfile?,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            AlarmManagerHandler(original, profileProvider),
        )
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        return Proxy.getInvocationHandler(instance) is AlarmManagerHandler
    }

    private class AlarmManagerHandler(
        private val original: Any,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = profileProvider() ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()

            if (mutableArgs != null) {
                for (i in mutableArgs.indices) {
                    val value = mutableArgs[i]
                    if (value is String) {
                        if (value == profile.virtualPackageName) {
                            mutableArgs[i] = profile.hostPackageName
                        } else if (i > 0 && value != profile.hostPackageName && method.name.startsWith("set")) {
                            mutableArgs[i] = slotAlarmTag(profile.userId, value)
                        }
                    }
                }
            }

            return invokeOriginal(method, mutableArgs)
        }

        private fun invokeOriginal(method: Method, args: Array<Any?>?): Any? {
            return try {
                if (args == null) method.invoke(original) else method.invoke(original, *args)
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }
    }
}

private fun findFieldRecursive(startClass: Class<*>, fieldName: String): Field? {
    var current: Class<*>? = startClass
    while (current != null && current != Any::class.java) {
        val found = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
        if (found != null) return found
        current = current.superclass
    }
    return null
}
