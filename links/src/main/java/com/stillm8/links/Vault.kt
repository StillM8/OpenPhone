package com.stillm8.links

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Where sign-ins are kept. */
interface Store {
    fun get(name: String): JSONObject?
    fun set(name: String, value: JSONObject?)
    fun names(): Set<String>
}

/** Encrypted with a key that never leaves the phone's own key store. */
internal class Vault(context: Context) : Store {
    private val prefs = context.applicationContext.getSharedPreferences("links", Context.MODE_PRIVATE)

    override fun names(): Set<String> = prefs.all.keys

    override fun get(name: String): JSONObject? = runCatching {
        val (iv, data) = prefs.getString(name, null)!!.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val c = Cipher.getInstance(HOW)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        JSONObject(String(c.doFinal(data)))
    }.getOrNull()

    override fun set(name: String, value: JSONObject?) {
        if (value == null) { prefs.edit().remove(name).commit(); return }
        val c = Cipher.getInstance(HOW)
        c.init(Cipher.ENCRYPT_MODE, key())
        val text = listOf(c.iv, c.doFinal(value.toString().toByteArray())).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        // Some services change the key at every renewal. One that isn't written down would lock the user out.
        prefs.edit().putString(name, text).commit()
    }

    private fun key(): SecretKey = synchronized(LOCK) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("links", null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder("links", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }

    private companion object { const val HOW = "AES/GCM/NoPadding"; val LOCK = Any() }
}
