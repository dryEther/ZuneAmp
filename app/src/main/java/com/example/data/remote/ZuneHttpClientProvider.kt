package com.example.data.remote

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide OkHttp client core for ZuneAmp.
 *
 * Consolidates TCP connection pooling and idle socket management across the app instead of
 * allocating over a dozen independent ConnectionPools and Dispatcher thread pools, while
 * exposing clearly scoped builders:
 * - [plexClientBuilder]: Shares the core pool and enforces [ScopedPlexTlsConfig] (strict
 *   system CA validation on public hosts; self-signed certificates allowed only on private LAN /
 *   local / private `.plex.direct` Plex hosts).
 * - [publicHttpsClientBuilder]: Shares the core pool with strict default platform TLS.
 * - [loopbackClientBuilder]: Dedicated high-concurrency dispatcher for local `127.0.0.1` audio
 *   proxy decoding so active playback never contends with upstream network traffic.
 */
object ZuneHttpClientProvider {

    private val sharedConnectionPool: ConnectionPool by lazy {
        ConnectionPool(20, 5, TimeUnit.MINUTES)
    }

    private val sharedDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 24
        }
    }

    private val basePublicClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val basePlexClient: OkHttpClient by lazy {
        ScopedPlexTlsConfig.applyTo(basePublicClient.newBuilder()).build()
    }

    private val baseLoopbackClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 64
            })
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Returns a lightweight builder sharing the process-wide pool and scoped Plex TLS verifier.
     */
    fun plexClientBuilder(): OkHttpClient.Builder = basePlexClient.newBuilder()

    /**
     * Returns a lightweight builder sharing the process-wide pool with strict platform TLS.
     */
    fun publicHttpsClientBuilder(): OkHttpClient.Builder = basePublicClient.newBuilder()

    /**
     * Returns a lightweight builder dedicated to loopback (`127.0.0.1`) audio proxy playback.
     */
    fun loopbackClientBuilder(): OkHttpClient.Builder = baseLoopbackClient.newBuilder()
}
