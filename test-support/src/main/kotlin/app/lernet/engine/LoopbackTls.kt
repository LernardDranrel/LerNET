package app.lernet.engine

import java.util.Base64
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/**
 * Test sources only. No external listeners or changes to the device trust store. The leaf is
 * shared only with test clients and the test generation of the native policy. The key stays in memory.
 */
internal class LoopbackTls {
    val pem: String
    val serverContext: SSLContext = SSLContext.getInstance("TLS")
    private val privateTrust = KeyStore.getInstance(KeyStore.getDefaultType())

    init {
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=LerNET loopback")
        val now = System.currentTimeMillis()
        val cert = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now), Date(now - 60_000), Date(now + 3_600_000), name, key.public,
        ).addExtension(
            Extension.subjectAlternativeName, false, GeneralNames(arrayOf(
                GeneralName(GeneralName.iPAddress, "127.0.0.1"), GeneralName(GeneralName.dNSName, "video.example"),
            )),
        ).build(JcaContentSignerBuilder("SHA256withECDSA").build(key.private))
        val leaf = JcaX509CertificateConverter().getCertificate(cert)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("peer", key.private, charArrayOf(), arrayOf(leaf))
        }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        km.init(store, charArrayOf())
        serverContext.init(km.keyManagers, null, null)
        privateTrust.load(null, null)
        privateTrust.setCertificateEntry("test", leaf)
        pem = "-----BEGIN CERTIFICATE-----\n" + Base64.getEncoder().encodeToString(leaf.encoded)
            .chunked(64).joinToString("\n") + "\n-----END CERTIFICATE-----\n"
    }

    /** Trust only this temporary certificate and only inside the synthetic test client. */
    private val trusts = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(privateTrust)
    }.trustManagers
    private val clientSockets = SSLContext.getInstance("TLS").apply { init(null, trusts, null) }.socketFactory

    fun client(builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient.Builder =
        builder.sslSocketFactory(clientSockets, trusts.single() as X509TrustManager)

    /** Serve the inner request on an already accepted SOCKS connection. */
    fun answer(socket: Socket, status: Int = 204, waitForCancellation: Boolean = false, onRequest: (String) -> Unit) {
        val secure = serverContext.socketFactory.createSocket(socket, "127.0.0.1", socket.port, true) as SSLSocket
        secure.use {
            it.useClientMode = false
            it.startHandshake()
            val reader = it.inputStream.bufferedReader(Charsets.US_ASCII)
            val request = requireNotNull(reader.readLine())
            repeat(80) { index ->
                if (reader.readLine().isNullOrEmpty()) {
                    onRequest(request)
                    if (waitForCancellation) {
                        check(reader.read() == -1) { "Probe sent a second request instead of closing its socket" }
                        return
                    }
                    secure.outputStream.write(
                        "HTTP/1.1 $status Test\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray(),
                    )
                    return
                }
                check(index < 79) { "Too many headers" }
            }
        }
    }
}
