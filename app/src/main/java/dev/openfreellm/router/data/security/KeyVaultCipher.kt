package dev.openfreellm.router.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed AES-256-GCM encryption for API keys stored in SQLite.
 * Uses AndroidKeyStore on devices and seamlessly supports a local AES-256 key
 * for JVM unit tests.
 */
interface VaultCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

class KeyVaultCipher(
    private val testKeyBytes: ByteArray? = null
) : VaultCipher {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "openfreellm_vault_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_LENGTH = 12
        private const val PREFIX = "enc:v1:"

        fun maskKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "keyless"
            if (trimmed.length <= 10) return trimmed.take(2) + "••••" + trimmed.takeLast(2)
            return "${trimmed.take(6)}…${trimmed.takeLast(4)}"
        }
    }

    private val fallbackSecretKey: SecretKey by lazy {
        val bytes = testKeyBytes ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
        SecretKeySpec(bytes, "AES")
    }

    private fun getOrCreateKey(): SecretKey {
        if (testKeyBytes != null) return fallbackSecretKey
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (_: Throwable) {
            fallbackSecretKey
        }
    }

    override fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    override fun decrypt(ciphertext: String): String {
        if (ciphertext.isEmpty()) return ""
        if (!ciphertext.startsWith(PREFIX)) return ciphertext
        val decoded = Base64.getDecoder().decode(ciphertext.removePrefix(PREFIX))
        if (decoded.size <= IV_LENGTH) return ""
        val iv = decoded.copyOfRange(0, IV_LENGTH)
        val payload = decoded.copyOfRange(IV_LENGTH, decoded.size)
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(payload), Charsets.UTF_8)
    }
}
