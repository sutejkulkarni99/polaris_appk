package com.quietpanel.app.data

import android.content.Context
import com.quietpanel.app.R
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Builds an OkHttpClient enforcing modern TLS (1.2 / 1.3) while trusting both the
 * device's system CAs and bundled Let's Encrypt ISRG Root X1 + X2 certificates.
 *
 * Cleartext HTTP is restricted strictly to local hostnames/domains via
 * res/xml/network_security_config.xml.
 */
object PolarisTls {

    fun createHttpClient(context: Context): OkHttpClient {
        val trustManager = buildCompositeTrustManager(context)
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), null)
        }

        val modernSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .connectionSpecs(listOf(modernSpec, ConnectionSpec.CLEARTEXT))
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
}
