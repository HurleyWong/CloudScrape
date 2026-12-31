@file:Suppress("DEPRECATION")
package com.cloudscrape.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import kotlinx.serialization.json.jsonObject
import java.io.File

internal data class LegacyStorageToken(
    val refreshToken: String,
    val accessToken: String = "",
    val driveType: String = "",
)

internal fun parseOpenListStorageAddition(raw: String): LegacyStorageToken? = runCatching {
    val obj = codec.parseToJsonElement(raw).jsonObject
    val refresh = obj.str("refresh_token").trim()
    if (refresh.isBlank()) return null
    LegacyStorageToken(
        refreshToken = refresh,
        accessToken = obj.str("AccessToken").trim(),
        driveType = obj.str("drive_type").trim(),
    )
}.getOrNull()

/**
 * 升级无感迁移器：将旧版内置 OpenList 进程落盘在 `noBackupFilesDir/op/data.sealed` 中的
 * 阿里云盘 `refresh_token` 自动导入本地加密密库，使老用户升级后无需重新授权并彻底释放旧引擎残留文件。
 */
internal object LegacyOpenListMigrator {
    private val lock = Any()

    fun migrateIfNeeded(context: Context, vault: Vault) {
        val accounts = vault.accounts()
        val legacy = accounts.filter { it.isLegacyOpenList }
        val opDir = File(context.noBackupFilesDir, "op")
        if (legacy.isEmpty()) {
            if (opDir.exists()) runCatching { opDir.deleteRecursively() }
            return
        }
        synchronized(lock) {
            val current = vault.accounts()
            val pending = current.filter { it.isLegacyOpenList }
            if (pending.isEmpty()) return
            val extracted = extractFromEngineDir(context, opDir)
            var allResolved = true
            for (acc in pending) {
                val token = extracted.byId[acc.mountId] ?: extracted.byMountPath["/${acc.key}"]
                if (token != null) {
                    val migrated = acc.copy(
                        client = AliyunDriveClient.OPENLIST_RELAY,
                        refresh = token.refreshToken,
                        access = token.accessToken,
                        until = jwtExpiryMillis(token.accessToken),
                        driveType = acc.driveType.ifBlank { token.driveType.ifBlank { "resource" } },
                        mountId = 0,
                    )
                    vault.save(migrated)
                } else {
                    allResolved = false
                    // 旧引擎文件已不可读时标记过期，提示用户一键重新授权，不再依赖已移除的本地进程。
                    vault.save(acc.copy(client = AliyunDriveClient.OPENLIST_RELAY, mountId = 0, expired = true))
                }
            }
            if (allResolved || !opDir.exists() || vault.accounts().none { it.isLegacyOpenList }) {
                runCatching { opDir.deleteRecursively() }
            }
        }
    }

    private data class ExtractedStorages(
        val byId: Map<Int, LegacyStorageToken>,
        val byMountPath: Map<String, LegacyStorageToken>,
    )

    private fun extractFromEngineDir(context: Context, opDir: File): ExtractedStorages {
        val byId = hashMapOf<Int, LegacyStorageToken>()
        val byMountPath = hashMapOf<String, LegacyStorageToken>()
        if (!opDir.isDirectory) return ExtractedStorages(byId, byMountPath)

        val plainDb = File(opDir, "data.db")
        val sealedDb = File(opDir, "data.sealed")
        var tempDb: File? = null
        val readableDb: File = when {
            plainDb.isFile -> plainDb
            sealedDb.isFile -> {
                val tmp = File(opDir, "migrate.tmp.db")
                val ok = runCatching {
                    val encrypted = EncryptedFile.Builder(
                        context,
                        sealedDb,
                        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                        EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
                    ).build()
                    encrypted.openFileInput().use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    }
                    true
                }.getOrDefault(false)
                if (!ok) {
                    tmp.delete()
                    return ExtractedStorages(byId, byMountPath)
                }
                tempDb = tmp
                tmp
            }
            else -> return ExtractedStorages(byId, byMountPath)
        }

        try {
            SQLiteDatabase.openDatabase(readableDb.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery(
                    "SELECT id, mount_path, addition FROM x_storages WHERE driver = 'AliyundriveOpen'",
                    null
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(0)
                        val mountPath = cursor.getString(1).orEmpty()
                        val addition = cursor.getString(2).orEmpty()
                        val parsed = parseOpenListStorageAddition(addition) ?: continue
                        byId[id] = parsed
                        if (mountPath.isNotBlank()) byMountPath[mountPath] = parsed
                    }
                }
            }
        } catch (_: Exception) {
            // 忽略损坏或格式不匹配的旧库，交由上层标记过期并引导重新授权。
        } finally {
            tempDb?.delete()
        }
        return ExtractedStorages(byId, byMountPath)
    }
}
