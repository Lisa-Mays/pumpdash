package com.pumpdash.core.auth

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessGroup
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.Security.kSecRandomDefault

@OptIn(ExperimentalForeignApi::class)
actual fun secureRandomBytes(count: Int): ByteArray {
    val bytes = ByteArray(count)
    bytes.usePinned { pinned ->
        val status = SecRandomCopyBytes(kSecRandomDefault, count.toULong(), pinned.addressOf(0))
        check(status == errSecSuccess) { "SecRandomCopyBytes failed: $status" }
    }
    return bytes
}

/**
 * Keychain-backed store. One generic-password item per [service], readable
 * after first unlock. [group] is an optional access group; null keeps the
 * item private to the app.
 *
 * Writes are delete-then-add rather than update so a torn write from another
 * process can never leave a half-old item.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class KeychainSecretStore(
    private val service: String,
    private val group: String?,
    private val account: String = "secret",
    private val whenUnlockedOnly: Boolean = false,
) : SecretStore {

    override suspend fun load(): String? = memScoped {
        val query = baseQuery()
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status == errSecItemNotFound) return null
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        // NSString to String is a supported bridging cast; the compiler cannot see that.
        @Suppress("CAST_NEVER_SUCCEEDS")
        NSString.create(data = data, encoding = NSUTF8StringEncoding) as? String
    }

    override suspend fun save(value: String) {
        clear()
        @Suppress("CAST_NEVER_SUCCEEDS")
        val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: error("utf8")
        val query = baseQuery()
        val dataRef = CFBridgingRetain(data)
        CFDictionaryAddValue(query, kSecValueData, dataRef)
        // ThisDeviceOnly: tokens and Tandem's session
        // cookie never leave this device in an encrypted backup or a transfer.
        CFDictionaryAddValue(
            query, kSecAttrAccessible,
            if (whenUnlockedOnly) kSecAttrAccessibleWhenUnlockedThisDeviceOnly else kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        )
        val status = SecItemAdd(query, null)
        CFRelease(dataRef)
        CFRelease(query)
        check(status == errSecSuccess) { "Keychain add failed: $status" }
    }

    override suspend fun clear() {
        val query = baseQuery()
        SecItemDelete(query)
        CFRelease(query)
    }

    private fun baseQuery(): CFMutableDictionaryRef = CFDictionaryCreateMutable(
        null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr,
    )!!.also { q ->
        CFDictionaryAddValue(q, kSecClass, kSecClassGenericPassword)
        addString(q, kSecAttrService, service)
        addString(q, kSecAttrAccount, account)
        if (group != null) addString(q, kSecAttrAccessGroup, group)
    }

    /** The dictionary retains what it is given, so our own reference is released right away. */
    @Suppress("CAST_NEVER_SUCCEEDS")
    private fun addString(q: CFMutableDictionaryRef, key: CFStringRef?, value: String) {
        val ref = CFBridgingRetain(value as NSString)
        CFDictionaryAddValue(q, key, ref)
        CFRelease(ref)
    }
}

actual fun platformSecretStore(service: String, group: String?, whenUnlockedOnly: Boolean): SecretStore =
    KeychainSecretStore(service, group, whenUnlockedOnly = whenUnlockedOnly)
