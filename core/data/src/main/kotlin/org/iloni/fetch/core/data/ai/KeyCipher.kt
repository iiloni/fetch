package org.iloni.fetch.core.data.ai

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets. What is encrypted for one [purpose][encrypt] cannot be decrypted for another. */
internal interface KeyCipher {
    /** Throws [GeneralSecurityException] where it cannot. */
    fun encrypt(
        secret: String,
        purpose: String,
    ): String

    /** Throws [GeneralSecurityException] where [encrypted] is damaged, for something else or from a key that is gone. */
    fun decrypt(
        encrypted: String,
        purpose: String,
    ): String
}

/** AES-GCM, with the purpose authenticated beside the secret. */
internal class AesKeyCipher(
    private val key: () -> SecretKey = ::keystoreKey,
) : KeyCipher {
    override fun encrypt(
        secret: String,
        purpose: String,
    ): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The keystore picks the nonce itself, a new one each time.
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(purpose.toByteArray())
        val sealed = cipher.doFinal(secret.toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + sealed)
    }

    override fun decrypt(
        encrypted: String,
        purpose: String,
    ): String {
        val bytes =
            try {
                Base64.getDecoder().decode(encrypted)
            } catch (error: IllegalArgumentException) {
                throw GeneralSecurityException(error)
            }
        if (bytes.size <= NONCE_BYTES) throw GeneralSecurityException("Too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES))
        cipher.updateAAD(purpose.toByteArray())
        return cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES).decodeToString()
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** The key that Android keeps for this, made when it is first needed. It never leaves the keystore. */
private fun keystoreKey(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        .apply {
            init(
                KeyGenParameterSpec
                    .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_BITS)
                    .build(),
            )
        }.generateKey()
}

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "fetch_ai_keys"
private const val KEY_BITS = 256
