package ro.upb.traveler.auth

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * The tokens in the iOS Keychain, as one generic password item. It can be read after the first unlock
 * of the device and is not copied to other devices or to backups (...ThisDeviceOnly).
 */
@OptIn(ExperimentalForeignApi::class)
internal class KeychainTokenStore(
    private val service: String = "ro.upb.traveler.auth",
    private val account: String = "tokens",
) : TokenStore {
    override suspend fun read(): StoredTokens? {
        val bytes = readBytes() ?: return null
        val tokens = TokenCodec.decode(bytes)
        if (tokens == null) delete()
        return tokens
    }

    override suspend fun write(tokens: StoredTokens) {
        delete()
        val bytes = TokenCodec.encode(tokens)
        withDictionary { query ->
            val data = bytes.toCFData()
            try {
                CFDictionaryAddValue(query, kSecValueData, data)
                CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                val status = SecItemAdd(query, null)
                check(status == errSecSuccess) { "Keychain write failed with $status" }
            } finally {
                CFRelease(data)
            }
        }
    }

    override suspend fun clear() = delete()

    private fun readBytes(): ByteArray? =
        withDictionary { query ->
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            memScoped {
                val result = alloc<CFTypeRefVar>()
                val status = SecItemCopyMatching(query, result.ptr)
                if (status != errSecSuccess) return@memScoped null
                val data: CFDataRef = result.value!!.reinterpret()
                val length = CFDataGetLength(data).toInt()
                val bytes = if (length == 0) ByteArray(0) else CFDataGetBytePtr(data)!!.readBytes(length)
                CFRelease(data)
                bytes
            }
        }

    private fun delete() {
        withDictionary { query -> SecItemDelete(query) }
    }

    /** A query for this item. Everything created for it is released afterwards. */
    private fun <T> withDictionary(block: (CFMutableDictionaryRef?) -> T): T {
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        val serviceRef = CFStringCreateWithCString(kCFAllocatorDefault, service, kCFStringEncodingUTF8)
        val accountRef = CFStringCreateWithCString(kCFAllocatorDefault, account, kCFStringEncodingUTF8)
        try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, serviceRef)
            CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
            return block(query)
        } finally {
            CFRelease(serviceRef)
            CFRelease(accountRef)
            CFRelease(query)
        }
    }

    private fun ByteArray.toCFData() =
        usePinnedBytes { pointer, size -> CFDataCreate(kCFAllocatorDefault, pointer, size.toLong()) }
}

@OptIn(ExperimentalForeignApi::class, ExperimentalUnsignedTypes::class)
private inline fun <T> ByteArray.usePinnedBytes(block: (CPointer<UByteVar>?, Int) -> T): T {
    if (isEmpty()) return block(null, 0)
    return asUByteArray().usePinned { block(it.addressOf(0), size) }
}
