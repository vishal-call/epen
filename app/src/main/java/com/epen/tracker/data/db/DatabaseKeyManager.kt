package com.epen.tracker.data.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Generates and wraps a 256-bit SQLCipher passphrase using an Android Keystore AES/GCM key.
 * Zero external crypto wrapper dependencies; hardware-backed on API 26+ devices.
 */
object DatabaseKeyManager {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "epen_db_master_key"
    private const val PREFS_NAME = "epen_secure_meta"
    private const val PREF_CIPHER_TEXT = "db_key_ct"
    private const val PREF_IV = "db_key_iv"

    fun getOrCreatePassphrase(context: Context): ByteArray {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingCt = prefs.getString(PREF_CIPHER_TEXT, null)
        val existingIv = prefs.getString(PREF_IV, null)
        val masterKey = getOrCreateMasterKey()

        if (existingCt != null && existingIv != null) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                masterKey,
                GCMParameterSpec(128, Base64.decode(existingIv, Base64.NO_WRAP))
            )
            return cipher.doFinal(Base64.decode(existingCt, Base64.NO_WRAP))
        }

        val rawPassphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        storePassphrase(context, rawPassphrase)
        return rawPassphrase
    }

    fun storePassphrase(context: Context, rawPassphrase: ByteArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val masterKey = getOrCreateMasterKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val encrypted = cipher.doFinal(rawPassphrase)

        prefs.edit()
            .putString(PREF_CIPHER_TEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(PREF_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        keyGen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return keyGen.generateKey()
    }
}
