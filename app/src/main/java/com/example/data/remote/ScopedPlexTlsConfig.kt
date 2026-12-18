package com.example.data.remote

import android.net.http.X509TrustManagerExtensions
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Scoped TLS configuration for Plex and artwork HTTP clients.
 *
 * Enforces standard Android system CA certificate validation and RFC-2818 hostname verification
 * for all public internet hosts (e.g. `plex.tv`, artwork APIs, external services), while
 * allowing self-signed or private LAN certificates strictly for local/private Plex servers
 * (RFC-1918 LAN IPs, loopback, link-local, Tailscale/CGNAT overlays, `.local`/`.lan` domains,
 * and private-IP `.plex.direct` hostnames).
 */
object ScopedPlexTlsConfig {

    private val systemTrustManager: X509TrustManager by lazy {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        factory.trustManagers
            .filterIsInstance<X509TrustManager>()
            .firstOrNull()
            ?: throw IllegalStateException("No default X509TrustManager available on platform")
    }

    private val scopedTrustManager: X509ExtendedTrustManager by lazy {
        ScopedPlexTrustManager(systemTrustManager)
    }

    private val scopedHostnameVerifier: HostnameVerifier = HostnameVerifier { hostname, session ->
        if (OkHostnameVerifier.verify(hostname, session)) {
            true
        } else {
            isPrivateOrLocalPlexHost(hostname)
        }
    }

    fun applyTo(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        return try {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(scopedTrustManager), SecureRandom())
            builder
                .sslSocketFactory(sslContext.socketFactory, scopedTrustManager)
                .hostnameVerifier(scopedHostnameVerifier)
        } catch (_: Exception) {
            // Fall back safely to OkHttp's default strict platform TLS verifier
            builder
        }
    }

    /**
     * Returns true only when [rawHost] resolves syntactically to a private LAN, loopback,
     * link-local, Tailscale/CGNAT private overlay, local mDNS domain, or private-IP
     * `.plex.direct` host. Public domains and public IP addresses always return false.
     */
    fun isPrivateOrLocalPlexHost(rawHost: String?): Boolean {
        val cleaned = rawHost
            ?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.trimEnd('.')
            ?.lowercase(Locale.US)
            ?: return false

        if (cleaned.isEmpty()) return false

        if (cleaned == "localhost" || cleaned.endsWith(".localhost")) return true

        if (cleaned.endsWith(".local") ||
            cleaned.endsWith(".lan") ||
            cleaned.endsWith(".home") ||
            cleaned.endsWith(".home.arpa") ||
            cleaned.endsWith(".internal") ||
            cleaned.endsWith(".localdomain")
        ) {
            return true
        }

        // Private-IP Plex direct hosts look like: 192-168-1-50.<server-hash>.plex.direct
        // Public-IP .plex.direct hosts carry CA-signed certificates and stay strictly verified.
        if (cleaned.endsWith(".plex.direct")) {
            val firstLabel = cleaned.substringBefore('.')
            val candidateIpv4 = firstLabel.replace('-', '.')
            if (isPrivateOrLocalIpv4(candidateIpv4)) return true
            val candidateIpv6 = firstLabel.replace('-', ':')
            if (isPrivateOrLocalIpv6(candidateIpv6)) return true
            return false
        }

        if (isPrivateOrLocalIpv4(cleaned)) return true
        if (cleaned.contains(':') && isPrivateOrLocalIpv6(cleaned)) return true

        return false
    }

    private fun isPrivateOrLocalIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = IntArray(4)
        for (i in 0..3) {
            val value = parts[i].toIntOrNull() ?: return false
            if (value !in 0..255) return false
            octets[i] = value
        }
        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true                           // 10.0.0.0/8 (RFC 1918)
            a == 127 -> true                          // 127.0.0.0/8 (loopback)
            a == 169 && b == 254 -> true              // 169.254.0.0/16 (link-local)
            a == 172 && b in 16..31 -> true           // 172.16.0.0/12 (RFC 1918)
            a == 192 && b == 168 -> true              // 192.168.0.0/16 (RFC 1918)
            a == 100 && b in 64..127 -> true          // 100.64.0.0/10 (Tailscale / CGNAT)
            else -> false
        }
    }

    private fun isPrivateOrLocalIpv6(host: String): Boolean {
        val normalized = host.substringBefore('%').lowercase(Locale.US)
        if (!normalized.contains(':')) return false
        if (normalized == "::1" || normalized == "0:0:0:0:0:0:0:1") return true
        // IPv4-mapped IPv6 addresses (e.g. ::ffff:192.168.1.10)
        if (normalized.startsWith("::ffff:")) {
            val mappedV4 = normalized.removePrefix("::ffff:")
            if (isPrivateOrLocalIpv4(mappedV4)) return true
        }
        val firstSegment = normalized.substringBefore(':')
        if (firstSegment.length == 4) {
            val firstWord = firstSegment.toIntOrNull(16) ?: return false
            // fc00::/7 (Unique Local Addresses)
            if ((firstWord and 0xFE00) == 0xFC00) return true
            // fe80::/10 (Link-Local Addresses)
            if ((firstWord and 0xFFC0) == 0xFE80) return true
        }
        return false
    }

    internal class ScopedPlexTrustManager(
        private val delegate: X509TrustManager
    ) : X509ExtendedTrustManager() {

        private val delegateExtensions: X509TrustManagerExtensions? =
            runCatching { X509TrustManagerExtensions(delegate) }.getOrNull()

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            delegate.checkClientTrusted(chain, authType)
        }

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?
        ) {
            if (delegate is X509ExtendedTrustManager) {
                delegate.checkClientTrusted(chain, authType, socket)
            } else {
                delegate.checkClientTrusted(chain, authType)
            }
        }

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?
        ) {
            if (delegate is X509ExtendedTrustManager) {
                delegate.checkClientTrusted(chain, authType, engine)
            } else {
                delegate.checkClientTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            // Without host context, strictly require platform CA trust.
            delegate.checkServerTrusted(chain, authType)
        }

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?
        ) {
            val host = (socket as? SSLSocket)?.handshakeSession?.peerHost
                ?: socket?.inetAddress?.hostName
                ?: socket?.inetAddress?.hostAddress
            runWithPrivateHostFallback(chain, host) {
                when {
                    delegate is X509ExtendedTrustManager && socket is SSLSocket ->
                        delegate.checkServerTrusted(chain, authType, socket)
                    delegateExtensions != null && !host.isNullOrBlank() ->
                        verifyWithHostExtensionsOrFallback(chain, authType, host)
                    delegate is X509ExtendedTrustManager && socket != null ->
                        delegate.checkServerTrusted(chain, authType, socket)
                    else ->
                        verifyWithHostExtensionsOrFallback(chain, authType, host)
                }
            }
        }

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?
        ) {
            val host = engine?.handshakeSession?.peerHost ?: engine?.peerHost
            runWithPrivateHostFallback(chain, host) {
                if (delegate is X509ExtendedTrustManager && engine != null) {
                    delegate.checkServerTrusted(chain, authType, engine)
                } else {
                    verifyWithHostExtensionsOrFallback(chain, authType, host)
                }
            }
        }

        /**
         * Required by Android's `X509TrustManagerExtensions` / OkHttp `AndroidCertificateChainCleaner`
         * so hostname-aware verification works across `RootTrustManager` domain configs.
         */
        @Suppress("unused")
        @Throws(CertificateException::class)
        fun checkServerTrusted(
            chain: Array<X509Certificate>?,
            authType: String?,
            host: String?
        ): List<X509Certificate> {
            return try {
                verifyWithHostExtensionsOrFallback(chain, authType, host)
            } catch (ex: CertificateException) {
                if (isPrivateOrLocalPlexHost(host) && !chain.isNullOrEmpty()) {
                    chain.toList()
                } else {
                    throw ex
                }
            }
        }

        private inline fun runWithPrivateHostFallback(
            chain: Array<out X509Certificate>?,
            host: String?,
            block: () -> Unit
        ) {
            try {
                block()
            } catch (ex: CertificateException) {
                if (isPrivateOrLocalPlexHost(host) && !chain.isNullOrEmpty()) {
                    return
                }
                throw ex
            }
        }

        private fun verifyWithHostExtensionsOrFallback(
            chain: Array<out X509Certificate>?,
            authType: String?,
            host: String?
        ): List<X509Certificate> {
            val certArray = chain?.let { arr ->
                Array(arr.size) { index -> arr[index] }
            }
            if (delegateExtensions != null &&
                certArray != null &&
                !authType.isNullOrBlank() &&
                !host.isNullOrBlank()
            ) {
                return delegateExtensions.checkServerTrusted(certArray, authType, host)
            }
            delegate.checkServerTrusted(chain, authType)
            return certArray?.toList().orEmpty()
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
    }
}
