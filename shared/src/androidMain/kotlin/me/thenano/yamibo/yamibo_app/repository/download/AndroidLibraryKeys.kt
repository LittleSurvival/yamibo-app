package me.thenano.yamibo.yamibo_app.repository.download

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import okio.ByteString.Companion.encodeUtf8

internal class AndroidLibraryKeys(context: Context) : LibraryKeys {
    private val dir = File(context.noBackupFilesDir, "library-keys")
    private fun file(id: String) = AtomicFile(File(dir, id.encodeUtf8().sha256().hex()))

    private fun wrappingKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(ALIAS, null)?.let { return it as SecretKey }
        check(create) { "Library wrapping key unavailable" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    override fun generate() = ByteArray(32).also(SecureRandom()::nextBytes)

    override fun read(id: String): ByteArray? = synchronized(lock) {
        val file = file(id)
        val data = try { file.readFully() } catch (failure: FileNotFoundException) {
            if (file.baseFile.exists()) throw failure
            return null
        }
        check(data.size == 12 + 32 + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(false), GCMParameterSpec(128, data, 0, 12))
        cipher.updateAAD(id.encodeToByteArray())
        cipher.doFinal(data, 12, data.size - 12)
    }

    override fun write(id: String, key: ByteArray): Unit = synchronized(lock) {
        require(key.size == 32)
        read(id)?.let { check(it.contentEquals(key)); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey(true))
        cipher.updateAAD(id.encodeToByteArray())
        val wrapped = cipher.iv + cipher.doFinal(key)
        val file = file(id)
        val out = file.startWrite()
        try {
            out.write(wrapped)
            file.finishWrite(out)
        } catch (failure: Throwable) {
            file.failWrite(out)
            throw failure
        }
        check(key.contentEquals(read(id)))
    }

    private companion object {
        const val ALIAS = "yamibo.library.wrap.v1"
        val lock = Any()
    }
}
