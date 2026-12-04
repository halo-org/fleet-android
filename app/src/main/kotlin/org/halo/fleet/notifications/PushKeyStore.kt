package org.halo.fleet.notifications

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyAgreement

/**
 * Keeps this device's Web Push keys. The private key is made and used inside
 * Android Keystore, so it never leaves secure hardware. The auth secret only
 * proves a message came from the server that was given it, so it is kept in
 * app-private preferences.
 */
class PushKeyStore(context: Context) {

    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    @Synchronized
    fun current(): PushKeys? {
        val auth = preferences.getString(AUTH, null)?.let(::fromBase64Url) ?: return null
        val keyStore = keyStore()
        val private = keyStore.getKey(ALIAS, null) as? PrivateKey ?: return null
        val public = keyStore.getCertificate(ALIAS)?.publicKey as? ECPublicKey ?: return null
        return keys(private, public, auth)
    }

    /** Replaces the keys with new ones, so messages sent to the old ones can no longer be read. */
    @Synchronized
    fun create(): PushKeys {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .build()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            .apply { initialize(spec) }
            .generateKeyPair()
        val auth = ByteArray(16).also(SecureRandom()::nextBytes)
        preferences.edit(commit = true) { putString(AUTH, base64Url(auth)) }
        return keys(pair.private, pair.public as ECPublicKey, auth)
    }

    @Synchronized
    fun delete() {
        keyStore().deleteEntry(ALIAS)
        preferences.edit(commit = true) { remove(AUTH) }
    }

    private fun keys(private: PrivateKey, public: ECPublicKey, auth: ByteArray) =
        PushKeys(public.uncompressed(), auth) { sender ->
            KeyAgreement.getInstance("ECDH", PROVIDER).run {
                init(private)
                doPhase(sender, true)
                generateSecret()
            }
        }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "web_push"
        const val FILE = "push_keys"
        const val AUTH = "auth"
    }
}
