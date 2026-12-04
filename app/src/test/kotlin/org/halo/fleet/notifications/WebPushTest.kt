package org.halo.fleet.notifications

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.spec.ECPrivateKeySpec
import javax.crypto.KeyAgreement

/** RFC 8291's worked example, read back by the receiving side. */
class WebPushTest {

    private val receiverPrivate = KeyFactory.getInstance("EC")
        .generatePrivate(ECPrivateKeySpec(BigInteger(1, fromBase64Url("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94")), p256))
    private val receiverPublic = fromBase64Url("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4")
    private val auth = fromBase64Url("BTBZMqHH6r4Tts7J_aSIgg")

    private val message = fromBase64Url(
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_" +
            "yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
    )

    private fun keys(auth: ByteArray = this.auth) = PushKeys(receiverPublic, auth) { sender ->
        KeyAgreement.getInstance("ECDH").run {
            init(receiverPrivate)
            doPhase(sender, true)
            generateSecret()
        }
    }

    @Test
    fun decryptsTheRfcExample() {
        assertEquals("When I grow up, I want to be a watermelon", decryptWebPush(message, keys()).decodeToString())
    }

    @Test
    fun keysAreGivenToFleetInBase64Url() {
        assertEquals("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4", keys().p256dh)
        assertEquals("BTBZMqHH6r4Tts7J_aSIgg", keys().authSecret)
        assertArrayEquals(receiverPublic, publicKey(receiverPublic).uncompressed())
    }

    @Test
    fun aMessageForOtherKeysIsRefused() {
        assertThrows(GeneralSecurityException::class.java) { decryptWebPush(message, keys(auth = ByteArray(16))) }
    }

    @Test
    fun aTamperedMessageIsRefused() {
        val tampered = message.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { decryptWebPush(tampered, keys()) }
    }

    @Test
    fun aTruncatedMessageIsRefused() {
        assertThrows(GeneralSecurityException::class.java) { decryptWebPush(message.copyOf(90), keys()) }
    }

    @Test
    fun aSenderKeyOffTheCurveIsRefused() {
        val offCurve = message.copyOf().also { it[30] = (it[30] + 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { decryptWebPush(offCurve, keys()) }
    }
}
