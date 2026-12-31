package com.bulut.cloudbot.update

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Optional credential stays on this device. Never committed, logged, or shared with redirects. */
class UpdateTokenVault(context: Context) {
    private val prefs = context.getSharedPreferences("cloudbot_update_auth",Context.MODE_PRIVATE)
    private val alias = "cloudbot_update_auth_v1"
    private var session: String? = null

    @Synchronized fun token(): String? {
        session?.let { return it }
        val saved = prefs.getString("encrypted_token",null) ?: return null
        return try {
            val bytes = Base64.decode(saved,Base64.NO_WRAP)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
            cipher.doFinal(bytes.copyOfRange(12,bytes.size)).toString(Charsets.UTF_8).also { session = it }
        } catch (_: Exception) { clear(); null }
    }
    @Synchronized fun set(value: String,remember: Boolean) {
        val trimmed = value.trim()
        require(trimmed.length in 20..512 && trimmed.all { it.isLetterOrDigit() || it == '_' || it == '-' })
        if (remember) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE,key(true))
            require(cipher.iv.size == 12)
            val encrypted = cipher.iv + cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            check(prefs.edit().putString("encrypted_token",Base64.encodeToString(encrypted,Base64.NO_WRAP)).commit())
        } else prefs.edit().remove("encrypted_token").apply()
        session = trimmed
    }
    @Synchronized fun clear() {
        session = null
        prefs.edit().remove("encrypted_token").apply()
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) } }
        catch (_: Exception) { /* old encrypted data already removed */ }
    }
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
}
