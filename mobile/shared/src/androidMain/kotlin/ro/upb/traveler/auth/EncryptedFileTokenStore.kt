package ro.upb.traveler.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM with a random 12 byte IV in front of the ciphertext. The key comes from [keyProvider]. */
internal class AesGcmBox(private val keyProvider: () -> SecretKey) {
    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        cipher.updateAAD(AAD)
        val iv = cipher.iv
        check(iv.size == IV_BYTES) { "Unexpected IV size" }
        return iv + cipher.doFinal(plain)
    }

    /** Throws if the data was changed or the key is another one. */
    fun open(sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES) { "Too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        cipher.updateAAD(AAD)
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        val AAD = "ro.upb.traveler.tokens.v1".encodeToByteArray()
    }
}

/** The AES key of the app in the Android Keystore. The key material never leaves the secure hardware or the system process. */
internal object KeystoreKey {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "traveler_token_key"

    fun getOrCreate(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    fun delete() {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(ALIAS)
    }
}

/**
 * Tokens in a private file, encrypted with [box]. The file is in the app's no-backup folder. If it cannot be
 * decrypted (key lost after a restore or a lock screen change, file damaged), it counts as empty and is deleted,
 * and the user signs in again.
 */
internal class EncryptedFileTokenStore(private val file: File, private val box: AesGcmBox) : TokenStore {
    override suspend fun read(): StoredTokens? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        val tokens = runCatching { TokenCodec.decode(box.open(file.readBytes())) }.getOrNull()
        if (tokens == null) file.delete()
        tokens
    }

    override suspend fun write(tokens: StoredTokens) = withContext(Dispatchers.IO) {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(box.seal(TokenCodec.encode(tokens)))
        if (!temp.renameTo(file)) {
            file.delete()
            check(temp.renameTo(file)) { "Cannot save the tokens" }
        }
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
        Unit
    }
}

/** The token store of the app: a file in the no-backup folder, encrypted with the Keystore key. */
fun createAndroidTokenStore(context: Context): TokenStore =
    EncryptedFileTokenStore(File(context.noBackupFilesDir, "auth_tokens.bin"), AesGcmBox(KeystoreKey::getOrCreate))
