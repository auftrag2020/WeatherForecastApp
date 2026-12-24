package de.stundenblick.app.net

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 6238 one-time codes (SHA-1, 6 digits, 30 seconds), as used by the Untis Mobile key. */
object Totp {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun code(secret: String, timeMillis: Long): Int {
        val counter = timeMillis / 1000 / 30
        val msg = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() }
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(base32(secret), "HmacSHA1")) }
        val h = mac.doFinal(msg)
        val o = h.last().toInt() and 0xf
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or
            ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        return bin % 1_000_000
    }

    fun base32(s: String): ByteArray {
        var buffer = 0
        var bits = 0
        val out = ArrayList<Byte>()
        for (c in s.uppercase().filter { !it.isWhitespace() && it != '=' && it != '-' }) {
            val v = ALPHABET.indexOf(c)
            require(v >= 0) { "Ungültiger Schlüssel" }
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out += (buffer shr bits).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        require(out.isNotEmpty()) { "Ungültiger Schlüssel" }
        return out.toByteArray()
    }
}
