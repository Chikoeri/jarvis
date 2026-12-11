package com.jarvis.core.live

import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Live tests run only with `-Pjarvis.live=true`; normal builds and CI skip them and need no key.
 * Keys are never placed in code: where the network attaches them on the wire, the request carries a
 * placeholder (or no key at all); otherwise a key comes from an environment variable and the test is
 * skipped when it is absent. Nothing here prints a key.
 */
object LiveNetwork {

    /** Placeholder sent where the network replaces the bearer key on the wire. */
    const val PLACEHOLDER_KEY = "placeholder-key"

    val enabled: Boolean get() = System.getProperty("jarvis.live") == "true"

    fun requireLive() = assumeTrue("live tests disabled (run with -Pjarvis.live=true)", enabled)

    /** Key from the environment for providers the network does not inject; skip when absent. */
    fun requireEnvKey(name: String): String {
        requireLive()
        val v = System.getenv(name).orEmpty()
        assumeTrue("not run: $name is not set", v.isNotBlank())
        return v
    }

    /** OkHttp client that goes through HTTPS_PROXY (with its credentials) and trusts SSL_CERT_FILE. */
    val http: OkHttpClient by lazy {
        val b = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
        val proxyEnv = System.getenv("HTTPS_PROXY") ?: System.getenv("https_proxy")
        if (!proxyEnv.isNullOrBlank()) {
            val u = URI(proxyEnv)
            b.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(u.host, if (u.port > 0) u.port else 80)))
            u.rawUserInfo?.let { info ->
                val user = java.net.URLDecoder.decode(info.substringBefore(':'), "UTF-8")
                val pass = java.net.URLDecoder.decode(info.substringAfter(':', ""), "UTF-8")
                val header = Credentials.basic(user, pass)
                b.proxyAuthenticator { _, response -> response.request.newBuilder().header("Proxy-Authorization", header).build() }
            }
        }
        val caFile = System.getenv("SSL_CERT_FILE")?.let(::File)?.takeIf { it.exists() }
        if (caFile != null) {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            caFile.inputStream().use { input ->
                CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed { i, c -> ks.setCertificateEntry("ca$i", c) }
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
            b.sslSocketFactory(ctx.socketFactory, tm)
        }
        b.build()
    }

    /**
     * Client for the Gemini Live WebSocket in this sandbox. The sandbox network forwards only the
     * "101 Switching Protocols" status line of a WebSocket upgrade to the host where it attaches the
     * Gemini key, then stalls (measured 2026-12-11; other hosts upgrade fine through it). So the socket
     * goes out directly, authenticated by an ephemeral token that [http] mints through the network,
     * where the key is attached. The socket carries no key.
     */
    val liveSocketHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    fun report(name: String, line: String) = println("LIVE[$name] $line")
}
