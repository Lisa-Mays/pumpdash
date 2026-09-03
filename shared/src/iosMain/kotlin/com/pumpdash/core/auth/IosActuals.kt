package com.pumpdash.core.auth

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.cinterop.CFTypeRefVar
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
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
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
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
 * after first unlock so a background refresh can run while the phone is
 * locked, and placed in [group] so the widget extension sees the same item.
 *
 * Writes are delete-then-add rather than update so a torn write from another
 * process can never leave a half-old item.
 */
@OptIn(ExperimentalForeignApi::class)
class KeychainTokenStore(
    private val service: String,
    private val group: String?,
    private val account: String = "tokens",
) : TokenStore {

    override suspend fun load(): TokenSet? = memScoped {
        val query = baseQuery()
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status == errSecItemNotFound) return null
        if (status != errSecSuccess) return null
        val data = CFBridgingRelease(result.value) as? NSData ?: return null
        val text = NSString.create(data = data, encoding = NSUTF8StringEncoding) as? String ?: return null
        TokenSet.decode(text)
    }

    override suspend fun save(set: TokenSet) {
        clear()
        val text = TokenSet.encode(set)
        val data = (text as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: error("utf8")
        val query = baseQuery()
        val dataRef = CFBridgingRetain(data)
        CFDictionaryAddValue(query, kSecValueData, dataRef)
        CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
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

    private fun baseQuery() = CFDictionaryCreateMutable(
        null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr,
    )!!.also { q ->
        CFDictionaryAddValue(q, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(q, kSecAttrService, cfString(service))
        CFDictionaryAddValue(q, kSecAttrAccount, cfString(account))
        if (group != null) CFDictionaryAddValue(q, kSecAttrAccessGroup, cfString(group))
    }

    private fun cfString(s: String): CFStringRef? = CFBridgingRetain(s as NSString) as CFStringRef?
}

actual fun platformTokenStore(service: String, group: String?): TokenStore =
    KeychainTokenStore(service, group)
