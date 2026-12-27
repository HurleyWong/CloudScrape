package com.cloudscrape.app.data

import androidx.room.withTransaction
import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class SavedBatch(val batch: BatchEntity,val items: List<ChangeEntity>)

@Serializable
data class HistoryFile(
    val format: String, val version: Int, val revision: String, val drive: String,
    val savedAt: Long, val batches: List<SavedBatch>, val nodes: List<DocumentNode>,
    val removed: List<RemovedBatch>
) {
    companion object {
        fun parse(bytes: ByteArray): HistoryFile {
            require(bytes.size in 1..MAX_HISTORY_BYTES) { "备份为空或超过 8 MiB · Invalid backup size" }
            return runCatching { codec.decodeFromString<HistoryFile>(bytes.decodeToString()).also { it.validate() } }
                .getOrElse { error("备份格式不正确或版本过新 · Invalid backup") }
        }
    }
    fun validate() {
        require(format=="CloudScrape" && version==1 && revision.isNotBlank() && drive.isNotBlank())
        require(batches.distinctBy { it.batch.id }.size==batches.size)
        require(nodes.distinctBy { it.id }.size==nodes.size && nodes.distinctBy { it.document }.size==nodes.size)
        require(removed.all { it.drive==drive && it.id.isNotBlank() })
        for (n in nodes) {
            require(n.drive==drive && n.id.isNotBlank() && n.id!="root")
            if (drive.startsWith("ol-")) {
                val path=n.document.substringBefore('\n')
                require(path.startsWith("/$drive/") && path.removePrefix("/$drive/").split('/').all(::validSegment))
                require('\n' in n.document)
            }
        }
        for ((batch,items) in batches) {
            require(batch.id.isNotBlank() && batch.drive==drive && batch.time>0)
            require(items.distinctBy { it.identity }.size==items.size)
            for (row in items) {
                require(row.batch==batch.id && row.itemType in setOf("FILE","FOLDER"))
                require(row.status in setOf("DONE","UNDONE","PENDING","SKIPPED","FAILED","UNDO_FAILED","CREATED"))
                require(!row.folder || (!row.generated && row.oldParent==row.newParent))
                require(row.generated || (row.fileId.isNotEmpty() && row.fileId!="root" && validSegment(row.oldName)))
                require(validSegment(row.newName) && (row.path.isBlank() || row.path.split('/').all(::validSegment)))
            }
        }
    }
    fun encode(): ByteArray {
        validate()
        return codec.encodeToString(this).toByteArray().also {
            require(it.size<=MAX_HISTORY_BYTES) { "历史已超出 8 MiB · Backup too large" }
        }
    }
}

// Only the selected drive's journal and its referenced path mappings are portable.
// API keys, account fields, tokens, cache and preferences are never serialized.
class HistoryRepository(private val db: LibraryDatabase,val drive: String) {
    private val journal=db.dao()
    private val store=db.history()
    private val documents=db.documents()
    suspend fun state()=store.sync(drive) ?: SyncEntity(drive,pending=false)
    suspend fun mark() = db.withTransaction {
        val old=state()
        store.save(old.copy(pending=true,generation=old.generation+1))
    }
    suspend fun published(revision:String,generation:Long) = db.withTransaction {
        val current=state()
        store.save(current.copy(revision=revision,pending=current.generation!=generation))
    }
    suspend fun hasHistory()=store.batches(drive).isNotEmpty() || store.removed(drive).isNotEmpty()
    suspend fun delete(batch: BatchEntity) = db.withTransaction {
        require(batch.drive==drive && store.batch(batch.id)?.drive==drive)
        store.deleteItems(batch.id)
        store.deleteBatch(drive,batch.id)
        store.save(RemovedBatch(drive,batch.id,System.currentTimeMillis()))
        mark()
    }
    suspend fun snapshot() = db.withTransaction {
        val ids=mutableSetOf<String>()
        val batches=store.batches(drive).map { b ->
            ids+=b.root
            val rows=journal.entries(b.id).map {
                ids.addAll(listOf(it.fileId,it.oldParent,it.newParent))
                it.copy(itemId=it.identity,key=0)
            }
            SavedBatch(b,rows)
        }
        val nodes=mutableMapOf<String,DocumentNode>()
        if (drive.startsWith("ol-") || drive.startsWith("tree-") || drive.startsWith("dav-")) {
            val visited=mutableSetOf("","root")
            while (ids.isNotEmpty()) {
                val pending=ids.filter { visited.add(it) }
                ids.clear()
                for (part in pending.chunked(400)) for (node in store.nodes(drive,part)) {
                    nodes[node.id]=node
                    ids+=node.parent
                }
            }
        }
        HistoryFile("CloudScrape",1,UUID.randomUUID().toString(),drive,System.currentTimeMillis(),
            batches,nodes.values.toList(),store.removed(drive))
    }

    suspend fun merge(file: HistoryFile,cloud: Boolean): Int = db.withTransaction {
        file.validate()
        val rebound=file.drive!=drive
        // OpenList allocates a new mount UUID on every login. A user-confirmed restore
        // rebinds referenced paths. Direct AliPan IDs and SAF trees must match exactly.
        require(!rebound || (drive.startsWith("ol-") && file.drive.startsWith("ol-"))) {
            "备份属于其他网盘或目录 · Wrong drive"
        }
        val remap=mutableMapOf<String,String>()
        val incoming=file.nodes.map { n ->
            n.copy(drive=drive,document=if (rebound) "/$drive"+n.document.removePrefix("/${file.drive}") else n.document)
        }
        for (chunk in incoming.chunked(400)) {
            val known=documents.known(drive,chunk.map { it.document }).associateBy { it.document }
            for (n in chunk) remap[n.id]=known[n.document]?.id ?: n.id
        }
        fun id(old:String)=remap[old] ?: old
        for (chunk in incoming.chunked(400)) {
            val known=store.nodes(drive,chunk.map { id(it.id) }).map { it.id }.toSet()
            val missing=chunk.filter { id(it.id) !in known }.map { it.copy(id=id(it.id),parent=id(it.parent)) }
            if (missing.isNotEmpty()) documents.upsert(missing)
        }
        // Deletion markers prevent a stale snapshot resurrecting a removed batch.
        // A manually selected JSON never deletes existing local history.
        if (cloud) for (gone in file.removed) {
            val local=store.batch(gone.id)
            if (local!=null && (local.drive!=drive || local.updated>gone.time)) continue
            if (local!=null) {
                store.deleteItems(gone.id)
                store.deleteBatch(drive,gone.id)
            }
            store.save(gone.copy(drive=drive))
        }
        val removed=store.removed(drive).map { it.id }.toSet()
        var count=0
        for ((batch,items) in file.batches) {
            if (batch.id in removed) continue
            val local=store.batch(batch.id)
            val migrating=local!=null && local.drive!=drive
            require(!migrating || (rebound && local?.drive==file.drive && local.time==batch.time)) {
                "历史批次属于其他网盘 · Batch belongs to another drive"
            }
            val old=journal.entries(batch.id).associateBy { it.identity }
            val newer=local==null || batch.updated>local.updated
            val base=if (newer) batch else checkNotNull(local)
            val changed=newer || migrating || items.any { it.identity !in old }
            if (!changed) continue
            for (item in items) {
                val existing=old[item.identity]
                if (existing!=null && !newer && !migrating) continue
                val row=if (existing!=null && !newer) existing else item
                val mapped=row.copy(key=existing?.key ?: 0,itemId=row.identity,fileId=id(row.fileId),
                    oldParent=id(row.oldParent),newParent=id(row.newParent))
                if (existing==null) journal.record(mapped) else journal.update(mapped)
            }
            journal.save(base.copy(drive=drive,root=id(base.root)))
            count++
        }
        val state=state()
        val versions=file.batches.associate { it.batch.id to it.batch.updated }
        val deletions=file.removed.map { it.id }.toSet()
        store.save(state.copy(revision=if (cloud) file.revision else state.revision,
            generation=state.generation+1,pending=state.pending || !cloud || rebound ||
                store.batches(drive).any { local -> (versions[local.id] ?: -1L)<local.updated } ||
                store.removed(drive).any { it.id !in deletions }))
        count
    }
}

// Publish a verified temporary file first. The last readable snapshot remains
// available even if the application exits between the two renames.
class CloudJournal(private val cloud: CloudDrive) {
    companion object {
        const val DIRECTORY="CloudScrapeBackup"
        const val CURRENT="history_backup.json"
        const val PREVIOUS="history_previous.json"
    }
    private suspend fun folder(create: Boolean): String? {
        val files=cloud.children("root").filter { it.name.equals(DIRECTORY,true) }
        if (files.isEmpty()) return if (create) cloud.createFolder("root",DIRECTORY) else null
        check(files.size==1 && files.single().folder) { "备份目录冲突 · Backup folder conflict" }
        return files.single().id
    }
    private fun List<CloudFile>.findFile(name:String): CloudFile? {
        val hits=filter { it.name.equals(name,true) }
        check(hits.size<=1 && hits.none { it.folder }) { "备份文件名冲突 · Backup name conflict" }
        return hits.firstOrNull()
    }
    private suspend fun read(f:CloudFile): HistoryFile {
        require(f.size in 1..MAX_HISTORY_BYTES.toLong()) { "备份过大或为空 · Invalid backup size" }
        return HistoryFile.parse(cloud.download(f.id))
    }
    suspend fun discover(): HistoryFile? {
        val parent=folder(false) ?: return null
        val files=cloud.children(parent)
        return (files.findFile(CURRENT) ?: files.findFile(PREVIOUS))?.let { read(it) }
    }
    suspend fun publish(file:HistoryFile, expected:String) {
        val bytes=file.encode()
        val parent=checkNotNull(folder(true))
        val temp="history_upload_${UUID.randomUUID()}.json"
        val tmp=cloud.upload(parent,temp,bytes)
        var rotated: CloudFile?=null
        try {
            check(cloud.download(tmp).contentEquals(bytes)) { "上传校验失败 · Backup verification failed" }
            val files=cloud.children(parent)
            val current=files.findFile(CURRENT)
            val previous=files.findFile(PREVIOUS)
            val latest=current ?: previous
            if (latest!=null) check(read(latest).revision==expected) { "云端备份已变化，请先恢复 · Remote backup changed" }
            if (current!=null) {
                if (previous!=null) {
                    val saved=read(previous)
                    check(saved.drive==file.drive || saved.drive.startsWith("ol-") && file.drive.startsWith("ol-"))
                    cloud.trash(previous.id)
                }
                cloud.rename(current.id,PREVIOUS)
                rotated=current
            }
            cloud.rename(tmp,CURRENT)
            check(cloud.get(tmp).name==CURRENT)
        } catch (e:Exception) {
            // Compensate only our own temporary upload. A lost response after
            // promotion must never cause the new current backup to be trashed.
            withContext(NonCancellable) {
                runCatching {
                    if (rotated!=null && cloud.children(parent).findFile(CURRENT)==null) cloud.rename(rotated.id,CURRENT)
                }
                runCatching {
                    val candidate=cloud.get(tmp)
                    if (candidate.parent==parent && candidate.name==temp && !candidate.folder) cloud.trash(tmp)
                }
            }
            throw e
        }
    }
}
