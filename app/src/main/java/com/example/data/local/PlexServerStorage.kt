package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Permanent SharedPreferences storage for connected Plex servers and account credentials.
 * Preserves server URLs, tokens, and active account state across app restarts, kills,
 * process terminations, and Room database migrations.
 * Data is only removed when the user explicitly clicks "Remove Server" or clears Android App Data.
 */
class PlexServerStorage(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "plex_server_connections_v1"
        private const val KEY_SERVERS_JSON = "saved_servers_json"
        private const val KEY_ACTIVE_SERVER_ID = "active_server_id"
        private const val KEY_SERVER_CANDIDATES_JSON = "saved_server_candidates_json_v1"
        private const val KEY_PERSISTENT_CLIENT_ID = "persistent_plex_client_identifier_v1"
        private const val KEY_PERSISTENT_DEVICE_NAME = "persistent_plex_device_name_v1"
        private const val KEY_PERSISTENT_MEDIA_SESSION_ID = "persistent_plex_media_session_id_v1"
        const val DEFAULT_FALLBACK_CLIENT_ID = "zune-plexamp-android-app"
        const val DEFAULT_FALLBACK_DEVICE_NAME = "Zune-Android"
        const val DEFAULT_FALLBACK_MEDIA_SESSION_ID = "zune-plexamp-android-app_media_session"
        const val PLEX_PRODUCT_NAME = "Zune"
        const val PLEX_APP_VERSION = "1.0"

        private val DEVICE_NAME_ADJECTIVES = listOf(
            "Amber", "Aura", "Cadence", "Cinder", "Cobalt", "Drift",
            "Echo", "Ember", "Fidelity", "Horizon", "Lumen", "Mirage",
            "Nova", "Onyx", "Orbit", "Prism", "Pulse", "Quartz",
            "Solstice", "Sonic", "Spectrum", "Velvet", "Vortex", "Zenith"
        )

        @Volatile
        private var cachedPersistentClientId: String? = null

        @Volatile
        private var cachedPersistentDeviceName: String? = null

        @Volatile
        private var cachedPersistentMediaSessionId: String? = null

        private fun sanitizeIdentifier(raw: String?, fallback: String): String {
            val cleaned = raw
                ?.trim()
                ?.filter { it in '\u0021'..'\u007e' && it != '&' && it != '?' && it != '#' }
                .orEmpty()
            return if (cleaned.isNotEmpty() && !cleaned.equals("null", ignoreCase = true)) {
                cleaned
            } else {
                fallback
            }
        }

        private fun sanitizeHeaderDisplayName(raw: String?, fallback: String): String {
            val cleaned = raw
                ?.trim()
                ?.filter { it in '\u0020'..'\u007e' && it != '&' && it != '?' && it != '#' }
                ?.replace(Regex("\\s+"), " ")
                ?.take(48)
                .orEmpty()
            return if (cleaned.isNotEmpty() && !cleaned.equals("null", ignoreCase = true)) {
                cleaned
            } else {
                fallback
            }
        }

        /**
         * Generates a unique, human-friendly Zune device name (e.g. `Zune-Cobalt-4F2A`)
         * for Plex device registration notifications and Authorized Devices.
         */
        fun generateUniqueDeviceName(): String {
            val uuid = java.util.UUID.randomUUID()
            val wordIndex = ((uuid.mostSignificantBits and 0x7FFFFFFFL) % DEVICE_NAME_ADJECTIVES.size).toInt()
            val word = DEVICE_NAME_ADJECTIVES[wordIndex]
            val suffix = uuid.toString()
                .replace("-", "")
                .takeLast(4)
                .uppercase(java.util.Locale.US)
            return "Zune-$word-$suffix"
        }

        /**
         * Returns a single, stable `X-Plex-Client-Identifier` for this app installation,
         * generated once and persisted in SharedPreferences so Plex never sees the app as
         * a new device on every song playback or session.
         */
        @Synchronized
        fun getOrCreatePersistentClientIdentifier(context: Context? = null): String {
            cachedPersistentClientId?.takeIf { it.isNotBlank() }?.let { return it }
            if (context == null) return DEFAULT_FALLBACK_CLIENT_ID
            return try {
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = sanitizeIdentifier(prefs.getString(KEY_PERSISTENT_CLIENT_ID, null), "")
                if (existing.isNotEmpty()) {
                    cachedPersistentClientId = existing
                    existing
                } else {
                    val generated = "zune-plexamp-" + java.util.UUID.randomUUID().toString()
                    prefs.edit().putString(KEY_PERSISTENT_CLIENT_ID, generated).apply()
                    cachedPersistentClientId = generated
                    generated
                }
            } catch (_: Throwable) {
                DEFAULT_FALLBACK_CLIENT_ID
            }
        }

        /**
         * Returns the unique, auto-generated `X-Plex-Device-Name` created once on first app run
         * and persisted in SharedPreferences so Plex Media Server and plex.tv always display
         * a recognizable device name when Zune connects.
         */
        @Synchronized
        fun getOrCreatePersistentDeviceName(context: Context? = null): String {
            cachedPersistentDeviceName?.takeIf { it.isNotBlank() }?.let { return it }
            if (context == null) {
                return cachedPersistentDeviceName ?: DEFAULT_FALLBACK_DEVICE_NAME
            }
            return try {
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = sanitizeHeaderDisplayName(prefs.getString(KEY_PERSISTENT_DEVICE_NAME, null), "")
                if (existing.isNotEmpty()) {
                    cachedPersistentDeviceName = existing
                    existing
                } else {
                    val generated = generateUniqueDeviceName()
                    prefs.edit().putString(KEY_PERSISTENT_DEVICE_NAME, generated).apply()
                    cachedPersistentDeviceName = generated
                    generated
                }
            } catch (_: Throwable) {
                DEFAULT_FALLBACK_DEVICE_NAME
            }
        }

        /**
         * Updates the persisted `X-Plex-Device-Name` to a user-provided custom name (sanitized for
         * safe Plex HTTP header transmission). Blank or invalid inputs leave the current name unchanged.
         */
        @Synchronized
        fun setCustomDeviceName(context: Context, customName: String): String {
            val sanitized = sanitizeHeaderDisplayName(customName, "")
            if (sanitized.isEmpty()) {
                return getOrCreatePersistentDeviceName(context)
            }
            return try {
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_PERSISTENT_DEVICE_NAME, sanitized).apply()
                cachedPersistentDeviceName = sanitized
                sanitized
            } catch (_: Throwable) {
                cachedPersistentDeviceName = sanitized
                sanitized
            }
        }

        /**
         * Generates and persists a fresh unique `Zune-<Word>-<4Hex>` device name distinct from
         * the previous name.
         */
        @Synchronized
        fun regenerateDeviceName(context: Context): String {
            val previous = getOrCreatePersistentDeviceName(context)
            var nextName = generateUniqueDeviceName()
            repeat(3) {
                if (nextName == previous) {
                    nextName = generateUniqueDeviceName()
                }
            }
            return setCustomDeviceName(context, nextName)
        }

        /**
         * Clears in-memory cached identity values (for unit tests validating fresh install persistence).
         */
        @Synchronized
        internal fun resetCachedIdentityForTests() {
            cachedPersistentClientId = null
            cachedPersistentDeviceName = null
            cachedPersistentMediaSessionId = null
        }

        /**
         * Returns the standard Plex device registration headers for HTTP requests to plex.tv
         * and Plex Media Server instances.
         */
        fun buildStandardPlexHeaders(context: Context? = null): Map<String, String> {
            val clientId = getOrCreatePersistentClientIdentifier(context)
            val deviceName = getOrCreatePersistentDeviceName(context)
            val deviceModel = sanitizeHeaderDisplayName(
                try { android.os.Build.MODEL } catch (_: Throwable) { null },
                "Android"
            )
            val platformVersion = sanitizeHeaderDisplayName(
                try { android.os.Build.VERSION.RELEASE } catch (_: Throwable) { null },
                "14"
            )
            return linkedMapOf(
                "X-Plex-Client-Identifier" to clientId,
                "X-Plex-Device-Name" to deviceName,
                "X-Plex-Product" to PLEX_PRODUCT_NAME,
                "X-Plex-Version" to PLEX_APP_VERSION,
                "X-Plex-Platform" to "Android",
                "X-Plex-Platform-Version" to platformVersion,
                "X-Plex-Device" to deviceModel,
                "X-Plex-Model" to deviceModel,
                "X-Plex-Provides" to "player,controller"
            )
        }

        /**
         * Returns a single, persistent Plex playback/transcode media session identifier for this
         * installation so Plex Server reuses one continuous playback session across track changes
         * instead of performing a new session handshake on every track.
         */
        @Synchronized
        fun getOrCreatePersistentMediaSessionId(context: Context? = null): String {
            cachedPersistentMediaSessionId?.takeIf { it.isNotBlank() }?.let { return it }
            val clientId = sanitizeIdentifier(
                getOrCreatePersistentClientIdentifier(context),
                DEFAULT_FALLBACK_CLIENT_ID
            )
            if (context == null) return "${clientId}_media_session"
            return try {
                val appCtx = context.applicationContext ?: context
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val existing = sanitizeIdentifier(prefs.getString(KEY_PERSISTENT_MEDIA_SESSION_ID, null), "")
                val expectedPrefix = clientId
                if (existing.isNotEmpty() && existing.startsWith(expectedPrefix)) {
                    cachedPersistentMediaSessionId = existing
                    existing
                } else {
                    val generated = "${clientId}_media_session"
                    prefs.edit().putString(KEY_PERSISTENT_MEDIA_SESSION_ID, generated).apply()
                    cachedPersistentMediaSessionId = generated
                    generated
                }
            } catch (_: Throwable) {
                "${clientId}_media_session"
            }
        }
    }

    /**
     * Returns the persistent `X-Plex-Client-Identifier` for this device installation.
     */
    @Synchronized
    fun getOrCreateClientIdentifier(): String {
        cachedPersistentClientId?.takeIf { it.isNotBlank() }?.let { return it }
        val existing = prefs.getString(KEY_PERSISTENT_CLIENT_ID, null)?.trim()
        if (!existing.isNullOrBlank()) {
            cachedPersistentClientId = existing
            return existing
        }
        val generated = "zune-plexamp-" + java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_PERSISTENT_CLIENT_ID, generated).apply()
        cachedPersistentClientId = generated
        return generated
    }

    /**
     * Reads the map of serverId -> raw stored token string currently persisted in SharedPreferences
     * so transient AndroidKeyStore failures never overwrite an existing valid encrypted token with "".
     */
    private fun readRawStoredTokensMap(): Map<String, String> {
        val json = prefs.getString(KEY_SERVERS_JSON, null)
        if (json.isNullOrBlank()) return emptyMap()
        val result = HashMap<String, String>()
        runCatching {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.optString("id", "")
                val rawToken = obj.optString("token", "")
                if (id.isNotBlank() && rawToken.isNotBlank()) {
                    result[id] = rawToken
                }
            }
        }
        return result
    }

    /**
     * Returns true if a non-blank raw encrypted or plaintext token is stored on disk for [serverId],
     * even if Android Keystore transiently failed to decrypt it during cold wake.
     */
    @Synchronized
    fun hasStoredCredentialsForServer(serverId: String): Boolean {
        if (serverId.isBlank()) return false
        return !readRawStoredTokensMap()[serverId].isNullOrBlank()
    }

    /**
     * Fast check indicating whether at least one Plex server profile is persisted in SharedPreferences.
     */
    @Synchronized
    fun hasAnySavedServer(): Boolean {
        val json = prefs.getString(KEY_SERVERS_JSON, null)
        if (json.isNullOrBlank()) return false
        return runCatching { JSONArray(json).length() > 0 }.getOrDefault(false)
    }

    /**
     * Retrieves all saved server accounts from persistent App Data.
     */
    @Synchronized
    fun getAllServers(): List<PlexServerEntity> {
        val json = prefs.getString(KEY_SERVERS_JSON, null)
        if (json.isNullOrBlank()) return emptyList()

        val activeId = prefs.getString(KEY_ACTIVE_SERVER_ID, null)
        val list = mutableListOf<PlexServerEntity>()
        var needsTokenMigration = false
        var anyDecryptFailed = false
        try {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.optString("id", "")
                if (id.isBlank()) continue

                val rawToken = obj.optString("token", "")
                val decrypted = KeystoreSecretVault.decrypt(rawToken)
                if (decrypted.decryptFailed) {
                    anyDecryptFailed = true
                    Log.w("PlexServerStorage", "Transient Keystore decrypt failure for server=$id; preserving stored ciphertext")
                }
                if (decrypted.needsMigration && decrypted.value.isNotEmpty()) {
                    needsTokenMigration = true
                }

                val entity = PlexServerEntity(
                    id = id,
                    name = obj.optString("name", "Plex Media Server"),
                    serverUrl = obj.optString("serverUrl", ""),
                    token = decrypted.value,
                    selectedSectionIds = if (obj.has("selectedSectionIds")) obj.optString("selectedSectionIds", "") else "1",
                    availableSectionsJson = obj.optString("availableSectionsJson", "[]"),
                    isActive = if (!activeId.isNullOrBlank()) id == activeId else obj.optBoolean("isActive", false),
                    backgroundSyncEnabled = obj.optBoolean("backgroundSyncEnabled", true),
                    lastSyncedAt = obj.optLong("lastSyncedAt", 0L),
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                )
                list.add(entity)
            }
            if (needsTokenMigration && !anyDecryptFailed && list.isNotEmpty()) {
                persistServersList(list, activeId)
            }
        } catch (e: Exception) {
            Log.e("PlexServerStorage", "Error reading saved servers from App Data", e)
        }
        return list
    }

    /**
     * Gets the currently active Plex server, or the first configured server if none is marked active.
     */
    @Synchronized
    fun getActiveServer(): PlexServerEntity? {
        val servers = getAllServers()
        if (servers.isEmpty()) return null

        val activeId = prefs.getString(KEY_ACTIVE_SERVER_ID, null)
        val matched = servers.firstOrNull { it.id == activeId } ?: servers.firstOrNull { it.isActive } ?: servers.first()
        if (activeId != matched.id) {
            prefs.edit().putString(KEY_ACTIVE_SERVER_ID, matched.id).apply()
        }
        return matched.copy(isActive = true)
    }

    /**
     * Saves or updates a Plex server connection in persistent App Data with immediate disk flush.
     */
    @Synchronized
    fun saveServer(server: PlexServerEntity) {
        val currentServers = getAllServers().toMutableList()
        val index = currentServers.indexOfFirst { it.id == server.id }
        val safeServer = if (index >= 0) {
            val existing = currentServers[index]
            server.copy(
                token = server.token.ifBlank { existing.token },
                serverUrl = server.serverUrl.ifBlank { existing.serverUrl },
                name = server.name.ifBlank { existing.name }
            )
        } else {
            server
        }
        if (index >= 0) {
            currentServers[index] = safeServer
        } else {
            currentServers.add(safeServer)
        }

        val activeId = if (safeServer.isActive || currentServers.size == 1) safeServer.id else prefs.getString(KEY_ACTIVE_SERVER_ID, safeServer.id)
        persistServersList(currentServers, activeId)
    }

    /**
     * Sets which server is active.
     */
    @Synchronized
    fun setActiveServerId(serverId: String) {
        val currentServers = getAllServers().map {
            it.copy(isActive = it.id == serverId)
        }
        persistServersList(currentServers, serverId)
    }

    /**
     * Updates selected library sections for a server.
     */
    @Synchronized
    fun updateSelectedSections(serverId: String, sectionsStr: String) {
        val currentServers = getAllServers().map {
            if (it.id == serverId) it.copy(selectedSectionIds = sectionsStr) else it
        }
        persistServersList(currentServers, prefs.getString(KEY_ACTIVE_SERVER_ID, null))
    }

    /**
     * Updates available sections JSON for a server.
     */
    @Synchronized
    fun updateAvailableSections(serverId: String, sectionsJson: String) {
        val currentServers = getAllServers().map {
            if (it.id == serverId) it.copy(availableSectionsJson = sectionsJson) else it
        }
        persistServersList(currentServers, prefs.getString(KEY_ACTIVE_SERVER_ID, null))
    }

    /**
     * Updates last synced timestamp.
     */
    @Synchronized
    fun updateLastSynced(serverId: String, timestamp: Long) {
        val currentServers = getAllServers().map {
            if (it.id == serverId) it.copy(lastSyncedAt = timestamp) else it
        }
        persistServersList(currentServers, prefs.getString(KEY_ACTIVE_SERVER_ID, null))
    }

    /**
     * Updates background sync toggle.
     */
    @Synchronized
    fun updateBackgroundSync(serverId: String, enabled: Boolean) {
        val currentServers = getAllServers().map {
            if (it.id == serverId) it.copy(backgroundSyncEnabled = enabled) else it
        }
        persistServersList(currentServers, prefs.getString(KEY_ACTIVE_SERVER_ID, null))
    }

    /**
     * Persists all discovered candidate URLs (Local LAN, Remote WAN, Plex Relay) for a server
     * so mobile-network failover has immediate access to remote routes without losing them on Wi-Fi login.
     */
    @Synchronized
    fun saveCandidateUrls(serverId: String, urls: List<String>) {
        if (serverId.isBlank()) return
        val cleaned = urls.map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct().take(24)
        if (cleaned.isEmpty()) return
        try {
            val raw = prefs.getString(KEY_SERVER_CANDIDATES_JSON, null)
            val root = if (!raw.isNullOrBlank()) JSONObject(raw) else JSONObject()
            val existingArr = root.optJSONArray(serverId)
            val merged = LinkedHashSet<String>(cleaned)
            if (existingArr != null) {
                for (i in 0 until existingArr.length()) {
                    val prev = existingArr.optString(i, "").trim().trimEnd('/')
                    if (prev.isNotBlank()) merged.add(prev)
                }
            }
            val arr = JSONArray()
            merged.take(24).forEach { arr.put(it) }
            root.put(serverId, arr)
            prefs.edit().putString(KEY_SERVER_CANDIDATES_JSON, root.toString()).apply()
        } catch (e: Exception) {
            Log.w("PlexServerStorage", "Failed saving candidate URLs for $serverId", e)
        }
    }

    /**
     * Returns all saved candidate URLs (LAN, Remote WAN, Plex Relay) for [serverId].
     */
    @Synchronized
    fun getCandidateUrls(serverId: String): List<String> {
        if (serverId.isBlank()) return emptyList()
        val raw = prefs.getString(KEY_SERVER_CANDIDATES_JSON, null) ?: return emptyList()
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray(serverId) ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val u = arr.optString(i, "").trim().trimEnd('/')
                if (u.isNotBlank()) out.add(u)
            }
            out.distinct()
        } catch (e: Exception) {
            Log.w("PlexServerStorage", "Failed reading candidate URLs for $serverId", e)
            emptyList()
        }
    }

    /**
     * Disconnects/removes a server permanently from App Data.
     */
    @Synchronized
    fun removeServer(serverId: String) {
        val remaining = getAllServers().filter { it.id != serverId }
        val currentActiveId = prefs.getString(KEY_ACTIVE_SERVER_ID, null)
        val newActiveId = if (currentActiveId == serverId) {
            remaining.firstOrNull()?.id
        } else {
            currentActiveId
        }
        try {
            val raw = prefs.getString(KEY_SERVER_CANDIDATES_JSON, null)
            if (!raw.isNullOrBlank()) {
                val root = JSONObject(raw)
                root.remove(serverId)
                prefs.edit().putString(KEY_SERVER_CANDIDATES_JSON, root.toString()).apply()
            }
        } catch (_: Exception) {}
        persistServersList(remaining, newActiveId)
    }

    /**
     * Clears all servers from App Data.
     */
    @Synchronized
    fun clearAll() {
        val clientId = prefs.getString(KEY_PERSISTENT_CLIENT_ID, cachedPersistentClientId)
        val deviceName = prefs.getString(KEY_PERSISTENT_DEVICE_NAME, cachedPersistentDeviceName)
        val editor = prefs.edit().clear()
        if (!clientId.isNullOrBlank()) {
            editor.putString(KEY_PERSISTENT_CLIENT_ID, clientId)
        }
        if (!deviceName.isNullOrBlank()) {
            editor.putString(KEY_PERSISTENT_DEVICE_NAME, deviceName)
        }
        editor.apply()
    }

    private fun persistServersList(servers: List<PlexServerEntity>, activeServerId: String?) {
        try {
            val previousRawTokens = readRawStoredTokensMap()
            val array = JSONArray()
            for (s in servers) {
                val obj = JSONObject()
                obj.put("id", s.id)
                obj.put("name", s.name)
                obj.put("serverUrl", s.serverUrl)
                val encryptedToken = if (s.token.isNotBlank()) {
                    KeystoreSecretVault.encrypt(s.token).ifBlank { previousRawTokens[s.id].orEmpty() }
                } else {
                    previousRawTokens[s.id].orEmpty()
                }
                obj.put("token", encryptedToken)
                obj.put("selectedSectionIds", s.selectedSectionIds)
                obj.put("availableSectionsJson", s.availableSectionsJson)
                obj.put("isActive", s.id == activeServerId)
                obj.put("backgroundSyncEnabled", s.backgroundSyncEnabled)
                obj.put("lastSyncedAt", s.lastSyncedAt)
                obj.put("createdAt", s.createdAt)
                array.put(obj)
            }

            prefs.edit()
                .putString(KEY_SERVERS_JSON, array.toString())
                .apply {
                    if (activeServerId != null) {
                        putString(KEY_ACTIVE_SERVER_ID, activeServerId)
                    } else {
                        remove(KEY_ACTIVE_SERVER_ID)
                    }
                }
                .commit()
        } catch (e: Exception) {
            Log.e("PlexServerStorage", "Error persisting servers to App Data", e)
        }
    }
}
