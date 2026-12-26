package com.ktlandrop.companion.network

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey

// The signing key stays in Android Keystore, including across app updates and restarts.
internal object RecycleIdentity {
    private const val alias = "kt.recycle.v1"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun modulus(): ByteArray? {
        val key = store().getCertificate(alias)?.publicKey as? RSAPublicKey ?: return null
        val bytes = key.modulus.toByteArray()
        return bytes.copyOfRange(bytes.size - 256, bytes.size)
    }

    fun matches(id: String): Boolean {
        if (id.isBlank()) return false
        return runCatching {
            val bytes = modulus() ?: return false
            encode(MessageDigest.getInstance("SHA-256").digest(bytes)) == id
        }.getOrDefault(false)
    }

    fun publicKey(): String {
        if (modulus() == null) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build())
            generator.generateKeyPair()
        }
        return encode(checkNotNull(modulus()))
    }

    fun sign(nonce: String, item: PcFileItem, comic: Boolean): String {
        require(nonce.matches(Regex("[a-f0-9]{32}")))
        val signature = Signature.getInstance("SHA256withRSA")
        signature.initSign(store().getKey(alias, null) as PrivateKey)
        val domain = if (comic) "KTLanDrop-comic-recycle-v1" else "KTLanDrop-recycle-v1"
        signature.update("$domain\n$nonce\n${item.path}\n${item.recycleRevision}".toByteArray(Charsets.UTF_8))
        return encode(signature.sign())
    }
}
