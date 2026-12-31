package com.ahuman.assistant.testsupport

import android.util.Base64
import com.ahuman.assistant.data.contacts.PayloadCipher

/**
 * Reversible, non-plaintext test cipher. Only used in unit tests; production
 * uses AndroidKeystoreCipher (AES-256-GCM with a non-exportable Keystore key).
 */
class FakeCipher(private val key: Byte = 0x5A) : PayloadCipher {
    override fun encrypt(plaintext: String): String {
        val bytes = plaintext.toByteArray(Charsets.UTF_8)
        val out = ByteArray(bytes.size) { (bytes[it].toInt() xor key.toInt()).toByte() }
        return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
    }

    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith(PREFIX)) { "bad ciphertext" }
        val bytes = Base64.decode(ciphertext.removePrefix(PREFIX), Base64.NO_WRAP)
        return String(ByteArray(bytes.size) { (bytes[it].toInt() xor key.toInt()).toByte() }, Charsets.UTF_8)
    }

    companion object {
        const val PREFIX = "enc:"
    }
}
