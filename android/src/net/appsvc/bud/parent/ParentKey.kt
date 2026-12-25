package net.appsvc.bud.parent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The device's wrapping key never leaves AndroidKeyStore. No fallback to plaintext. */
internal enum class Credential(val title:String, val suffix:String) {
    DEEPSEEK("DeepSeek", "deepseek"), MINIMAX("MiniMax", "minimax")
}

internal class ParentKey(context: Context, providerName: Credential = Credential.DEEPSEEK) {
    // Preserve existing DeepSeek ciphertext and alias across updates.
    private val file = if (providerName == Credential.DEEPSEEK) "bud_credentials" else "bud_credentials_${providerName.suffix}"
    private val store = context.getSharedPreferences(file, Context.MODE_PRIVATE)
    private val alias = "net.appsvc.bud.${providerName.suffix}.v1"
    private val provider = "AndroidKeyStore"
    private fun keys() = KeyStore.getInstance(provider).apply { load(null) }
    private fun generate(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider).run {
            init(spec)
            generateKey()
        }
    }

    val fingerprint get() = store.getString("fingerprint", null)
    fun replace(bytes: ByteArray) {
        require(bytes.size in 12..1024 && bytes.all { it.toInt() in 33..126 })
        val key = keys().getKey(alias, null) as SecretKey? ?: generate()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(bytes)
        check(cipher.iv.size == 12)
        val blob = Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).take(5).joinToString("") { "%02x".format(it) }
        check(store.edit().putString("sealed", blob).putString("fingerprint", id).commit())
    }

    fun <T> withKey(use: (ByteArray) -> T): T {
        val blob = Base64.decode(checkNotNull(store.getString("sealed",null)), Base64.NO_WRAP)
        val key = keys().getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, 12))
        val clear = cipher.doFinal(blob, 12, blob.size-12)
        return try { use(clear) } finally { clear.fill(0) }
    }

    fun clear() {
        val ks = keys()
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        check(store.edit().clear().commit())
    }
}
