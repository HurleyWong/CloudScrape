@file:Suppress("DEPRECATION")
package com.cloudscrape.app.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable

@Serializable data class Account(val key: String, val client: String, val secret: String, val refresh: String = "",
    val access: String = "", val until: Long = 0, val nickname: String = "", val driveType: String = "default",
    val treeUri: String = "", val mountId: Int = 0, val avatar: String = "", val used: Long = 0, val total: Long = 0,
    val expired: Boolean = false, val remoteId: String = "") {
    val isOpenList get() = mountId > 0
    val isFolder get() = treeUri.isNotEmpty()
    val isWebDav get() = driveType == "webdav"
}
@Serializable data class Keys(val tmdb: String = "", val endpoint: String = "https://api.openai.com/v1/",
    val ai: String = "", val model: String = "gpt-4o-mini")

class Vault(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(context, "cloud_secrets",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    fun read(key: String) = prefs.getString(key, null).orEmpty()
    // Check the synchronous commit result before marking a drive active.
    @android.annotation.SuppressLint("UseKtx")
    fun put(key: String, value: String) { check(prefs.edit().putString(key, value).commit()) }
    fun accounts(): List<Account> = codec.decodeFromString(read("accounts").ifBlank { "[]" })
    @Synchronized fun save(a: Account) = put("accounts",codec.encodeToString(accounts().filterNot { it.key == a.key } + a))
    @Synchronized fun remove(id: String) = put("accounts",codec.encodeToString(accounts().filterNot { it.key == id }))
    fun keys(): Keys = codec.decodeFromString(read("keys").ifBlank { "{}" })
}
