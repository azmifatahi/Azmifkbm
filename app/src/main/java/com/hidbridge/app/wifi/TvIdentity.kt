package com.hidbridge.app.wifi

import android.content.Context
import android.util.Log
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * Per-install TLS identity for the Android TV Remote v2 protocol.
 *
 * On first use we generate a self-signed RSA-2048 certificate and keep the
 * certificate + PKCS#8 private key in app-private storage. The TV remembers
 * the certificate after POLO PIN pairing, so every later connection reuses
 * the same identity without asking for the on-screen code again.
 */
class TvIdentity private constructor(
    private val certificate: X509Certificate,
    private val privateKey: PrivateKey
) {
    companion object {
        private const val TAG = "TvIdentity"
        private const val CERT_FILE = "tv_cert.der"
        private const val KEY_FILE = "tv_key.pk8"
        private const val VALIDITY_MS = 10L * 365 * 24 * 3600 * 1000

        fun loadOrCreate(context: Context): TvIdentity {
            val dir = File(context.filesDir, "tv_identity").apply { mkdirs() }
            val certFile = File(dir, CERT_FILE)
            val keyFile = File(dir, KEY_FILE)

            if (certFile.exists() && keyFile.exists()) {
                try {
                    val cf = CertificateFactory.getInstance("X.509")
                    val cert = cf.generateCertificate(certFile.inputStream()) as X509Certificate
                    val key = KeyFactory.getInstance("RSA")
                        .generatePrivate(
                            PKCS8EncodedKeySpec(keyFile.readBytes())
                        )
                    return TvIdentity(cert, key)
                } catch (e: Exception) {
                    Log.w(TAG, "stored identity unreadable — regenerating", e)
                    certFile.delete()
                    keyFile.delete()
                }
            }

            val identity = generate()
            try {
                certFile.writeBytes(identity.certificate.encoded)
                keyFile.writeBytes(identity.privateKey.encoded)
                certFile.setReadable(false, false); certFile.setReadable(true, true)
                certFile.setWritable(false, false); certFile.setWritable(true, true)
                keyFile.setReadable(false, false); keyFile.setReadable(true, true)
                keyFile.setWritable(false, false); keyFile.setWritable(true, true)
            } catch (e: Exception) {
                Log.e(TAG, "could not persist identity", e)
            }
            return identity
        }

        private fun generate(): TvIdentity {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val pair: KeyPair = kpg.generateKeyPair()

            val subject = X500Name("CN=HidBridge")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                subject,
                BigInteger.valueOf(now),
                Date(now - 60_000),
                Date(now + VALIDITY_MS),
                subject,
                pair.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            val signer = JcaContentSignerBuilder("SHA256WithRSA").build(pair.private)
            val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return TvIdentity(cert, pair.private)
        }
    }

    val x509: X509Certificate get() = certificate
    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey
    /** The long-term private key the TV trusts after pairing. */
    val signingKey: PrivateKey get() = privateKey
    val certificateBytes: ByteArray get() = certificate.encoded

    /**
     * Minimal big-endian encoding of a positive integer with leading zeros
     * stripped — byte-for-byte identical to Python's
     * `val.to_bytes((val.bit_length() + 7) // 8, "big")` used by the
     * reference implementation when hashing the POLO secret.
     */
    fun intToBytes(value: BigInteger): ByteArray {
        var bytes = value.toByteArray()
        var start = 0
        while (start < bytes.size && bytes[start] == 0.toByte()) start++
        return if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
    }
}

/**
 * Trust manager used while *pairing* — the TV presents a self-signed
 * certificate that cannot be validated against any CA. After pairing the
 * caller pins the TV certificate fingerprint and rejects changes.
 */
class TrustAllTrustManager : javax.net.ssl.X509TrustManager {
    override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
    override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
}
