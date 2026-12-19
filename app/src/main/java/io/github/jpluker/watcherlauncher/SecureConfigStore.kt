package io.github.jpluker.watcherlauncher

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

/**
 * Plex tokens are never written in plaintext. The AES key remains in Android Keystore.
 * App data backup is disabled because Keystore keys cannot be restored with SharedPreferences.
 */
class SecureConfigStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("watcher_config", Context.MODE_PRIVATE)
    private val keyAlias = "watcher_plex_token_v1"

    fun clientId(): String {
        preferences.getString("client_id", null)?.let { return it }
        val id = UUID.randomUUID().toString()
        preferences.edit().putString("client_id", id).apply()
        return id
    }

    fun load(): PlexConfig? {
        val server = preferences.getString("plex_url", null) ?: return null
        val encrypted = preferences.getString("plex_token", null) ?: return null
        val payload = Base64.decode(encrypted, Base64.NO_WRAP)
        require(payload.size > 12) { "Saved credentials are invalid." }
        val decipher = Cipher.getInstance("AES/GCM/NoPadding")
        decipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
        val token = String(decipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
        return PlexConfig(server, token)
    }

    fun save(config: PlexConfig) {
        val url = PlexAddress.normalize(config.serverUrl)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val payload = cipher.iv + cipher.doFinal(config.token.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString("plex_url", url)
            .putString("plex_token", Base64.encodeToString(payload, Base64.NO_WRAP))
            .apply()
    }

    fun clear() {
        preferences.edit().remove("plex_url").remove("plex_token").apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
