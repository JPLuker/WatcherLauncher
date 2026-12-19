package io.github.jpluker.watcherlauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Update preferences are independent of Plex credentials. */
internal class UpdatePreferences(context: Context) {
    private val settings = context.applicationContext.getSharedPreferences("watcher_updates", Context.MODE_PRIVATE)
    private val alias = "watcher_github_token_v1"

    var automatic: Boolean
        get() = settings.getBoolean("automatic", false)
        set(value) { settings.edit().putBoolean("automatic", value).apply() }

    var beta: Boolean
        get() = settings.getBoolean("beta", false)
        set(value) { settings.edit().putBoolean("beta", value).apply() }

    fun shouldCheck(now: Long = System.currentTimeMillis()): Boolean {
        if (!automatic) return false
        val last = settings.getLong("last_check", 0L)
        return last <= 0L || now < last || now - last >= 86_400_000L
    }

    fun markCheck(now: Long = System.currentTimeMillis()) {
        settings.edit().putLong("last_check", now).apply()
    }

    fun token(): String? {
        val encrypted = settings.getString("read_token", null) ?: return null
        val payload = Base64.decode(encrypted, Base64.NO_WRAP)
        require(payload.size > 12) { "Saved GitHub token is invalid." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
        return String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
    }

    fun hasToken(): Boolean = settings.contains("read_token")

    fun saveToken(readOnlyToken: String) {
        require(readOnlyToken.isNotBlank()) { "Enter a read-only GitHub token." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(readOnlyToken.trim().toByteArray(Charsets.UTF_8))
        settings.edit()
            .putString("read_token", Base64.encodeToString(payload, Base64.NO_WRAP))
            .remove("last_check")
            .apply()
    }

    fun clearToken() {
        settings.edit().remove("read_token").remove("last_check").apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
