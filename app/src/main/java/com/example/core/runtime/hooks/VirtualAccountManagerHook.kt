package com.example.core.runtime.hooks

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.os.Bundle
import com.example.core.model.VirtualAccountRecord
import com.example.core.virtual.VirtualConfigCodec
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Thread-safe, slot-isolated virtual account store backed by JVirtu's internal
 * `sync/accounts.xml`. Every account, credential, auth token, and userData key-value
 * is strictly keyed by `userId` so Virtual 0 accounts never leak into Virtual 1+.
 */
class VirtualAccountStore(private val accountsFile: File) {

    private val lock = Any()

    fun getAccounts(userId: Int, accountType: String? = null): List<VirtualAccountRecord> = synchronized(lock) {
        VirtualConfigCodec.readAccountsXml(accountsFile)
            .filter { record ->
                record.userId == userId && (accountType.isNullOrEmpty() || record.type == accountType)
            }
    }

    fun addAccountExplicitly(
        userId: Int,
        name: String,
        type: String,
        password: String? = null,
        userData: Map<String, String> = emptyMap(),
    ): Boolean = synchronized(lock) {
        if (name.isBlank() || type.isBlank()) return@synchronized false
        val records = VirtualConfigCodec.readAccountsXml(accountsFile).toMutableList()
        if (records.any { it.userId == userId && it.name == name && it.type == type }) {
            return@synchronized false
        }
        records.add(
            VirtualAccountRecord(
                userId = userId,
                name = name,
                type = type,
                password = password.orEmpty(),
                authTokens = emptyMap(),
                userData = userData.toMap(),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        VirtualConfigCodec.writeAccountsXml(accountsFile, records)
        true
    }

    fun removeAccount(userId: Int, name: String, type: String): Boolean = synchronized(lock) {
        val records = VirtualConfigCodec.readAccountsXml(accountsFile).toMutableList()
        val removed = records.removeAll { it.userId == userId && it.name == name && it.type == type }
        if (removed) {
            VirtualConfigCodec.writeAccountsXml(accountsFile, records)
        }
        removed
    }

    fun getPassword(userId: Int, name: String, type: String): String? = synchronized(lock) {
        VirtualConfigCodec.readAccountsXml(accountsFile)
            .firstOrNull { it.userId == userId && it.name == name && it.type == type }
            ?.password
            ?.takeIf { it.isNotEmpty() }
    }

    fun setPassword(userId: Int, name: String, type: String, password: String?) = synchronized(lock) {
        updateRecord(userId, name, type) { record ->
            record.copy(
                password = password.orEmpty(),
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    fun getUserData(userId: Int, name: String, type: String, key: String): String? = synchronized(lock) {
        VirtualConfigCodec.readAccountsXml(accountsFile)
            .firstOrNull { it.userId == userId && it.name == name && it.type == type }
            ?.userData
            ?.get(key)
    }

    fun setUserData(userId: Int, name: String, type: String, key: String, value: String?) = synchronized(lock) {
        updateRecord(userId, name, type) { record ->
            val updatedMap = record.userData.toMutableMap()
            if (value == null) {
                updatedMap.remove(key)
            } else {
                updatedMap[key] = value
            }
            record.copy(
                userData = updatedMap,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    fun peekAuthToken(userId: Int, name: String, type: String, authTokenType: String): String? = synchronized(lock) {
        VirtualConfigCodec.readAccountsXml(accountsFile)
            .firstOrNull { it.userId == userId && it.name == name && it.type == type }
            ?.authTokens
            ?.get(authTokenType)
    }

    fun setAuthToken(
        userId: Int,
        name: String,
        type: String,
        authTokenType: String,
        authToken: String?,
    ) = synchronized(lock) {
        updateRecord(userId, name, type) { record ->
            val updatedTokens = record.authTokens.toMutableMap()
            if (authToken == null) {
                updatedTokens.remove(authTokenType)
            } else {
                updatedTokens[authTokenType] = authToken
            }
            record.copy(
                authTokens = updatedTokens,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    fun invalidateAuthToken(userId: Int, type: String, authToken: String) = synchronized(lock) {
        val records = VirtualConfigCodec.readAccountsXml(accountsFile).toMutableList()
        var changed = false
        for (i in records.indices) {
            val r = records[i]
            if (r.userId == userId && r.type == type && r.authTokens.containsValue(authToken)) {
                val filtered = r.authTokens.filterValues { it != authToken }
                records[i] = r.copy(authTokens = filtered, updatedAt = System.currentTimeMillis())
                changed = true
            }
        }
        if (changed) {
            VirtualConfigCodec.writeAccountsXml(accountsFile, records)
        }
    }

    fun clearSlotAccounts(userId: Int): Int = synchronized(lock) {
        val records = VirtualConfigCodec.readAccountsXml(accountsFile).toMutableList()
        val before = records.size
        records.removeAll { it.userId == userId }
        val removed = before - records.size
        if (removed > 0) {
            VirtualConfigCodec.writeAccountsXml(accountsFile, records)
        }
        removed
    }

    private inline fun updateRecord(
        userId: Int,
        name: String,
        type: String,
        transform: (VirtualAccountRecord) -> VirtualAccountRecord,
    ) {
        val records = VirtualConfigCodec.readAccountsXml(accountsFile).toMutableList()
        val index = records.indexOfFirst { it.userId == userId && it.name == name && it.type == type }
        if (index >= 0) {
            records[index] = transform(records[index])
            VirtualConfigCodec.writeAccountsXml(accountsFile, records)
        }
    }
}

/**
 * Intercepts `android.accounts.IAccountManager` inside the isolated `:vK` process so
 * cloned apps and embedded GMS instances store and query Google/app accounts strictly
 * within the active virtual slot.
 */
object VirtualAccountManagerHook {

    @Volatile
    var activeStore: VirtualAccountStore? = null
        private set

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null
        private set

    fun install(
        context: Context,
        store: VirtualAccountStore,
        profile: VirtualRuntimeProfile,
    ): Boolean {
        activeStore = store
        activeProfile = profile
        return runCatching {
            val am = AccountManager.get(context) ?: return false
            val installedPrimary = hookAccountManagerInstance(am, context, store)
            val appAm = context.applicationContext?.let { AccountManager.get(it) }
            if (appAm != null && appAm !== am) {
                hookAccountManagerInstance(appAm, context, store)
            }
            installedPrimary
        }.getOrDefault(false)
    }

    fun clear() {
        activeStore = null
        activeProfile = null
    }

    internal fun createAccountManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
        store: VirtualAccountStore,
        profileProvider: () -> VirtualRuntimeProfile?,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            AccountManagerHandler(original, store, profileProvider),
        )
    }

    private fun hookAccountManagerInstance(
        accountManager: AccountManager,
        context: Context,
        store: VirtualAccountStore,
    ): Boolean {
        val serviceField = findFieldRecursive(accountManager.javaClass, "mService") ?: return false
        serviceField.isAccessible = true
        val originalService = serviceField.get(accountManager) ?: return false
        if (isOurProxy(originalService)) return true

        val iAmClass = Class.forName("android.accounts.IAccountManager")
        val proxy = createAccountManagerProxy(
            original = originalService,
            interfaces = arrayOf(iAmClass),
            context = context,
            store = store,
            profileProvider = { activeProfile },
        )
        serviceField.set(accountManager, proxy)
        return true
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        return Proxy.getInvocationHandler(instance) is AccountManagerHandler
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

    private class AccountManagerHandler(
        private val original: Any,
        private val store: VirtualAccountStore,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = profileProvider() ?: return invokeOriginal(method, args)
            val userId = profile.userId

            when (method.name) {
                "getAccounts",
                "getAccountsAsUser",
                "getAccountsByTypeForPackage" -> {
                    val accountType = args?.getOrNull(0) as? String
                    val accounts = store.getAccounts(userId, accountType)
                        .map { Account(it.name, it.type) }
                        .toTypedArray()
                    return accounts
                }

                "getAccountsForPackage" -> {
                    val accounts = store.getAccounts(userId, null)
                        .map { Account(it.name, it.type) }
                        .toTypedArray()
                    return accounts
                }

                "addAccountExplicitly",
                "addAccountExplicitlyWithVisibility" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return false
                    val accountIdx = args.indexOfFirst { it is Account }
                    val password = args.getOrNull(accountIdx + 1) as? String
                    val bundle = args.firstOrNull { it is Bundle } as? Bundle
                    val dataMap = bundleToStringMap(bundle)
                    return store.addAccountExplicitly(
                        userId = userId,
                        name = account.name,
                        type = account.type,
                        password = password,
                        userData = dataMap,
                    )
                }

                "removeAccountExplicitly" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return false
                    return store.removeAccount(userId, account.name, account.type)
                }

                "removeAccount",
                "removeAccountAsUser" -> {
                    val account = args?.firstOrNull { it is Account } as? Account
                    val removed = if (account != null) {
                        store.removeAccount(userId, account.name, account.type)
                    } else {
                        false
                    }
                    if (method.returnType == Boolean::class.javaPrimitiveType ||
                        method.returnType == Boolean::class.java
                    ) {
                        return removed
                    }
                    val response = args?.firstOrNull()
                    if (response != null) {
                        notifyBooleanResult(response, removed)
                        return Unit
                    }
                    return removed
                }

                "getPassword" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return null
                    return store.getPassword(userId, account.name, account.type)
                }

                "setPassword" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return Unit
                    val accountIdx = args.indexOfFirst { it is Account }
                    val password = args.getOrNull(accountIdx + 1) as? String
                    store.setPassword(userId, account.name, account.type, password)
                    return Unit
                }

                "clearPassword" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return Unit
                    store.setPassword(userId, account.name, account.type, null)
                    return Unit
                }

                "getUserData" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return null
                    val accountIdx = args.indexOfFirst { it is Account }
                    val key = args.getOrNull(accountIdx + 1) as? String ?: return null
                    return store.getUserData(userId, account.name, account.type, key)
                }

                "setUserData" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return Unit
                    val accountIdx = args.indexOfFirst { it is Account }
                    val key = args.getOrNull(accountIdx + 1) as? String ?: return Unit
                    val value = args.getOrNull(accountIdx + 2) as? String
                    store.setUserData(userId, account.name, account.type, key, value)
                    return Unit
                }

                "peekAuthToken" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return null
                    val accountIdx = args.indexOfFirst { it is Account }
                    val tokenType = args.getOrNull(accountIdx + 1) as? String ?: return null
                    return store.peekAuthToken(userId, account.name, account.type, tokenType)
                }

                "setAuthToken" -> {
                    val account = args?.firstOrNull { it is Account } as? Account ?: return Unit
                    val accountIdx = args.indexOfFirst { it is Account }
                    val tokenType = args.getOrNull(accountIdx + 1) as? String ?: return Unit
                    val tokenValue = args.getOrNull(accountIdx + 2) as? String
                    store.setAuthToken(userId, account.name, account.type, tokenType, tokenValue)
                    return Unit
                }

                "invalidateAuthToken" -> {
                    val type = args?.getOrNull(0) as? String ?: return Unit
                    val token = args.getOrNull(1) as? String ?: return Unit
                    store.invalidateAuthToken(userId, type, token)
                    return Unit
                }
            }

            val mutableArgs = args?.copyOf()
            if (mutableArgs != null) {
                for (i in mutableArgs.indices) {
                    if (mutableArgs[i] == profile.virtualPackageName) {
                        mutableArgs[i] = profile.hostPackageName
                    }
                }
            }
            return invokeOriginal(method, mutableArgs)
        }

        private fun bundleToStringMap(bundle: Bundle?): Map<String, String> {
            if (bundle == null) return emptyMap()
            val out = linkedMapOf<String, String>()
            @Suppress("DEPRECATION")
            for (key in bundle.keySet()) {
                val value = bundle.get(key)
                if (value != null) {
                    out[key] = value.toString()
                }
            }
            return out
        }

        private fun notifyBooleanResult(response: Any, result: Boolean) {
            runCatching {
                val onResultMethod = response.javaClass.methods.firstOrNull { it.name == "onResult" }
                    ?: return@runCatching
                val bundle = Bundle().apply {
                    putBoolean(AccountManager.KEY_BOOLEAN_RESULT, result)
                }
                onResultMethod.invoke(response, bundle)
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
