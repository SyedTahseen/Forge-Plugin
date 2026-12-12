package com.forge.github

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.rk.extension.ExtensionSettings
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

data class Account(val login: String, val token: String, val id: Long, val name: String?, val avatarUrl: String)

data class AccountBook(val active: String?, val accounts: List<Account>) {
    val activeAccount: Account?
        get() = accounts.firstOrNull { it.login == active }
}

object TokenStore {
    private const val ALIAS = "forge_github_plugin_key"
    private const val PREFS = "forge_github_plugin_auth"
    private const val KEY_TOKEN = "token"
    private const val KEY_ACCOUNTS = "accounts"
    private const val KEY_SETTING = "accounts_v1"

    const val PREFERENCE_KEY = "com.forge.github.$KEY_SETTING"

    lateinit var settings: ExtensionSettings

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let {
            return it
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun decrypt(encoded: String): String? =
        runCatching {
                val blob = Base64.decode(encoded, Base64.NO_WRAP)
                val cipher =
                    Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, blob, 0, 12))
                    }
                String(cipher.doFinal(blob, 12, blob.size - 12), Charsets.UTF_8)
            }
            .onFailure { ForgeLog.w("Could not decrypt stored credentials", it) }
            .getOrNull()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadBook(context: Context): AccountBook {
        val saved = settings.getString(KEY_SETTING, "").orEmpty()
        if (saved.isNotEmpty()) return parse(saved)

        val old = prefs(context).getString(KEY_ACCOUNTS, null)?.let { decrypt(it) }
        val book = old?.let { parse(it) } ?: return AccountBook(null, emptyList())
        if (book.accounts.isNotEmpty()) saveBook(context, book)
        return book
    }

    private fun parse(json: String): AccountBook =
        runCatching {
                val root = JSONObject(json)
                val arr = root.getJSONArray("accounts")
                val list =
                    (0 until arr.length()).map { i ->
                        val o = arr.getJSONObject(i)
                        Account(
                            login = o.getString("login"),
                            token = o.getString("token"),
                            id = o.optLong("id"),
                            name = o.optString("name").takeIf { it.isNotBlank() },
                            avatarUrl = o.optString("avatarUrl"),
                        )
                    }
                val active = root.optString("active").takeIf { a -> list.any { it.login == a } } ?: list.firstOrNull()?.login
                AccountBook(active, list)
            }
            .onFailure { ForgeLog.w("Stored account list is unreadable", it) }
            .getOrDefault(AccountBook(null, emptyList()))

    fun saveBook(context: Context, book: AccountBook) {
        val arr = JSONArray()
        for (a in book.accounts) {
            arr.put(
                JSONObject()
                    .put("login", a.login)
                    .put("token", a.token)
                    .put("id", a.id)
                    .put("name", a.name ?: "")
                    .put("avatarUrl", a.avatarUrl)
            )
        }
        val root = JSONObject().put("active", book.active ?: "").put("accounts", arr)
        settings.putString(KEY_SETTING, root.toString())
        prefs(context).edit().remove(KEY_ACCOUNTS).apply()
    }

    fun loadLegacyToken(context: Context): String? =
        prefs(context).getString(KEY_TOKEN, null)?.let { decrypt(it) }

    fun clearLegacy(context: Context) {
        prefs(context).edit().remove(KEY_TOKEN).apply()
    }
}
