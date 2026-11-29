package ro.upb.traveler.auth

import kotlinx.coroutines.test.runTest
import java.io.File
import javax.crypto.KeyGenerator
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * The Keystore itself needs a device, so the host tests use a plain AES key in its place. They cover the
 * encryption, the file handling and the corrupt-file behaviour, which is everything except the key lookup.
 */
class EncryptedFileTokenStoreTest {
    private val dir = File.createTempFile("tokens", "dir").apply { delete(); mkdirs() }
    private val file = File(dir, "auth_tokens.bin")
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val store = EncryptedFileTokenStore(file, AesGcmBox { key })
    private val tokens = StoredTokens("access-secret", 123L, "refresh-secret", 456L)

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun roundTrip() = runTest {
        store.write(tokens)
        assertEquals(tokens, store.read())
    }

    @Test
    fun fileHoldsNoPlainText() = runTest {
        store.write(tokens)
        val bytes = file.readBytes().decodeToString(throwOnInvalidSequence = false)
        assertFalse("refresh-secret" in bytes)
        assertFalse("access-secret" in bytes)
    }

    @Test
    fun everyWriteUsesANewIv() = runTest {
        store.write(tokens)
        val first = file.readBytes().copyOfRange(0, 12)
        store.write(tokens)
        assertNotEquals(first.toList(), file.readBytes().copyOfRange(0, 12).toList())
    }

    @Test
    fun emptyWhenThereIsNoFile() = runTest { assertNull(store.read()) }

    @Test
    fun changedFileIsRefusedAndDeleted() = runTest {
        store.write(tokens)
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertNull(store.read())
        assertFalse(file.exists())
    }

    @Test
    fun anotherKeyCannotRead() = runTest {
        store.write(tokens)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNull(EncryptedFileTokenStore(file, AesGcmBox { other }).read())
    }

    @Test
    fun clearDeletesTheFile() = runTest {
        store.write(tokens)
        store.clear()
        assertFalse(file.exists())
        assertNull(store.read())
    }

    @Test
    fun boxRejectsTooShortInput() {
        assertFailsWith<IllegalArgumentException> { AesGcmBox { key }.open(ByteArray(5)) }
        assertContentEquals("hi".encodeToByteArray(), AesGcmBox { key }.let { it.open(it.seal("hi".encodeToByteArray())) })
    }
}
