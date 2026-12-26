package com.stillm8.openphone

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Provider settings, kept on the phone. The API key and ChatGPT tokens are encrypted with an Android Keystore key. */
class Config(context: Context) {
    private val prefs = context.getSharedPreferences("openphone", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("url", "https://api.openai.com/v1")!!
        set(v) = prefs.edit().putString("url", v.trim().trimEnd('/')).apply()
    var model: String
        get() = prefs.getString("model", "")!!
        set(v) = prefs.edit().putString("model", v.trim()).apply()
    var askEveryTime: Boolean
        get() = prefs.getBoolean("askAll", false)
        set(v) = prefs.edit().putBoolean("askAll", v).apply()
    var sendScreenshots: Boolean
        get() = prefs.getBoolean("shots", true)
        set(v) = prefs.edit().putBoolean("shots", v).apply()

    var chatModel: String
        get() = prefs.getString("chatModel", "")!!
        set(v) = prefs.edit().putString("chatModel", v).apply()

    /** Thinking levels the chosen ChatGPT model accepts. */
    var efforts: List<String>
        get() = prefs.getString("efforts", "")!!.split(',').filter { it.isNotEmpty() }.ifEmpty { Thinking.COMMON }
        set(v) = prefs.edit().putString("efforts", v.joinToString(",")).apply()
    var effort: String
        get() = prefs.getString("effort", Thinking.DEFAULT)!!
        set(v) = prefs.edit().putString("effort", v).apply()

    /** False until the user picks a level; other providers may reject the setting, so it is not sent before that. */
    val effortChosen: Boolean get() = prefs.contains("effort")

    /** Random ID for this installation, required by Sign in with ChatGPT. */
    val hostId: String
        get() = prefs.getString("hostId", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
            prefs.edit().putString("hostId", it).apply()
        }

    var apiKey: String
        get() = secret("key")
        set(v) = setSecret("key", v.trim())

    fun secret(name: String): String = runCatching {
        val (iv, data) = prefs.getString(name, null)!!.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
        String(c.doFinal(data))
    }.getOrDefault("")

    fun setSecret(name: String, value: String) {
        if (value.isBlank()) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        val enc = listOf(c.iv, c.doFinal(value.toByteArray()))
            .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        prefs.edit().putString(name, enc).apply()
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("openphone", null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder("openphone", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }
}
