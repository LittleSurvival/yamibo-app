package me.thenano.yamibo.yamibo_app.repository.download

import kotlinx.cinterop.*
import okio.ByteString.Companion.encodeUtf8
import platform.CoreFoundation.*
import platform.Security.*
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUUID

@OptIn(ExperimentalForeignApi::class)
internal object IOSLibraryKeys : LibraryKeys {
    // Keychain items can survive uninstall, while the associated sandbox and its catalogs do not.
    private val installation by lazy {
        val defaults = NSUserDefaults.standardUserDefaults
        val name = "yamibo.library.installation"
        defaults.stringForKey(name) ?: NSUUID().UUIDString.also { defaults.setObject(it, forKey = name) }
    }

    override fun generate() = ByteArray(32).also { bytes ->
        bytes.usePinned {
            check(SecRandomCopyBytes(kSecRandomDefault, 32uL, it.addressOf(0).reinterpret<UByteVar>()) == errSecSuccess)
        }
    }

    // Dictionary uses raw pointers, all values remain alive until the synchronous Security call returns.
    private inline fun <T> withQuery(id: String, block: (CFMutableDictionaryRef) -> T): T {
        val account = checkNotNull(CFStringCreateWithCString(null,
            "yamibo.library.v1.$installation." + id.encodeUtf8().sha256().hex(), kCFStringEncodingUTF8))
        try {
            val query = checkNotNull(CFDictionaryCreateMutable(null, 0, null, null))
            try {
                CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
                CFDictionarySetValue(query, kSecAttrAccount, account)
                return block(query)
            } finally { CFRelease(query) }
        } finally { CFRelease(account) }
    }

    override fun read(id: String): ByteArray? = withQuery(id) { query ->
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        memScoped {
            val output = alloc<COpaquePointerVar>()
            val status = SecItemCopyMatching(query, output.ptr)
            if (status == errSecItemNotFound) return@memScoped null
            check(status == errSecSuccess) { "Keychain read failed ($status)" }
            val data: CFDataRef = checkNotNull(output.value).reinterpret()
            try {
                check(CFDataGetLength(data) == 32L)
                checkNotNull(CFDataGetBytePtr(data)).reinterpret<ByteVar>().readBytes(32)
            } finally { CFRelease(data) }
        }
    }

    override fun write(id: String, key: ByteArray) {
        require(key.size == 32)
        val data = key.usePinned { checkNotNull(CFDataCreate(null, it.addressOf(0).reinterpret(), 32L)) }
        try {
            val status = withQuery(id) { query ->
                CFDictionarySetValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                CFDictionarySetValue(query, kSecValueData, data)
                SecItemAdd(query, null)
            }
            check(status == errSecSuccess || (status == errSecDuplicateItem && key.contentEquals(read(id)))) {
                "Keychain write failed ($status)"
            }
        } finally { CFRelease(data) }
    }
}
