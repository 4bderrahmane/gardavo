package com.gardavo.transport

import io.ktor.client.HttpClient

/** Creates the clients that reach a relay over TLS. Ktor's CIO engine stops at TLS 1.2, so each platform brings its own TLS stack. */
internal fun interface TlsClientFactory {
    /**
     * Returns a client that follows no redirects and closes a WebSocket whose ping goes unanswered for
     * [keepAliveTimeoutMillis].
     */
    fun create(connectTimeoutMillis: Long, keepAliveTimeoutMillis: Long): HttpClient
}

internal expect fun platformTlsClientFactory(): TlsClientFactory
