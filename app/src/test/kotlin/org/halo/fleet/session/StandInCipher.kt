package org.halo.fleet.session

/** Keystore needs a device, so this stands in for it in tests. */
object StandInCipher : TokenCipher {
    override fun encrypt(plaintext: ByteArray) = plaintext.reversedArray()

    override fun decrypt(sealed: ByteArray) = sealed.reversedArray()
}
