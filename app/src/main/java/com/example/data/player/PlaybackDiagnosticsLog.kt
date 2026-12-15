package com.example.data.player

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticCategory(val label: String) {
    NETWORK("NET"),
    ROUTE("ROUTE"),
    BLUETOOTH("BT"),
    PLAYER("PLAYER")
}

data class PlaybackDiagnosticEntry(
    val timestampMs: Long,
    val category: DiagnosticCategory,
    val isError: Boolean,
    val message: String
)

data class PlaybackDiagnosticsSnapshot(
    val networkLabel: String = "Unknown",
    val activeServerHost: String = "",
    val activeServerRouteType: String = "",
    val audioOutputLabel: String = "",
    val lastErrorSummary: String = "",
    val lastErrorTimestampMs: Long = 0L,
    val recentEvents: List<PlaybackDiagnosticEntry> = emptyList()
)

/**
 * Thread-safe, token-redacted live diagnostics recorder for Car Bluetooth, Mobile Data,
 * Plex LAN/WAN/Relay failover, and ExoPlayer playback errors.
 *
 * Designed so users can see exactly why a stream or Bluetooth session failed and copy a
 * shareable diagnostics report in one tap — without ever leaking `X-Plex-Token`.
 */
object PlaybackDiagnosticsLog {

    private const val MAX_ENTRIES = 60
    private val TOKEN_PARAM_REGEX = Regex("(?i)(X-Plex-Token|token)=[^&\\s]+")
    private val PLEX_DIRECT_DASHED_IP_REGEX = Regex(
        """^(\d{1,3})-(\d{1,3})-(\d{1,3})-(\d{1,3})\.[a-z0-9-]+\.plex\.direct$""",
        RegexOption.IGNORE_CASE
    )

    private val lock = Any()
    private val _snapshot = MutableStateFlow(PlaybackDiagnosticsSnapshot())
    val snapshot: StateFlow<PlaybackDiagnosticsSnapshot> = _snapshot.asStateFlow()

    fun record(
        category: DiagnosticCategory,
        message: String,
        isError: Boolean = false
    ) {
        val safeMsg = redactTokens(message)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            _snapshot.update { cur ->
                val nextList = (cur.recentEvents + PlaybackDiagnosticEntry(now, category, isError, safeMsg))
                    .takeLast(MAX_ENTRIES)
                cur.copy(
                    recentEvents = nextList,
                    lastErrorSummary = if (isError) safeMsg else cur.lastErrorSummary,
                    lastErrorTimestampMs = if (isError) now else cur.lastErrorTimestampMs
                )
            }
        }
    }

    fun updateEnvironment(
        networkLabel: String? = null,
        activeServerUrl: String? = null,
        audioOutputLabel: String? = null
    ) {
        synchronized(lock) {
            _snapshot.update { cur ->
                val host = if (activeServerUrl != null) extractSafeHost(activeServerUrl) else cur.activeServerHost
                val routeType = if (activeServerUrl != null) classifyServerRouteType(activeServerUrl) else cur.activeServerRouteType
                cur.copy(
                    networkLabel = networkLabel ?: cur.networkLabel,
                    activeServerHost = host,
                    activeServerRouteType = routeType,
                    audioOutputLabel = audioOutputLabel ?: cur.audioOutputLabel
                )
            }
        }
    }

    fun clearLastError() {
        synchronized(lock) {
            _snapshot.update { it.copy(lastErrorSummary = "", lastErrorTimestampMs = 0L) }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _snapshot.update {
                it.copy(
                    lastErrorSummary = "",
                    lastErrorTimestampMs = 0L,
                    recentEvents = emptyList()
                )
            }
        }
    }

    fun redactTokens(raw: String): String {
        if (raw.isBlank()) return raw
        return TOKEN_PARAM_REGEX.replace(raw, "$1=***")
    }

    fun extractSafeHost(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return try {
            val jUri = java.net.URI(trimmed)
            val host = jUri.host.orEmpty()
            val port = if (jUri.port > 0) ":${jUri.port}" else ""
            if (host.isNotBlank()) "$host$port" else redactTokens(trimmed.take(64))
        } catch (_: Exception) {
            try {
                val u = Uri.parse(trimmed)
                val host = u.host.orEmpty()
                val port = if (u.port > 0) ":${u.port}" else ""
                if (host.isNotBlank()) "$host$port" else redactTokens(trimmed.take(64))
            } catch (_: Exception) {
                redactTokens(trimmed.take(64))
            }
        }
    }

    /**
     * Authoritative RFC1918 / link-local / loopback / `.plex.direct` dashed LAN detector.
     *
     * Catches BOTH standard dotted IPs (`http://192.168.1.50:32400`, `http://10.0.0.8:32400`,
     * `http://172.16.0.5:32400`) AND Plex's dashed local TLS hostnames
     * (`https://192-168-1-50.<hash>.plex.direct:32400`, `https://10-0-0-8.<hash>.plex.direct:32400`)!
     */
    fun isPrivateOrLanUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val host = try {
            java.net.URI(trimmed).host?.lowercase(Locale.US).orEmpty()
        } catch (_: Exception) {
            try {
                Uri.parse(trimmed).host?.lowercase(Locale.US).orEmpty()
            } catch (_: Exception) {
                ""
            }
        }
        if (host.isBlank()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" ||
            host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home")
        ) {
            return true
        }
        if (isPrivateIpv4(host)) return true

        // Plex .plex.direct encodes the target IPv4 with hyphens: 192-168-1-50.<id>.plex.direct
        val dashedMatch = PLEX_DIRECT_DASHED_IP_REGEX.find(host)
        if (dashedMatch != null) {
            val ip = "${dashedMatch.groupValues[1]}.${dashedMatch.groupValues[2]}.${dashedMatch.groupValues[3]}.${dashedMatch.groupValues[4]}"
            if (isPrivateIpv4(ip)) return true
        }
        return false
    }

    fun isPlexRelayUrl(rawUrl: String): Boolean {
        val lower = rawUrl.lowercase(Locale.US)
        return lower.contains(".plex.direct") && (lower.contains("relay") || lower.contains(":443") || lower.contains(":8443"))
    }

    fun classifyServerRouteType(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return "Unconfigured"
        return when {
            isPrivateOrLanUrl(trimmed) -> "Local LAN"
            isPlexRelayUrl(trimmed) -> "Plex Relay"
            else -> "Remote WAN"
        }
    }

    private fun isPrivateIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val o1 = parts[0].toIntOrNull() ?: return false
        val o2 = parts[1].toIntOrNull() ?: return false
        val o3 = parts[2].toIntOrNull() ?: return false
        val o4 = parts[3].toIntOrNull() ?: return false
        if (o1 !in 0..255 || o2 !in 0..255 || o3 !in 0..255 || o4 !in 0..255) return false
        return when {
            o1 == 10 -> true // 10.0.0.0/8
            o1 == 127 -> true // loopback
            o1 == 192 && o2 == 168 -> true // 192.168.0.0/16
            o1 == 172 && o2 in 16..31 -> true // 172.16.0.0/12
            o1 == 169 && o2 == 254 -> true // link-local
            o1 == 100 && o2 in 64..127 -> true // CGNAT / Tailscale
            else -> false
        }
    }

    fun formatShareableReport(): String {
        val snap = _snapshot.value
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        return buildString {
            appendLine("=== ZuneAmp Playback Diagnostics ===")
            appendLine("Network: ${snap.networkLabel}")
            appendLine("Server Route: ${snap.activeServerRouteType.ifBlank { "Unknown" }} (${snap.activeServerHost.ifBlank { "none" }})")
            appendLine("Audio Output: ${snap.audioOutputLabel.ifBlank { "Default" }}")
            if (snap.lastErrorSummary.isNotBlank()) {
                appendLine("Last Error: ${snap.lastErrorSummary}")
            }
            appendLine("--- Recent Events (${snap.recentEvents.size}) ---")
            for (ev in snap.recentEvents.takeLast(30)) {
                val ts = fmt.format(Date(ev.timestampMs))
                val sev = if (ev.isError) "ERR" else "INF"
                appendLine("[$ts][${ev.category.label}/$sev] ${ev.message}")
            }
        }
    }
}
