package com.jarvis.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys, stored only as Android Keystore AES-GCM ciphertext (spec 7.6). Exactly two aliases:
 * [BRAIN_API_KEY] and [VOICE_API_KEY]. The ciphertext lives in the shared-preferences file
 * [PREFS_FILE], which is excluded from cloud backup and device transfer by the app's backup rules.
 * Plaintext keys are never logged.
 */
class KeyVault(context: Context) {

    enum class Alias(val id: String) {
        BRAIN(BRAIN_API_KEY),
        VOICE(VOICE_API_KEY),
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun secretKey(alias: Alias): SecretKey {
        (keyStore.getEntry(alias.id, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias.id, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun put(alias: Alias, secret: String) {
        if (secret.isEmpty()) {
            prefs.edit().remove(alias.id).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(alias))
        val iv = cipher.iv
        val ct = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        val blob = ByteArray(1 + iv.size + ct.size)
        blob[0] = iv.size.toByte()
        System.arraycopy(iv, 0, blob, 1, iv.size)
        System.arraycopy(ct, 0, blob, 1 + iv.size, ct.size)
        prefs.edit().putString(alias.id, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun get(alias: Alias): String {
        val stored = prefs.getString(alias.id, null) ?: return ""
        return try {
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val ivLen = blob[0].toInt()
            val iv = blob.copyOfRange(1, 1 + ivLen)
            val ct = blob.copyOfRange(1 + ivLen, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(alias), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    fun has(alias: Alias): Boolean = prefs.contains(alias.id)

    companion object {
        const val BRAIN_API_KEY = "brain_api_key"
        const val VOICE_API_KEY = "voice_api_key"
        const val PREFS_FILE = "jarvis_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
