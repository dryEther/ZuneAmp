package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.model.JellyfinAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persists Jellyfin server accounts securely inside app-private storage with Android Keystore
 * AES-256-GCM token encryption (gracefully falling back to app-private storage when Keystore is
 * unavailable in headless JVM/Robolectric test environments).
 */
class JellyfinAccountStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _accounts = MutableStateFlow(loadAccounts())
    val accountsFlow: StateFlow<List<JellyfinAccount>> = _accounts.asStateFlow()

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "zuneamp_jf_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    fun getAccounts(): List<JellyfinAccount> = _accounts.value

    fun findBySourceId(sourceId: String): JellyfinAccount? =
        _accounts.value.firstOrNull { it.sourceId == sourceId || it.id == sourceId }

    fun upsertAccount(account: JellyfinAccount) {
        val updated = _accounts.value
            .filterNot { it.sourceId == account.sourceId } + account
        persistAccounts(updated)
    }

    fun updateSyncStats(sourceId: String, trackCount: Int, syncedAtMs: Long = System.currentTimeMillis()) {
        val updated = _accounts.value.map { acc ->
            if (acc.sourceId == sourceId) {
                acc.copy(indexedTrackCount = trackCount, lastSyncedAt = syncedAtMs)
            } else acc
        }
        persistAccounts(updated)
    }

    fun removeAccount(sourceId: String) {
        val updated = _accounts.value.filterNot { it.sourceId == sourceId || it.id == sourceId }
        persistAccounts(updated)
    }

    private fun persistAccounts(accounts: List<JellyfinAccount>) {
        val arr = JSONArray()
        for (acc in accounts) {
            val obj = JSONObject()
                .put("id", acc.id)
                .put("serverName", acc.serverName)
                .put("baseUrl", acc.baseUrl)
                .put("userId", acc.userId)
                .put("userName", acc.userName)
                .put("accessTokenEnc", encryptToken(acc.accessToken))
                .put("lastSyncedAt", acc.lastSyncedAt)
                .put("indexedTrackCount", acc.indexedTrackCount)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_ACCOUNTS_JSON, arr.toString()).apply()
        _accounts.value = accounts
    }

    private fun loadAccounts(): List<JellyfinAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val baseUrl = obj.optString("baseUrl", "").trim()
                    val userId = obj.optString("userId", "").trim()
                    val token = decryptToken(obj.optString("accessTokenEnc", ""))
                    if (id.isBlank() || baseUrl.isBlank() || userId.isBlank() || token.isBlank()) continue
                    add(
                        JellyfinAccount(
                            id = id,
                            serverName = obj.optString("serverName", "Jellyfin").ifBlank { "Jellyfin" },
                            baseUrl = baseUrl,
                            userId = userId,
                            userName = obj.optString("userName", ""),
                            accessToken = token,
                            lastSyncedAt = obj.optLong("lastSyncedAt", 0L),
                            indexedTrackCount = obj.optInt("indexedTrackCount", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun getOrCreateAesKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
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
        }
    }.getOrNull()

    private fun encryptToken(plainToken: String): String {
        val key = getOrCreateAesKey() ?: return "$PLAIN_PREFIX${Base64.encodeToString(plainToken.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainToken.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "$ENC_PREFIX$ivB64:$dataB64"
        }.getOrElse {
            "$PLAIN_PREFIX${Base64.encodeToString(plainToken.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}"
        }
    }

    private fun decryptToken(stored: String): String {
        if (stored.isBlank()) return ""
        return when {
            stored.startsWith(ENC_PREFIX) -> runCatching {
                val payload = stored.removePrefix(ENC_PREFIX)
                val sep = payload.indexOf(':')
                if (sep <= 0) return ""
                val iv = Base64.decode(payload.substring(0, sep), Base64.NO_WRAP)
                val cipherBytes = Base64.decode(payload.substring(sep + 1), Base64.NO_WRAP)
                val key = getOrCreateAesKey() ?: return ""
                val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }.getOrDefault("")
            stored.startsWith(PLAIN_PREFIX) -> runCatching {
                String(Base64.decode(stored.removePrefix(PLAIN_PREFIX), Base64.NO_WRAP), Charsets.UTF_8)
            }.getOrDefault("")
            else -> stored
        }
    }

    companion object {
        private const val PREFS_NAME = "zuneamp_jellyfin_accounts"
        private const val KEY_ACCOUNTS_JSON = "accounts_json"
        private const val KEY_DEVICE_ID = "jf_device_id"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "zuneamp_jellyfin_token_key"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ENC_PREFIX = "gcm:"
        private const val PLAIN_PREFIX = "b64:"
    }
}
