package dev.openfreellm.router

import dev.openfreellm.router.data.catalog.ProviderCatalog
import dev.openfreellm.router.data.security.KeyVaultCipher
import org.junit.Assert.*
import org.junit.Test
import java.security.SecureRandom

class KeyVaultCipherTest {

    @Test
    fun aesGcmRoundTripProducesUniqueCiphertexts() {
        val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = KeyVaultCipher(testKeyBytes = keyBytes)
        val secret = "gsk_live_super_secret_api_key_123456"

        val enc1 = cipher.encrypt(secret)
        val enc2 = cipher.encrypt(secret)

        assertTrue(enc1.startsWith("enc:v1:"))
        assertNotEquals(secret, enc1)
        assertNotEquals("Unique IVs must yield distinct ciphertexts", enc1, enc2)
        assertEquals(secret, cipher.decrypt(enc1))
        assertEquals(secret, cipher.decrypt(enc2))
    }

    @Test
    fun keyMaskingAndPrefixDetectionWork() {
        assertEquals("gsk_12…9999", KeyVaultCipher.maskKey("gsk_12345678909999"))
        assertEquals("keyless", KeyVaultCipher.maskKey(""))

        assertEquals("google", ProviderCatalog.detectPlatformFromKey("AIzaSyDummyKeyValue123456"))
        assertEquals("groq", ProviderCatalog.detectPlatformFromKey("gsk_abc123"))
        assertEquals("cerebras", ProviderCatalog.detectPlatformFromKey("csk-abc123"))
        assertEquals("openrouter", ProviderCatalog.detectPlatformFromKey("sk-or-v1-abc123"))
        assertEquals("nvidia", ProviderCatalog.detectPlatformFromKey("nvapi-abc123"))
        assertEquals("huggingface", ProviderCatalog.detectPlatformFromKey("hf_abc123"))
    }
}
