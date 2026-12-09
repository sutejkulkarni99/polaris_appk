package com.quietpanel.app.data

import android.content.Context
import android.os.Build
import com.quietpanel.app.R
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Builds an OkHttpClient that trusts both the device's system CAs and
 * bundled Let's Encrypt ISRG Root X1 + X2 certificates.
 *
 * This fixes HTTPS MagicDNS (`https://polaris.tailnet.ts.net`) and Open-Meteo connections
 * on older Android tablets/phones (e.g. Samsung Galaxy Tab S2 on Android 7.0).
 */
object PolarisTls {

    fun createHttpClient(context: Context): OkHttpClient {
        val trustManager = buildCompositeTrustManager(context)
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), null)
        }
        val socketFactory: SSLSocketFactory = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Tls12SocketFactory(sslContext.socketFactory)
        } else {
            sslContext.socketFactory
        }

        val modernSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        return OkHttpClient.Builder()
            .sslSocketFactory(socketFactory, trustManager)
            .connectionSpecs(listOf(modernSpec, ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private fun buildCompositeTrustManager(context: Context): X509TrustManager {
        val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        defaultTmf.init(null as KeyStore?)
        val systemTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

        val mergedStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
        }

        systemTm.acceptedIssuers.forEachIndexed { index, cert ->
            mergedStore.setCertificateEntry("sys_$index", cert)
        }

        val cf = CertificateFactory.getInstance("X.509")
        listOf(
            "isrg_root_x1" to R.raw.isrg_root_x1,
            "isrg_root_x2" to R.raw.isrg_root_x2
        ).forEach { (alias, resId) ->
            context.resources.openRawResource(resId).use { input ->
                val cert = cf.generateCertificate(input)
                mergedStore.setCertificateEntry(alias, cert)
            }
        }

        val mergedTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        mergedTmf.init(mergedStore)
        return mergedTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private class Tls12SocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            patch(delegate.createSocket(s, host, port, autoClose))

        override fun createSocket(host: String, port: Int): Socket =
            patch(delegate.createSocket(host, port))

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            patch(delegate.createSocket(host, port, localHost, localPort))

        override fun createSocket(host: InetAddress, port: Int): Socket =
            patch(delegate.createSocket(host, port))

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            patch(delegate.createSocket(address, port, localAddress, localPort))

        private fun patch(socket: Socket): Socket {
            if (socket is SSLSocket) {
                val enabled = socket.supportedProtocols.filter {
                    it == "TLSv1.2" || it == "TLSv1.3"
                }
                if (enabled.isNotEmpty()) {
                    socket.enabledProtocols = enabled.toTypedArray()
                }
            }
            return socket
        }
    }
}
