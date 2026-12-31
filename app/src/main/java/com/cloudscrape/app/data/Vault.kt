@file:Suppress("DEPRECATION")
package com.cloudscrape.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.Immutable
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Immutable
@Serializable data class Account(val key: String, val client: String, val secret: String, val refresh: String = "",
    val access: String = "", val until: Long = 0, val nickname: String = "", val driveType: String = "default",
    val treeUri: String = "", val mountId: Int = 0, val avatar: String = "", val used: Long = 0, val total: Long = 0,
    val expired: Boolean = false, val remoteId: String = "") {
    val isOpenList get() = mountId > 0 || client == AliyunDriveClient.OPENLIST_RELAY
    val isLegacyOpenList get() = mountId > 0 && refresh.isBlank()
    val isFolder get() = treeUri.isNotEmpty()
    val isWebDav get() = driveType == "webdav"
}
@Immutable
@Serializable data class Keys(val tmdb: String = "", val endpoint: String = "https://api.openai.com/v1/",
    val ai: String = "", val model: String = "gpt-4o-mini") {
    val hasCredentials: Boolean get() = tmdb.isNotBlank() || ai.isNotBlank()
}

/**
 * 原子持久化 + SHA-256 校验封装，确保 API 密钥在 Android Keystore 异常、系统更新或频繁账号 Token 刷新时永不丢失。
 */
internal object AtomicKeysFile {
    private const val MAGIC = "CSK1:"

    fun encode(keys: Keys): ByteArray {
        val payload = codec.encodeToString(keys)
        val digest = sha256(payload.toByteArray(Charsets.UTF_8))
        return "$MAGIC$digest\n$payload".toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): Keys? = runCatching {
        val text = bytes.toString(Charsets.UTF_8)
        if (!text.startsWith(MAGIC)) return null
        val nl = text.indexOf('\n')
        if (nl <= MAGIC.length) return null
        val expected = text.substring(MAGIC.length, nl)
        val payload = text.substring(nl + 1)
        if (sha256(payload.toByteArray(Charsets.UTF_8)) != expected) return null
        codec.decodeFromString<Keys>(payload)
    }.getOrNull()

    fun write(file: File, keys: Keys) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val data = encode(keys)
        FileOutputStream(tmp).use { out ->
            out.write(data)
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (!tmp.renameTo(file)) {
            file.writeBytes(data)
            tmp.delete()
        }
    }

    fun read(file: File): Keys? =
        if (!file.isFile) null else runCatching { decode(file.readBytes()) }.getOrNull()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/**
 * 独立于高频率刷新的账号密库的三层持久化后端（可纯 JVM 单测）：
 * 1. primary：独立 Android Keystore AES-256-GCM 加密配置（不与 AliPan Token 共用文件）
 * 2. backup：应用私有 noBackupFilesDir 原子校验文件（抵御 OEM ROM Keystore 失灵/失效）
 * 3. legacy：旧版 EncryptedSharedPreferences["keys"]（升级自动无感迁移）
 */
internal class ResilientKeysStore(
    private val readPrimary: () -> Keys?,
    private val writePrimary: (Keys) -> Boolean,
    private val readBackup: () -> Keys?,
    private val writeBackup: (Keys) -> Unit,
    private val readLegacy: () -> Keys?,
    private val writeLegacy: (Keys) -> Unit,
) {
    private val lock = Any()

    fun load(): Keys = synchronized(lock) {
        val primary = runCatching { readPrimary() }.getOrNull()
        val backup = runCatching { readBackup() }.getOrNull()
        if (primary != null) {
            if (backup == null && primary.hasCredentials) {
                runCatching { writeBackup(primary) }
            }
            return primary
        }
        if (backup != null) {
            runCatching { writePrimary(backup) }
            return backup
        }
        val legacy = runCatching { readLegacy() }.getOrNull()
        if (legacy != null) {
            runCatching { writeBackup(legacy) }
            runCatching { writePrimary(legacy) }
            return legacy
        }
        Keys()
    }

    fun save(keys: Keys) = synchronized(lock) {
        // 先落盘独立原子备份文件，确保即便 Keystore 偶发异常也不会丢失已保存的密钥。
        writeBackup(keys)
        runCatching { writePrimary(keys) }
        runCatching { writeLegacy(keys) }
    }
}

private class KeystoreKeysPrefs(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun secretKey(createIfMissing: Boolean): SecretKey? {
        val ks = keyStore()
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!createIfMissing) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }

    fun read(): Keys? {
        val encoded = prefs.getString(ENTRY, null) ?: return null
        val key = secretKey(createIfMissing = false) ?: return null
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        if (bytes.size <= 12) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        val raw = cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
        return codec.decodeFromString<Keys>(raw)
    }

    @android.annotation.SuppressLint("UseKtx")
    fun write(keys: Keys): Boolean {
        val raw = codec.encodeToString(keys).toByteArray(Charsets.UTF_8)
        fun encryptWithKey(): String {
            val key = secretKey(createIfMissing = true) ?: error("Missing keystore key")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            check(cipher.iv.size == 12)
            return Base64.encodeToString(cipher.iv + cipher.doFinal(raw), Base64.NO_WRAP)
        }
        val encoded = try {
            encryptWithKey()
        } catch (_: Exception) {
            // 若旧 Keystore 条目损坏/失效，重建专用密钥后重试一次。
            runCatching { keyStore().deleteEntry(ALIAS) }
            encryptWithKey()
        }
        return prefs.edit().putString(ENTRY, encoded).commit()
    }

    companion object {
        const val PREFS_NAME = "cloud_api_keys"
        private const val ALIAS = "cloudscrape_api_keys_v1"
        private const val ENTRY = "keys_gcm"
    }
}

class Vault(context: Context) {
    private val app = context.applicationContext
    private val prefsLock = Any()
    @Volatile private var cachedPrefs: SharedPreferences? = null
    @Volatile private var cachedAccounts: List<Account>? = null
    @Volatile private var cachedKeys: Keys? = null

    private fun openEncryptedPrefs(): SharedPreferences {
        cachedPrefs?.let { return it }
        return synchronized(prefsLock) {
            cachedPrefs?.let { return it }
            EncryptedSharedPreferences.create(
                app,
                "cloud_secrets",
                MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ).also { cachedPrefs = it }
        }
    }

    private val primaryKeys = KeystoreKeysPrefs(app)
    private val backupKeysFile = File(app.noBackupFilesDir, "api_keys.v1")
    private val keysStore = ResilientKeysStore(
        readPrimary = { primaryKeys.read() },
        writePrimary = { primaryKeys.write(it) },
        readBackup = { AtomicKeysFile.read(backupKeysFile) },
        writeBackup = { AtomicKeysFile.write(backupKeysFile, it) },
        readLegacy = {
            val raw = runCatching { read("keys") }.getOrDefault("")
            if (raw.isBlank()) null else runCatching { codec.decodeFromString<Keys>(raw) }.getOrNull()
        },
        writeLegacy = { keys ->
            runCatching { put("keys", codec.encodeToString(keys)) }
        },
    )

    fun read(key: String): String = synchronized(prefsLock) {
        openEncryptedPrefs().getString(key, null).orEmpty()
    }

    // Check the synchronous commit result before marking a drive active.
    @android.annotation.SuppressLint("UseKtx")
    fun put(key: String, value: String) = synchronized(prefsLock) {
        check(openEncryptedPrefs().edit().putString(key, value).commit())
        if (key == "accounts") cachedAccounts = null
    }

    fun accounts(): List<Account> {
        cachedAccounts?.let { return it }
        return synchronized(prefsLock) {
            cachedAccounts ?: codec.decodeFromString<List<Account>>(read("accounts").ifBlank { "[]" })
                .also { cachedAccounts = it }
        }
    }

    fun save(a: Account) = synchronized(prefsLock) {
        val updated = accounts().filterNot { it.key == a.key } + a
        put("accounts", codec.encodeToString(updated))
        cachedAccounts = updated
    }

    fun remove(id: String) = synchronized(prefsLock) {
        val updated = accounts().filterNot { it.key == id }
        put("accounts", codec.encodeToString(updated))
        cachedAccounts = updated
    }

    fun keys(): Keys {
        cachedKeys?.let { return it }
        return keysStore.load().also { cachedKeys = it }
    }

    fun saveKeys(keys: Keys) {
        keysStore.save(keys)
        cachedKeys = keys
    }

    companion object {
        @Volatile private var instance: Vault? = null

        /** 进程级单例，避免 ViewModel 与 WorkManager 并发初始化多个 EncryptedSharedPreferences 损坏密库。 */
        fun shared(context: Context): Vault = instance ?: synchronized(this) {
            instance ?: Vault(context.applicationContext).also { instance = it }
        }
    }
}
