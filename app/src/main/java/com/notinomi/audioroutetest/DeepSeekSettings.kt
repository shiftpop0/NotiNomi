package com.notinomi.audioroutetest

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class DeepSeekSettings(context: Context) {
    data class Snapshot(
        val enabled: Boolean,
        val longMessageThreshold: Int,
        val hasApiKey: Boolean,
        val summaryStyle: AiPromptPolicy.SummaryStyle,
        val customInstruction: String,
    )

    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val credentials = DeepSeekCredentialStore(appContext)

    fun snapshot(): Snapshot {
        val savedStyle = preferences.getString(
            KEY_SUMMARY_STYLE,
            AiPromptPolicy.SummaryStyle.NATURAL.name,
        )
        return Snapshot(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            longMessageThreshold = preferences.getInt(
                KEY_LONG_THRESHOLD,
                DEFAULT_LONG_THRESHOLD,
            ),
            hasApiKey = credentials.read() != null,
            summaryStyle = AiPromptPolicy.SummaryStyle.entries
                .firstOrNull { it.name == savedStyle }
                ?: AiPromptPolicy.SummaryStyle.NATURAL,
            customInstruction = AiPromptPolicy.sanitizeCustomInstruction(
                preferences.getString(
                    KEY_CUSTOM_INSTRUCTION,
                    AiPromptPolicy.DEFAULT_CUSTOM_INSTRUCTION,
                ).orEmpty(),
            ),
        )
    }

    fun setEnabled(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun setLongMessageThreshold(threshold: Int) {
        require(threshold in 80..1_000)
        preferences.edit { putInt(KEY_LONG_THRESHOLD, threshold) }
    }

    fun setSummaryStyle(style: AiPromptPolicy.SummaryStyle) {
        preferences.edit { putString(KEY_SUMMARY_STYLE, style.name) }
    }

    fun setCustomInstruction(instruction: String) {
        preferences.edit {
            putString(
                KEY_CUSTOM_INSTRUCTION,
                AiPromptPolicy.sanitizeCustomInstruction(instruction),
            )
        }
    }

    fun restoreDefaultCustomInstruction() {
        preferences.edit { remove(KEY_CUSTOM_INSTRUCTION) }
    }

    fun saveApiKey(apiKey: String) {
        require(apiKey.isNotBlank())
        credentials.save(apiKey.trim())
    }

    fun readApiKey(): String? = credentials.read()

    fun deleteApiKey() {
        credentials.delete()
        setEnabled(false)
    }

    companion object {
        const val MODEL = "deepseek-v4-flash"
        const val DEFAULT_LONG_THRESHOLD = 200
        private const val PREFERENCES_NAME = "notinomi_deepseek_settings"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_LONG_THRESHOLD = "long_message_threshold"
        private const val KEY_SUMMARY_STYLE = "summary_style"
        private const val KEY_CUSTOM_INSTRUCTION = "custom_instruction"
    }
}

private class DeepSeekCredentialStore(context: Context) {
    private val preferences =
        context.getSharedPreferences("notinomi_deepseek_credentials", Context.MODE_PRIVATE)

    fun save(value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        preferences.edit {
            putString(KEY_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        }
    }

    fun read(): String? {
        val ciphertext = preferences.getString(KEY_CIPHERTEXT, null) ?: return null
        val iv = preferences.getString(KEY_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
            )
            String(
                cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)),
                Charsets.UTF_8,
            )
        }.getOrNull()
    }

    fun delete() {
        preferences.edit {
            remove(KEY_CIPHERTEXT)
            remove(KEY_IV)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore",
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "notinomi_deepseek_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_CIPHERTEXT = "ciphertext"
        const val KEY_IV = "iv"
    }
}
