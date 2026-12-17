package com.example.data.remote

import java.util.Locale

/**
 * Redacts credentials, Plex access tokens, and API keys from URLs before writing diagnostic
 * entries to Logcat or in-app diagnostics logs.
 */
object LogUrlRedactor {

    private val SENSITIVE_QUERY_KEYS = setOf(
        "x-plex-token",
        "token",
        "access_token",
        "api_key",
        "apikey",
        "key",
        "auth",
        "authorization",
        "password",
        "secret"
    )

    private val SENSITIVE_QUERY_REGEX = Regex(
        """([?&])(X-Plex-Token|token|access_token|api_key|apikey|key|auth|authorization|password|secret)=([^&#\s]*)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Returns a log-safe representation of [rawUrl] with sensitive query parameter values
     * replaced by `REDACTED`.
     */
    fun redact(rawUrl: String?): String {
        if (rawUrl.isNullOrBlank()) return ""
        val trimmed = rawUrl.trim()
        // Fast path: strip any sensitive query parameters without crashing on malformed URIs
        val redacted = SENSITIVE_QUERY_REGEX.replace(trimmed) { match ->
            val prefix = match.groupValues[1]
            val paramName = match.groupValues[2]
            "$prefix$paramName=REDACTED"
        }
        // Also strip embedded userinfo credentials (e.g. https://user:pass@host/...)
        val schemeIdx = redacted.indexOf("://")
        if (schemeIdx > 0) {
            val authorityStart = schemeIdx + 3
            val pathStart = redacted.indexOfAny(charArrayOf('/', '?', '#'), authorityStart)
                .let { if (it < 0) redacted.length else it }
            val atIdx = redacted.indexOf('@', authorityStart)
            if (atIdx in authorityStart until pathStart) {
                return redacted.substring(0, authorityStart) + "REDACTED@" + redacted.substring(atIdx + 1)
            }
        }
        return redacted
    }

    fun containsSensitiveParam(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val lower = rawUrl.lowercase(Locale.US)
        return SENSITIVE_QUERY_KEYS.any { key ->
            lower.contains("?$key=") || lower.contains("&$key=")
        }
    }
}
