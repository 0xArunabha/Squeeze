package dev.squeeze.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

data class TlsServerMaterial(
    val sslContext: SSLContext,
    val certificate: X509Certificate,
    val fingerprintSha256Hex: String,
    val shortFingerprint: String,
)

/**
 * Generates an ephemeral self-signed X.509 v3 leaf certificate (EC P-256 preferred, RSA-2048 fallback)
 * with SubjectAlternativeName entries for the bound local IPv4 addresses and `squeeze.local`,
 * backed by an in-memory PKCS#12 SSLContext so clients (e.g. `squeeze` CLI) can pin its exact SHA-256 hash.
 */
object LanTlsCertManager {
    private val random = SecureRandom()

    fun createSelfSignedMaterial(
        sanIpAddresses: List<String> = emptyList(),
        sanDnsNames: List<String> = listOf("squeeze.local"),
    ): TlsServerMaterial {
        val (keyPair, sigAlgName, sigAlgOid) = generateKeyPairAndAlg()
        val nowMs = System.currentTimeMillis()
        val notBefore = Date(nowMs - 60L * 60L * 1000L)
        val notAfter = Date(nowMs + 7L * 24L * 60L * 60L * 1000L)
        val serial = BigInteger(120, random).abs().max(BigInteger.ONE)

        val issuerAndSubject = derSequence(
            derSet(
                derSequence(
                    derOid(intArrayOf(2, 5, 4, 3)),
                    derUtf8String("Squeeze LAN Transfer"),
                ),
            ),
        )
        val algId = buildAlgId(sigAlgOid, includeNullParam = sigAlgOid.last() != 2)

        val sanEntries = mutableListOf<ByteArray>()
        sanDnsNames.distinct().forEach { dns ->
            sanEntries.add(derTaggedPrimitive(0x82, dns.toByteArray(StandardCharsets.US_ASCII)))
        }
        sanIpAddresses.distinct().forEach { ip ->
            runCatching {
                val addr = InetAddress.getByName(ip)
                if (addr is Inet4Address) {
                    sanEntries.add(derTaggedPrimitive(0x87, addr.address))
                }
            }
        }
        if (sanEntries.isEmpty()) {
            sanEntries.add(derTaggedPrimitive(0x87, byteArrayOf(127, 0, 0, 1)))
        }

        val extensions = derSequence(
            // BasicConstraints (cA = false)
            derSequence(
                derOid(intArrayOf(2, 5, 29, 19)),
                derBoolean(true),
                derOctetString(derSequence()),
            ),
            // KeyUsage (digitalSignature | keyEncipherment)
            derSequence(
                derOid(intArrayOf(2, 5, 29, 15)),
                derBoolean(true),
                derOctetString(derBitString(byteArrayOf(0xA0.toByte()), unusedBits = 5)),
            ),
            // SubjectAlternativeName
            derSequence(
                derOid(intArrayOf(2, 5, 29, 17)),
                derOctetString(derSequence(*sanEntries.toTypedArray())),
            ),
        )

        val tbs = derSequence(
            derContextExplicit(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            algId,
            issuerAndSubject,
            derSequence(derUtcTime(notBefore), derUtcTime(notAfter)),
            issuerAndSubject,
            keyPair.public.encoded,
            derContextExplicit(3, extensions),
        )

        val signer = Signature.getInstance(sigAlgName).apply {
            initSign(keyPair.private, random)
            update(tbs)
        }
        val sigBytes = signer.sign()
        val certDer = derSequence(
            tbs,
            algId,
            derBitString(sigBytes, unusedBits = 0),
        )

        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val fpHex = digest.joinToString("") { "%02x".format(Locale.US, it) }
        val shortFp = digest.take(8).joinToString(":") { "%02X".format(Locale.US, it) }

        val keyStorePass = "squeeze_ephemeral".toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, keyStorePass)
            setKeyEntry("squeeze_lan", keyPair.private, keyStorePass, arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, keyStorePass)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, random)
        }

        return TlsServerMaterial(
            sslContext = sslContext,
            certificate = cert,
            fingerprintSha256Hex = fpHex,
            shortFingerprint = shortFp,
        )
    }

    private data class KeyAlgSpec(
        val keyPair: KeyPair,
        val sigAlgName: String,
        val sigAlgOid: IntArray,
    )

    private fun generateKeyPairAndAlg(): KeyAlgSpec {
        val ecAttempt = runCatching {
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"), random)
            KeyAlgSpec(
                keyPair = kpg.generateKeyPair(),
                sigAlgName = "SHA256withECDSA",
                sigAlgOid = intArrayOf(1, 2, 840, 10045, 4, 3, 2),
            )
        }.getOrNull()
        if (ecAttempt != null) return ecAttempt

        val rsaKpg = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, random)
        }
        return KeyAlgSpec(
            keyPair = rsaKpg.generateKeyPair(),
            sigAlgName = "SHA256withRSA",
            sigAlgOid = intArrayOf(1, 2, 840, 113549, 1, 1, 11),
        )
    }

    private fun buildAlgId(oid: IntArray, includeNullParam: Boolean): ByteArray {
        return if (includeNullParam) {
            derSequence(derOid(oid), byteArrayOf(0x05, 0x00))
        } else {
            derSequence(derOid(oid))
        }
    }

    private fun derLength(len: Int): ByteArray {
        if (len < 128) return byteArrayOf(len.toByte())
        val bytes = mutableListOf<Byte>()
        var rem = len
        while (rem > 0) {
            bytes.add(0, (rem and 0xFF).toByte())
            rem = rem ushr 8
        }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(2 + content.size + 4)
        out.write(tag)
        out.write(derLength(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun derSequence(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        items.forEach { body.write(it) }
        return derTag(0x30, body.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        items.forEach { body.write(it) }
        return derTag(0x31, body.toByteArray())
    }

    private fun derContextExplicit(tagNum: Int, inner: ByteArray): ByteArray =
        derTag(0xA0 or tagNum, inner)

    private fun derTaggedPrimitive(tagByte: Int, bytes: ByteArray): ByteArray =
        derTag(tagByte, bytes)

    private fun derInteger(value: BigInteger): ByteArray =
        derTag(0x02, value.toByteArray())

    private fun derBoolean(value: Boolean): ByteArray =
        derTag(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

    private fun derBitString(bytes: ByteArray, unusedBits: Int): ByteArray =
        derTag(0x03, byteArrayOf(unusedBits.toByte()) + bytes)

    private fun derOctetString(bytes: ByteArray): ByteArray =
        derTag(0x04, bytes)

    private fun derUtf8String(value: String): ByteArray =
        derTag(0x0C, value.toByteArray(StandardCharsets.UTF_8))

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        require(arcs.size >= 2)
        val body = ByteArrayOutputStream()
        body.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val enc = mutableListOf<Byte>()
            enc.add((v and 0x7F).toByte())
            v = v ushr 7
            while (v > 0) {
                enc.add(0, ((v and 0x7F) or 0x80).toByte())
                v = v ushr 7
            }
            enc.forEach { body.write(it.toInt()) }
        }
        return derTag(0x06, body.toByteArray())
    }
}
