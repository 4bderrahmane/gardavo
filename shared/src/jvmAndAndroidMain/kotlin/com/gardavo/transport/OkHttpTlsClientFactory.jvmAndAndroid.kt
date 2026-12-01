package com.gardavo.transport

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Reaches a relay with OkHttp, which uses the platform TLS stack, so relays behind TLS 1.3-only proxies work. A
 * [trustManager] replaces the system's trusted certificates, for tests that sign their own.
 */
internal class OkHttpTlsClientFactory(
    private val trustManager: X509TrustManager? = null,
) : TlsClientFactory {
    override fun create(connectTimeoutMillis: Long, keepAliveTimeoutMillis: Long): HttpClient = HttpClient(OkHttp) {
        followRedirects = false
        install(WebSockets)
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
                connectTimeout(connectTimeoutMillis, TimeUnit.MILLISECONDS)
                readTimeout(keepAliveTimeoutMillis, TimeUnit.MILLISECONDS)
                writeTimeout(keepAliveTimeoutMillis, TimeUnit.MILLISECONDS)
                // OkHttp closes the socket if a ping gets no pong by the next ping, so the interval is the deadline.
                pingInterval(keepAliveTimeoutMillis, TimeUnit.MILLISECONDS)
                trustManager?.let { trusted ->
                    val sslContext =
                        SSLContext.getInstance("TLS").apply {
                            init(null, arrayOf<TrustManager>(trusted), null)
                        }
                    sslSocketFactory(sslContext.socketFactory, trusted)
                }
            }
        }
    }
}

internal actual fun platformTlsClientFactory(): TlsClientFactory = OkHttpTlsClientFactory()
