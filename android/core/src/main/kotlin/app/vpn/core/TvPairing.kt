package app.vpn.core

import cafe.cryptography.curve25519.CompressedRistretto
import cafe.cryptography.curve25519.RistrettoElement
import cafe.cryptography.curve25519.Scalar
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

enum class TvTarget(val label: String) { HAPP("Happ"), INCY("INCY"), KVN("КВН от дяди Миши") }

object TvPairing {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()
    private val codePattern = Regex("[$ALPHABET]{8}")
    private val happPattern = Regex("[A-Z0-9]{5}")

    fun code(value: String, target: TvTarget): String? {
        val raw = value.trim()
        val pattern = if (target == TvTarget.HAPP) happPattern else codePattern
        fun valid(input: String?) = input?.uppercase(Locale.ROOT)?.takeIf(pattern::matches)
        valid(raw)?.let { return it }
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)
        val permitted = when (target) {
            TvTarget.HAPP -> scheme == "happ" || (scheme == "https" && host in setOf("tv.happ.su", "check.happ.su", "tv.happ-proxy.com"))
            TvTarget.INCY -> scheme == "incy" || (scheme == "https" && host in setOf("check.incytv.com", "incy.cc", "incy.tv", "tv.incy.cc"))
            TvTarget.KVN -> scheme == "kvn-tv" && host == "pair"
        }
        if (!permitted) return null
        val query = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=') to it.substringAfter('=', "") }
        return query.firstNotNullOfOrNull { (name, item) -> if (name in setOf("code", "uid", "id")) valid(item) else null }
            ?: valid(uri.path?.trimEnd('/')?.substringAfterLast('/'))
            ?: valid(uri.host)
    }

    fun subscriptionUrl(input: String): String? {
        val value = input.trim()
        if (value.length > 2048) return null
        val url = runCatching { URI(value) }.getOrNull() ?: return null
        return value.takeIf { url.scheme.equals("https", true) && url.host != null &&
            url.userInfo == null && url.fragment == null && !url.rawPath.isNullOrBlank() && url.rawPath != "/" }
    }

    fun newCode(): String = (1..8).joinToString("") { ALPHABET[random.nextInt(ALPHABET.length)].toString() }
    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    internal fun generator(code: String, sid: ByteArray, target: TvTarget): RistrettoElement {
        require(sid.size == 16)
        return RistrettoElement.fromUniformBytes(MessageDigest.getInstance("SHA-512").digest(domain(target) + code.toByteArray() + sid))
    }

    fun keyPair(code: String, sid: ByteArray, target: TvTarget): KeyPair {
        require(target != TvTarget.HAPP && codePattern.matches(code))
        var scalar: Scalar
        do { scalar = Scalar.fromBytesModOrderWide(randomBytes(64)) } while (scalar == Scalar.ZERO)
        return KeyPair(generator(code, sid, target).multiply(scalar).compress().toByteArray(), scalar, sid, domain(target))
    }

    private fun domain(target: TvTarget) =
        (if (target == TvTarget.INCY) "CPace255-INCY-TVRELAY-v1" else "CPace255-KVN-TVRELAY-v1").toByteArray()

    class KeyPair internal constructor(val point: ByteArray, private val scalar: Scalar, private val sid: ByteArray, private val domain: ByteArray) {
        private fun key(peer: ByteArray): ByteArray {
            require(peer.size == 32 && peer.any { it.toInt() != 0 } && !peer.contentEquals(point))
            val shared = CompressedRistretto(peer).decompress().multiply(scalar).compress().toByteArray()
            val order = point.indices.first { point[it] != peer[it] }
            val points = if ((point[order].toInt() and 255) < (peer[order].toInt() and 255)) point + peer else peer + point
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(sid, "HmacSHA256"))
            val extracted = mac.doFinal(shared + points)
            mac.init(SecretKeySpec(extracted, "HmacSHA256"))
            return mac.doFinal(domain + byteArrayOf(1))
        }

        fun encrypt(peer: ByteArray, payload: ByteArray): ByteArray {
            val nonce = randomBytes(12)
            return nonce + crypt(true, key(peer), nonce, payload)
        }

        fun decrypt(peer: ByteArray, combined: ByteArray): ByteArray {
            require(combined.size in 29..4096)
            return crypt(false, key(peer), combined.copyOfRange(0, 12), combined.copyOfRange(12, combined.size))
        }

        private fun crypt(encrypt: Boolean, key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
            val cipher = ChaCha20Poly1305()
            cipher.init(encrypt, AEADParameters(KeyParameter(key), 128, nonce))
            val output = ByteArray(cipher.getOutputSize(input.size))
            val written = cipher.processBytes(input, 0, input.size, output, 0)
            val total = written + cipher.doFinal(output, written)
            return output.copyOf(total)
        }
    }
}
