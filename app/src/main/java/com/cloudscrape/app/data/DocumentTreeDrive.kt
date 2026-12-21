package com.cloudscrape.app.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import androidx.core.net.toUri
import android.provider.DocumentsContract as Dc
import android.provider.DocumentsContract.Document as Doc
import androidx.room.*
import com.cloudscrape.app.domain.CloudFile
import com.cloudscrape.app.domain.CloudStorageProvider
import com.cloudscrape.app.domain.Profile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

// Some providers change their document ID on move or rename. Stable IDs keep the
// journal usable across those changes and across application restarts.
@kotlinx.serialization.Serializable
@Entity(primaryKeys=["drive","id"], indices=[Index(value=["drive","document"],unique=true)])
data class DocumentNode(val drive: String, val id: String, val parent: String, val document: String)

@Dao
interface DocumentDao {
    @Query("SELECT * FROM DocumentNode WHERE drive=:drive AND id=:id")
    suspend fun find(drive: String, id: String): DocumentNode?
    @Query("SELECT * FROM DocumentNode WHERE drive=:drive AND document IN (:raw)")
    suspend fun known(drive: String,raw: List<String>): List<DocumentNode>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun remap(node: DocumentNode)
    @Upsert suspend fun upsert(items: List<DocumentNode>)
    @Query("UPDATE OR REPLACE DocumentNode SET document=:prefix || substr(document,length(:old)+1) WHERE drive=:drive AND substr(document,1,length(:old)+1)=:old || '/'")
    suspend fun rewrite(drive: String,old: String,prefix: String)
    @Query("DELETE FROM DocumentNode WHERE drive=:drive AND (id=:id OR substr(document,1,length(:path)+1)=:path || '/')")
    suspend fun evict(drive: String,id: String,path: String)
    @Transaction suspend fun relocate(row: DocumentNode,old: String,prefix: String) {
        remap(row)
        rewrite(row.drive,old,prefix)
    }
}

class DocumentTreeDrive(
    private val resolver: ContentResolver, private val account: Account, private val nodes: DocumentDao,
    private val interval: () -> Int
) : CloudStorageProvider {
    private val tree = account.treeUri.toUri()
    private val drive = account.key
    private val root = Dc.getTreeDocumentId(tree)
    private val fields = arrayOf(Doc.COLUMN_DOCUMENT_ID,Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_MIME_TYPE,Doc.COLUMN_SIZE,Doc.COLUMN_FLAGS,Doc.COLUMN_LAST_MODIFIED)
    private data class Entry(val raw: String,val name: String,val type: String,val size: Long,val flags: Int,val modified: Long?) {
        fun file(id: String,parent: String) = CloudFile(id,parent,name,type==Doc.MIME_TYPE_DIR,size,updatedAt=modified)
    }
    private fun Cursor.entry() = Entry(getString(0),getString(1),getString(2),getLong(3),getInt(4),
        getColumnIndex(Doc.COLUMN_LAST_MODIFIED).takeIf { it >= 0 && !isNull(it) }
            ?.let { getLong(it) }?.takeIf { it > 0 })
    private fun uri(raw: String) = Dc.buildDocumentUriUsingTree(tree,raw)
    private suspend fun node(id: String) = if (id=="root") DocumentNode(drive,id,"",root)
        else checkNotNull(nodes.find(drive,id)) { "目录索引失效，请重新扫描 · Rescan this folder" }
    private fun metadata(raw: String): Entry = resolver.query(uri(raw),fields,null,null,null)?.use {
        check(it.moveToFirst()) { "文件不存在 · File unavailable" }
        it.entry()
    } ?: error("文件不可用 · Cannot access document")

    override suspend fun profile(): Profile = withContext(Dispatchers.IO) {
        check(resolver.persistedUriPermissions.any { it.uri==tree && it.isReadPermission && it.isWritePermission }) {
            "请重新授权此文件夹 · Grant folder access again"
        }
        val dir = metadata(root)
        check(dir.type == Doc.MIME_TYPE_DIR)
        Profile(drive,dir.name)
    }

    private suspend fun childrenRaw(parent: String): Cursor {
        val target = Dc.buildChildDocumentsUriUsingTree(tree,node(parent).document)
        repeat(24) {
            val cursor = checkNotNull(resolver.query(target,fields,null,null,null)) { "无法读取目录 · Cannot list folder" }
            if (!cursor.extras.getBoolean(Dc.EXTRA_LOADING,false)) {
                if (cursor.extras.getString(Dc.EXTRA_ERROR) != null) {
                    cursor.close()
                    error("目录读取失败 · Folder unavailable")
                }
                return cursor
            }
            cursor.close()
            delay(500)
        }
        error("目录加载超时，请刷新 · Reload folder")
    }
    override fun pages(parent: String) = flow {
        childrenRaw(parent).use { cursor ->
            while (!cursor.isLast && cursor.count>0) {
                val chunk = buildList { while (size<100 && cursor.moveToNext()) add(cursor.entry()) }
                if (chunk.isEmpty()) break
                val previous = nodes.known(drive,chunk.map { it.raw }).associateBy { it.document }
                val mapped = chunk.map {
                    val old = previous[it.raw]
                    old?.copy(parent=parent) ?: DocumentNode(drive,UUID.randomUUID().toString(),parent,it.raw)
                }
                val changed = mapped.filter { previous[it.document] != it }
                if (changed.isNotEmpty()) nodes.upsert(changed)
                emit(chunk.zip(mapped) { entry,n -> entry.file(n.id,parent) })
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun get(id: String): CloudFile = withContext(Dispatchers.IO) {
        val n = node(id)
        // Verify actual membership before using a saved parent in a rollback.
        childrenRaw(n.parent).use {
            while (it.moveToNext()) if (it.getString(0)==n.document) return@withContext it.entry().file(id,n.parent)
        }
        error("原位置找不到此文件 · File moved externally")
    }
    private suspend fun remember(result: Uri?, parent: String,id: String=UUID.randomUUID().toString()): String {
        val raw = Dc.getDocumentId(checkNotNull(result) { "文件服务拒绝操作 · Provider refused operation" })
        withContext(NonCancellable) { nodes.upsert(listOf(DocumentNode(drive,id,parent,raw))) }
        return id
    }
    private suspend fun available(parent: String,name: String,except: String?=null) {
        childrenRaw(parent).use {
            while (it.moveToNext()) if (it.getString(0)!=except && it.getString(1).equals(name,true))
                error("目标名称已存在 · Name conflict")
        }
    }
    private suspend fun <T> write(block:suspend ()->T) = withContext(Dispatchers.IO) {
        delay(interval().toLong().coerceIn(300,2000))
        block()
    }
    override suspend fun rename(id:String,name:String,ignore:Boolean) = write {
        val n = node(id)
        check(metadata(n.document).flags and Doc.FLAG_SUPPORTS_RENAME != 0) { "文件服务不支持重命名 · Cannot rename" }
        available(n.parent,name,n.document)
        val changed=checkNotNull(Dc.renameDocument(resolver,uri(n.document),name))
        val raw=Dc.getDocumentId(changed)
        withContext(NonCancellable) {
            nodes.relocate(n.copy(document=raw),n.document,raw)
        }
        Unit
    }
    override suspend fun move(id:String,parent:String,ignore:Boolean) = write {
        val n = node(id)
        val info = metadata(n.document)
        check(info.flags and Doc.FLAG_SUPPORTS_MOVE != 0) { "文件服务不支持移动 · Cannot move" }
        available(parent,info.name)
        val result = Dc.moveDocument(resolver,uri(n.document),uri(node(n.parent).document),uri(node(parent).document))
        remember(result,parent,id)
        Unit
    }
    private suspend fun create(parent:String,name:String,mime:String):String {
        val raw = node(parent).document
        check(metadata(raw).flags and Doc.FLAG_DIR_SUPPORTS_CREATE != 0) { "文件服务不支持新建 · Cannot create" }
        available(parent,name)
        val doc = Dc.createDocument(resolver,uri(raw),mime,name)
        val id = remember(doc,parent)
        check(metadata(node(id).document).name==name) { "服务返回了不同的名称 · Provider changed name" }
        return id
    }
    override suspend fun createFolder(parent:String,name:String) = write { create(parent,name,Doc.MIME_TYPE_DIR) }
    override suspend fun upload(parent:String,name:String,bytes:ByteArray) = write {
        val id = create(parent,name,if (name.endsWith(".jpg")) "image/jpeg" else "application/octet-stream")
        checkNotNull(resolver.openOutputStream(uri(node(id).document),"w")).use { it.write(bytes) }
        id
    }
}
