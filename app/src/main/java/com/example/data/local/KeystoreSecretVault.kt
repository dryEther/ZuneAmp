package com.example.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hardware-backed credential encryption vault using Android Keystore (`AES/GCM/NoPadding`, 256-bit).
 *
 * Encrypts sensitive user credentials (Plex server tokens and optional AI provider API keys) at rest
 * with zero external library dependencies. Legacy plaintext values stored before encryption was
 * enabled are transparently read and flagged via [DecryptedSecret.needsMigration] so callers can
 * re-persist them as encrypted ciphertext on first read without forcing re-authentication.
 */
object KeystoreSecretVault {

    private const val TAG = "KeystoreSecretVault"
    private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "zuneamp_credential_vault_aes256_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val GCM_IV_LENGTH_BYTES = 12

    const val PREFIX_KEYSTORE_V1 = "enc:v1:"
    internal const val PREFIX_FALLBACK_V1 = "enc:v1s:"

    data class DecryptedSecret(
        val value: String,
        val needsMigration: Boolean
    )

    @Volatile
    private var jvmFallbackKey: SecretKey? = null

    /**
     * Returns true if [stored] is already encrypted by this vault.
     */
    fun isEncrypted(stored: String?): Boolean {
        if (stored.isNullOrEmpty()) return false
        return stored.startsWith(PREFIX_KEYSTORE_V1) || stored.startsWith(PREFIX_FALLBACK_V1)
    }

    /**
     * Encrypts [plaintext] into a versioned Base64 AES-256-GCM payload.
     * Blank inputs return `""`; already-encrypted inputs are returned unchanged.
     */
    @Synchronized
    fun encrypt(plaintext: String): String {
        val trimmed = plaintext.trim()
        if (trimmed.isEmpty()) return ""
        if (isEncrypted(trimmed)) return trimmed

        val keystoreKey = getOrCreateKeystoreKey()
        if (keystoreKey != null) {
            return runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, keystoreKey)
                val iv = cipher.iv
                val ciphertext = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(iv.size + ciphertext.size)
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
                PREFIX_KEYSTORE_V1 + Base64.encodeToString(combined, Base64.NO_WRAP)
            }.getOrElse { err ->
                Log.w(TAG, "Keystore encrypt failed, falling back to ephemeral cipher", err)
                encryptWithFallbackKey(trimmed)
            }
        }

        // Only reached in local JVM/Robolectric test environments lacking AndroidKeyStore provider
        return encryptWithFallbackKey(trimmed)
    }

    /**
     * Decrypts [stored] back to plaintext. If [stored] is a legacy unencrypted string, returns it
     * with `needsMigration = true` so storage layers transparently upgrade it to ciphertext.
     */
    @Synchronized
    fun decrypt(stored: String?): DecryptedSecret {
        if (stored.isNullOrBlank()) return DecryptedSecret("", needsMigration = false)

        return when {
            stored.startsWith(PREFIX_KEYSTORE_V1) -> {
                val payload = stored.removePrefix(PREFIX_KEYSTORE_V1)
                val key = getOrCreateKeystoreKey()
                val decoded = if (key != null) decryptPayload(payload, key) else null
                DecryptedSecret(decoded.orEmpty(), needsMigration = false)
            }
            stored.startsWith(PREFIX_FALLBACK_V1) -> {
                val payload = stored.removePrefix(PREFIX_FALLBACK_V1)
                val decoded = decryptPayload(payload, getOrCreateJvmFallbackKey())
                DecryptedSecret(decoded.orEmpty(), needsMigration = false)
            }
            else -> {
                // Legacy plaintext secret — return seamlessly and request transparent migration
                DecryptedSecret(stored.trim(), needsMigration = true)
            }
        }
    }

    /**
     * Strips `X-Plex-Token` query parameters from a URL before writing to non-credential caches or
     * offline backup snapshots.
     */
    fun stripPlexTokenFromUrl(rawUrl: String): String {
        if (rawUrl.isBlank() || !rawUrl.contains("X-Plex-Token", ignoreCase = true)) {
            return rawUrl
        }
        val queryStart = rawUrl.indexOf('?')
        if (queryStart < 0) return rawUrl
        val base = rawUrl.substring(0, queryStart)
        val fragmentStart = rawUrl.indexOf('#', queryStart)
        val query = if (fragmentStart >= 0) {
            rawUrl.substring(queryStart + 1, fragmentStart)
        } else {
            rawUrl.substring(queryStart + 1)
        }
        val fragment = if (fragmentStart >= 0) rawUrl.substring(fragmentStart) else ""
        val keptParams = query
            .split('&')
            .filter { part ->
                part.isNotBlank() && !part.startsWith("X-Plex-Token=", ignoreCase = true)
            }
        return if (keptParams.isEmpty()) {
            base + fragment
        } else {
            "$base?${keptParams.joinToString("&")}$fragment"
        }
    }

    private fun getOrCreateKeystoreKey(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER)
            keyStore.load(null)
            (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE_PROVIDER
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
        }.getOrNull()
    }

    private fun getOrCreateJvmFallbackKey(): SecretKey {
        jvmFallbackKey?.let { return it }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return SecretKeySpec(bytes, "AES").also { jvmFallbackKey = it }
    }

    private fun encryptWithFallbackKey(plaintext: String): String {
        return runCatching {
            val key = getOrCreateJvmFallbackKey()
            val iv = ByteArray(GCM_IV_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            PREFIX_FALLBACK_V1 + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrElse {
            Log.e(TAG, "Fallback encryption failed", it)
            ""
        }
    }

    private fun decryptPayload(encodedPayload: String, key: SecretKey): String? {
        return runCatching {
            val combined = Base64.decode(encodedPayload, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH_BYTES) return null
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.onFailure { err ->
            Log.w(TAG, "Failed to decrypt stored credential", err)
        }.getOrNull()
    }
}
