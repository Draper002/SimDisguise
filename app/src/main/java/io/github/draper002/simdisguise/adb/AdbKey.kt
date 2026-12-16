// Adapted from RikkaApps/Shizuku v13.6.0, manager/adb (Apache-2.0).
// SimDisguise changes: on-device TLS only, no generic shell API or credential logging.
package io.github.draper002.simdisguise.adb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAKeyGenParameterSpec
import java.util.Date
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/** Client identity is non-exportable. Only its public half is sent to the system pairing dialog. */
internal class AdbKey private constructor(
    private val privateKey: PrivateKey,
    private val certificate: X509Certificate
) {
    companion object {
        private const val ALIAS = "SimDisguise.local-pairing.v1"
        private const val STORE = "AndroidKeyStore"

        private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

        fun remove() {
            store().deleteEntry(ALIAS)
        }

        fun load(create: Boolean): AdbKey {
            val keys = store()
            if (!keys.containsAlias(ALIAS)) {
                check(create) { "本机密钥不存在，请重新配对" }
                // This key has signing capability only. Android Conscrypt can supply a
                // fully encoded PSS block to the Keystore via RSA/ECB/NoPadding, which
                // maps to SIGN + DIGEST_NONE. TLS itself always uses TLS 1.3 and PSS.
                val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                    .setCertificateSubject(X500Principal("CN=SimDisguise"))
                    .setCertificateNotBefore(Date(0))
                    .setCertificateNotAfter(Date(4102444800000L))
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PSS,
                        KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                        KeyProperties.DIGEST_SHA512, KeyProperties.DIGEST_NONE)
                    .build()
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE).apply {
                    initialize(spec)
                    generateKeyPair()
                }
            }
            return AdbKey(keys.getKey(ALIAS, null) as PrivateKey,
                keys.getCertificate(ALIAS) as X509Certificate)
        }
    }

    val adbPublicKey: ByteArray
        get() = (certificate.publicKey as RSAPublicKey).adbEncoded("SimDisguise@localhost")

    private val client = object : X509ExtendedKeyManager() {
        private fun choose(types: Array<out String>?): String? =
            ALIAS.takeIf { types?.contains("RSA") == true }

        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?,
                                       socket: Socket?) = choose(types)

        override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?,
                                             engine: SSLEngine?) = choose(types)

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == ALIAS) arrayOf(certificate) else null

        override fun getPrivateKey(alias: String?): PrivateKey? =
            if (alias == ALIAS) privateKey else null

        override fun getClientAliases(type: String?, issuers: Array<out Principal>?): Array<String>? =
            if (type == "RSA") arrayOf(ALIAS) else null

        override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null

        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?,
                                       socket: Socket?): String? = null
    }

    // Android's local pairing service and adbd use separate ephemeral self-signed
    // certificates. Pairing is authenticated by the code + TLS exporter (SPAKE2).
    // The transport is loopback-only. Never install this trust manager globally.
    private val localPeer = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("仅支持客户端模式")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.singleOrNull() ?: throw CertificateException("本机调试证书无效")
            try {
                val rsa = leaf.publicKey as? RSAPublicKey ?: throw CertificateException()
                if (rsa.modulus.bitLength() < 2048) throw CertificateException()
                leaf.verify(rsa)
            } catch (e: Exception) {
                throw CertificateException("本机调试证书校验失败", e)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    fun sslContext(): SSLContext = SSLContext.getInstance("TLSv1.3").apply {
        init(arrayOf<KeyManager>(client), arrayOf<TrustManager>(localPeer), null)
    }
}

private const val ANDROID_PUBKEY_MODULUS_SIZE = 2048 / 8
private const val ANDROID_PUBKEY_MODULUS_SIZE_WORDS = ANDROID_PUBKEY_MODULUS_SIZE / 4
private const val RSA_PUBLIC_KEY_SIZE = 524

private fun BigInteger.toAdbEncoded(): IntArray {
    // little-endian integer with padding zeros in the end

    val encoded = IntArray(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
    val r32 = BigInteger.ZERO.setBit(32)

    var tmp = this.add(BigInteger.ZERO)
    for (i in 0 until ANDROID_PUBKEY_MODULUS_SIZE_WORDS) {
        val out = tmp.divideAndRemainder(r32)
        tmp = out[0]
        encoded[i] = out[1].toInt()
    }
    return encoded
}

private fun RSAPublicKey.adbEncoded(name: String): ByteArray {
    // https://cs.android.com/android/platform/superproject/+/android-10.0.0_r30:system/core/libcrypto_utils/android_pubkey.c

    /*
    typedef struct RSAPublicKey {
        uint32_t modulus_size_words; // ANDROID_PUBKEY_MODULUS_SIZE
        uint32_t n0inv; // n0inv = -1 / N[0] mod 2^32
        uint8_t modulus[ANDROID_PUBKEY_MODULUS_SIZE];
        uint8_t rr[ANDROID_PUBKEY_MODULUS_SIZE]; // rr = (2^(rsa_size)) ^ 2 mod N
        uint32_t exponent;
    } RSAPublicKey;
    */

    val r32 = BigInteger.ZERO.setBit(32)
    val n0inv = modulus.remainder(r32).modInverse(r32).negate()
    val r = BigInteger.ZERO.setBit(ANDROID_PUBKEY_MODULUS_SIZE * 8)
    val rr = r.modPow(BigInteger.valueOf(2), modulus)

    val buffer = ByteBuffer.allocate(RSA_PUBLIC_KEY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
    buffer.putInt(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
    buffer.putInt(n0inv.toInt())
    modulus.toAdbEncoded().forEach { buffer.putInt(it) }
    rr.toAdbEncoded().forEach { buffer.putInt(it) }
    buffer.putInt(publicExponent.toInt())

    val base64Bytes = Base64.encode(buffer.array(), Base64.NO_WRAP)
    val nameBytes = " $name\u0000".toByteArray()
    val bytes = ByteArray(base64Bytes.size + nameBytes.size)
    base64Bytes.copyInto(bytes)
    nameBytes.copyInto(bytes, base64Bytes.size)
    return bytes
}
