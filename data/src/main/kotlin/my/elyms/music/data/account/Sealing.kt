package my.elyms.music.data.account

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyStore
import java.util.Collections
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface KeyProvider {
    fun create(alias: String): SecretKey
    fun find(alias: String): SecretKey?
    fun aliases(): Set<String>
    fun destroy(alias: String)
}

internal class AndroidKeys : KeyProvider {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun create(alias: String): SecretKey {
        check(!store.containsAlias(alias))
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    override fun find(alias: String) = store.getKey(alias, null) as? SecretKey
    override fun aliases() = Collections.list(store.aliases()).toSet()
    override fun destroy(alias: String) = store.deleteEntry(alias)
}

internal const val KEY_PREFIX = "my.elyms.music.account."
internal const val SCHEMA = 1

internal class SealedRow(
    val accountKey: String, val generation: Long, val revision: Long, val schema: Int,
    val alias: String, val iv: ByteArray, val ciphertext: ByteArray, val tag: ByteArray
) {
    fun matches(pointer: Active) = pointer.state == State.ACTIVE &&
        pointer.accountKey == accountKey && pointer.generation == generation &&
        pointer.revision == revision && schema == SCHEMA && alias == KEY_PREFIX + generation &&
        iv.size == 12 && tag.size == 16
}

private fun aad(pointer: Active): ByteArray {
    val buffer = ByteArrayOutputStream()
    DataOutputStream(buffer).use {
        it.writeUTF("my.elyms.music")
        it.writeUTF(requireNotNull(pointer.accountKey))
        it.writeLong(pointer.generation)
        it.writeInt(SCHEMA)
        it.writeLong(pointer.revision)
        it.writeUTF(requireNotNull(pointer.channel).name)
    }
    return buffer.toByteArray()
}

internal fun seal(pointer: Active, key: SecretKey, bytes: ByteArray): SealedRow {
    require(bytes.isNotEmpty())
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    // Let the provider generate a fresh IV, as required by Android Keystore.
    cipher.init(Cipher.ENCRYPT_MODE, key)
    check(cipher.iv.size == 12)
    cipher.updateAAD(aad(pointer))
    val combined = cipher.doFinal(bytes)
    val split = combined.size - 16
    check(split == bytes.size)
    return SealedRow(
        requireNotNull(pointer.accountKey), pointer.generation, pointer.revision, SCHEMA,
        KEY_PREFIX + pointer.generation, cipher.iv, combined.copyOf(split),
        combined.copyOfRange(split, combined.size)
    )
}

internal fun unseal(pointer: Active, row: SealedRow, key: SecretKey): ByteArray {
    check(row.matches(pointer))
    return Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, row.iv))
        updateAAD(aad(pointer))
        doFinal(row.ciphertext + row.tag)
    }
}
