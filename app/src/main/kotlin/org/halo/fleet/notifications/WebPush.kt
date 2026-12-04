package org.halo.fleet.notifications

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The keys that let only this device read its notifications: its P-256
 * [publicKey] as an uncompressed point and the [auth] secret it shares with
 * Fleet. [agree] computes the ECDH secret of the device's private key, which
 * stays in Android Keystore, with a sender's public key.
 */
class PushKeys(val publicKey: ByteArray, val auth: ByteArray, private val agree: (ECPublicKey) -> ByteArray) {
    val p256dh: String get() = base64Url(publicKey)
    val authSecret: String get() = base64Url(auth)

    internal fun agreeWith(sender: ECPublicKey) = agree(sender)
}

/**
 * Reads a Web Push message encrypted for [keys] with `aes128gcm`, as RFC 8291
 * describes. Fleet sends a single record, so a message of several is refused.
 *
 * @throws GeneralSecurityException when the message was not encrypted for
 *   these keys or is malformed.
 */
fun decryptWebPush(message: ByteArray, keys: PushKeys): ByteArray {
    if (message.size < HEADER_SIZE + TAG_SIZE + 1) throw GeneralSecurityException("The message is too short")
    val salt = message.copyOfRange(0, SALT_SIZE)
    val recordSize = ByteBuffer.wrap(message, SALT_SIZE, 4).int.toLong() and 0xffffffffL
    if (message[SALT_SIZE + 4].toInt() and 0xff != POINT_SIZE) throw GeneralSecurityException("Unexpected key ID")
    val senderKey = message.copyOfRange(SALT_SIZE + 5, HEADER_SIZE)
    val record = message.copyOfRange(HEADER_SIZE, message.size)
    if (record.size > recordSize) throw GeneralSecurityException("The message has more than one record")

    val secret = keys.agreeWith(publicKey(senderKey))
    val ikm = hmac(hmac(keys.auth, secret), "WebPush: info\u0000".encodeToByteArray() + keys.publicKey + senderKey + 1)
    val prk = hmac(salt, ikm)
    val key = hmac(prk, "Content-Encoding: aes128gcm\u0000".encodeToByteArray() + 1).copyOf(16)
    val nonce = hmac(prk, "Content-Encoding: nonce\u0000".encodeToByteArray() + 1).copyOf(12)
    val padded = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE * 8, nonce))
        doFinal(record)
    }
    // The last record ends with the delimiter 2, then any zero padding.
    val end = padded.indexOfLast { it != 0.toByte() }
    if (end < 0 || padded[end] != LAST_RECORD) throw AEADBadTagException("Bad padding")
    return padded.copyOf(end)
}

/** Encodes a P-256 public key as an uncompressed point. */
fun ECPublicKey.uncompressed(): ByteArray =
    byteArrayOf(4) + w.affineX.unsigned32() + w.affineY.unsigned32()

/** Reads an uncompressed P-256 point, refusing one that is not on the curve. */
fun publicKey(point: ByteArray): ECPublicKey {
    if (point.size != POINT_SIZE || point[0] != 4.toByte()) throw GeneralSecurityException("Not an uncompressed point")
    val x = BigInteger(1, point.copyOfRange(1, 33))
    val y = BigInteger(1, point.copyOfRange(33, 65))
    val curve = p256.curve
    val p = (curve.field as ECFieldFp).p
    if (x >= p || y >= p || y.modPow(TWO, p) != x.modPow(THREE, p).add(curve.a.multiply(x)).add(curve.b).mod(p)) {
        throw GeneralSecurityException("The point is not on the curve")
    }
    return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), p256)) as ECPublicKey
}

fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

fun fromBase64Url(text: String): ByteArray = Base64.getUrlDecoder().decode(text.trimEnd('='))

val p256: ECParameterSpec by lazy {
    AlgorithmParameters.getInstance("EC").run {
        init(ECGenParameterSpec("secp256r1"))
        getParameterSpec(ECParameterSpec::class.java)
    }
}

private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }

private fun BigInteger.unsigned32(): ByteArray {
    val bytes = toByteArray()
    return when {
        bytes.size == 32 -> bytes
        bytes.size > 32 -> bytes.copyOfRange(bytes.size - 32, bytes.size)
        else -> ByteArray(32 - bytes.size) + bytes
    }
}

private operator fun ByteArray.plus(byte: Int) = this + byteArrayOf(byte.toByte())

private const val SALT_SIZE = 16
private const val POINT_SIZE = 65
private const val HEADER_SIZE = SALT_SIZE + 4 + 1 + POINT_SIZE
private const val TAG_SIZE = 16
private const val LAST_RECORD: Byte = 2
private val TWO = BigInteger.valueOf(2)
private val THREE = BigInteger.valueOf(3)
