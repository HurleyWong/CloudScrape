package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.serialization.Serializable
import java.util.UUID

data class Progress(val count: Int, val total: Int, val ok: Int, val skipped: Int, val failed: Int)
@Serializable private data class Extra(val show: Show, val episode: Episode?, val kind: String = "FILE")

// One runner per confirmed operation. Persist intent before the first mutation of each file.
// Track the two intermediate states too, so interrupted move + rename can be resumed or reversed.
class BatchRunner(private val dao: LibraryDao, private val cloud: CloudStorageProvider,
    private val catalog: Catalog, private val drive: String, private val progress: (Progress) -> Unit) {
    private val dirs = mutableMapOf<String,MutableMap<String,CloudFile>>()
    // Expose the post-write details already verified by apply(), without a second network read.
    internal fun verifiedRename(file: CloudFile, name: String): CloudFile? =
        dirs[file.parent]?.get(file.id)?.takeIf { it.name == name }

    private var stats = Progress(0,0,0,0,0)
    private suspend fun directory(id: String) = dirs.getOrPut(id) { cloud.children(id).associateBy { it.id }.toMutableMap() }
    private suspend fun destination(root: String, folders: List<String>): String {
        var parent = root
        for (name in folders) {
            val map = directory(parent)
            val existing = map.values.filter { it.name.equals(name,true) }
            require(existing.size <= 1 && existing.all { it.folder }) { "Folder conflict" }
            parent = existing.firstOrNull()?.id ?: cloud.createFolder(parent,name).also {
                map[it] = CloudFile(it,parent,name,true)
            }
        }
        return parent
    }
    private suspend fun occupied(parent: String, name: String, id: String) =
        directory(parent).values.any { it.id != id && it.name.equals(name,true) }

    private suspend fun apply(row: ChangeEntity, reverse: Boolean = false, ignore: Boolean = false, fresh: Boolean = false) {
        val target = if (reverse) row.oldParent else row.newParent
        val name = if (reverse) row.oldName else row.newName
        val file = cloud.get(row.fileId)
        if (!reverse && row.status == "PENDING" && fresh) {
            check(file.name == row.oldName && file.parent == row.oldParent) { "Source changed since preview" }
        }
        require(file.folder==row.folder && file.id!="root" && file.id == row.fileId && file.name in listOf(row.oldName,row.newName) &&
            file.parent in listOf(row.oldParent,row.newParent)) { "File changed outside this batch" }
        require(row.itemType in setOf("FILE","FOLDER") && (!row.folder || row.oldParent==row.newParent)) { "Invalid history type" }
        require(validSegment(name) && target.isNotBlank()) { "Invalid history target" }
        if (reverse && row.status == "DONE")
            check(file.name == row.newName && file.parent == row.newParent) { "File has newer changes" }
        if (file.name == name && file.parent == target) return
        if (!ignore) check(!occupied(target,name,file.id)) { "Name conflict" }
        val move = file.parent != target
        val rename = file.name != name
        // If the original name is taken in the destination, rename in place before moving.
        val renameFirst = move && rename && occupied(target,file.name,file.id)
        if (renameFirst) {
            check(!occupied(file.parent,name,file.id)) { "Intermediate name conflict" }
            cloud.rename(file.id,name)
        }
        if (move) cloud.move(file.id,target,ignore && !rename)
        if (rename && !renameFirst) cloud.rename(file.id,name,ignore)
        val actual = cloud.get(file.id)
        check(actual.parent == target && actual.name == name) { "Cloud verification failed" }
        dirs[file.parent]?.remove(file.id)
        dirs[target]?.set(file.id,actual)
    }
    private fun xml(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
    private fun nfoBytes(extra: Extra): ByteArray {
        val show = extra.show
        val ep = extra.episode
        val genres = show.genres.joinToString("") { "<genre>${xml(it)}</genre>" }
        val rating = if (show.rating > 0) "<rating>${"%.1f".format(java.util.Locale.US, show.rating)}</rating>" else ""
        val premiered = if (show.releaseDate.isNotBlank()) "<premiered>${xml(show.releaseDate)}</premiered>" else ""
        val tagline = if (show.tagline.isNotBlank()) "<tagline>${xml(show.tagline)}</tagline>" else ""
        val original = if (show.original.isNotBlank()) "<originaltitle>${xml(show.original)}</originaltitle>" else ""
        val xmlDoc = when {
            extra.kind == "TVSHOW_NFO" -> buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                append("<tvshow>")
                append("<title>${xml(show.title)}</title>")
                append(original)
                append("<year>${show.year ?: ""}</year>")
                append(premiered).append(rating).append(tagline)
                append("<plot>${xml(show.overview)}</plot>")
                append(genres)
                append("<tmdbid>${show.id}</tmdbid>")
                append("<uniqueid type=\"tmdb\" default=\"true\">${show.id}</uniqueid>")
                append("</tvshow>")
            }
            ep != null -> buildString {
                val epPlot = ep.overview.ifBlank { show.overview }
                val epRating = if (ep.rating > 0) "<rating>${"%.1f".format(java.util.Locale.US, ep.rating)}</rating>" else ""
                val aired = if (ep.airDate.isNotBlank()) "<aired>${xml(ep.airDate)}</aired>" else ""
                append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                append("<episodedetails>")
                append("<title>${xml(ep.title.ifBlank { show.title })}</title>")
                append("<showtitle>${xml(show.title)}</showtitle>")
                append("<season>${ep.season}</season>")
                append("<episode>${ep.number}</episode>")
                append(aired).append(epRating)
                append("<plot>${xml(epPlot)}</plot>")
                append("<uniqueid type=\"tmdb\">${show.id}</uniqueid>")
                append("</episodedetails>")
            }
            else -> buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                append("<movie>")
                append("<title>${xml(show.title)}</title>")
                append(original)
                append("<year>${show.year ?: ""}</year>")
                append(premiered).append(rating).append(tagline)
                append("<plot>${xml(show.overview)}</plot>")
                append(genres)
                append("<tmdbid>${show.id}</tmdbid>")
                append("<uniqueid type=\"tmdb\" default=\"true\">${show.id}</uniqueid>")
                append("</movie>")
            }
        }
        return xmlDoc.toByteArray()
    }
    private suspend fun upload(row: ChangeEntity): String {
        check(!occupied(row.newParent,row.newName,"")) { "Asset already exists" }
        val extra = codec.decodeFromString<Extra>(row.oldName)
        val show = extra.show
        val bytes = when {
            row.newName.endsWith(".nfo") -> nfoBytes(extra)
            extra.kind == "FANART" -> catalog.backdrop(show)
            else -> catalog.poster(show)
        }
        return cloud.upload(row.newParent,row.newName,bytes).also { dirs[row.newParent]?.set(it,CloudFile(it,row.newParent,row.newName)) }
    }
    private suspend fun runOne(intent: ChangeEntity, reverse: Boolean = false, ignore: Boolean = false): Boolean {
        val row = if (intent.key == 0L) intent.copy(key=dao.record(intent)) else intent
        val final = when {
            row.status == "SKIPPED" -> row
            else -> attempt {
                if (row.generated) row.copy(fileId=upload(row),status="CREATED",error="")
                else {
                    apply(row,reverse,ignore,fresh=intent.key == 0L)
                    row.copy(status=if (reverse) "UNDONE" else "DONE",error="")
                }
            }.getOrElse {
                dirs.clear()
                row.copy(status=if (reverse) "UNDO_FAILED" else "FAILED",error=it.reason())
            }
        }
        dao.update(final)
        stats = when (final.status) {
            "SKIPPED" -> stats.copy(skipped=stats.skipped+1)
            "FAILED","UNDO_FAILED" -> stats.copy(failed=stats.failed+1)
            else -> stats.copy(ok=stats.ok+1)
        }.let { it.copy(count=it.count+1) }
        progress(stats)
        return final.status in listOf("DONE","CREATED","UNDONE") || final.error == "Unchanged"
    }
    private fun extras(p: Plan,r: Rules): List<String> = buildList {
        if (r.nfo && p.src.links.none { it.file.ext == "nfo" }) add(".nfo")
        if (r.poster) add("-poster.jpg")
    }
    private suspend fun finish(b: BatchEntity): BatchEntity {
        val rows = dao.entries(b.id)
        val failures = rows.count { it.status in listOf("FAILED","UNDO_FAILED","PENDING") }
        val active = rows.count { it.status == "DONE" }
        val undone = rows.count { it.status == "UNDONE" }
        val status = when {
            failures > 0 -> "PARTIAL"
            undone > 0 && active == 0 -> "UNDONE"
            else -> "DONE"
        }
        return b.copy(status=status,updated=maxOf(System.currentTimeMillis(),b.updated+1),changed=active+undone+rows.count { it.status == "CREATED" },
            skipped=rows.count { it.status == "SKIPPED" },failed=failures).also { dao.save(it) }
    }
    internal suspend fun interrupted(batch: BatchEntity): BatchEntity {
        require(batch.drive == drive)
        val partial = finish(batch).copy(status = "PARTIAL")
        dao.save(partial)
        return partial
    }

    suspend fun manual(file: CloudFile, name: String, path: String): BatchEntity {
        SafeName.confirm(file,name)
        val batch=BatchEntity(UUID.randomUUID().toString(),drive,System.currentTimeMillis(),path,root=file.parent)
        dao.save(batch)
        stats=Progress(0,1,0,0,0)
        progress(stats)
        runOne(ChangeEntity(batch=batch.id,fileId=file.id,oldParent=file.parent,newParent=file.parent,
            oldName=file.name,newName=name,itemType=if (file.folder) "FOLDER" else "FILE"))
        return finish(batch)
    }

    suspend fun execute(root: String, path: String, plans: List<Plan>, r: Rules,
        folders: List<FolderPlan> = emptyList(), batchId: String = UUID.randomUUID().toString()): BatchEntity {
        val changes=folders.distinctBy { it.file.id }.sortedByDescending { it.depth }
        require((plans.isNotEmpty() || changes.isNotEmpty()) && plans.all { it.ready })
        require(changes.all { it.ready && it.file.folder })
        val staying=changes.flatMap { it.sources }.toSet()
        val emittedFolderAssets = mutableSetOf<Pair<String, String>>()
        val b = BatchEntity(batchId,drive,System.currentTimeMillis(),path,root=root)
        dao.save(b)
        stats = Progress(0,changes.size + plans.sumOf { 1 + (if (r.sync) it.src.links.size else 0) + extras(it,r).size },0,0,0)
        progress(stats)
        for (p in plans) {
            val f = p.src.file
            val links = if (r.sync) p.src.links else emptyList()
            val files = listOf(f) + links.map { it.file }
            val folder = if (p.id in staying) "" else p.folders.joinToString("/")
            val dest = attempt { if (r.archive && p.id !in staying) destination(root,p.folders) else f.parent }
            val parent = dest.getOrDefault("")
            var stem = p.target.substringBeforeLast('.')
            val suffixes = listOf("."+f.ext) + links.map { it.suffix }
            var skip = false
            val check = attempt {
                dest.getOrThrow()
                var i = 1
                while (r.conflict != Conflict.IGNORE && files.indices.any { occupied(parent,stem+suffixes[it],files[it].id) }) {
                    if (r.conflict == Conflict.SKIP) { skip = true; break }
                    stem = p.target.substringBeforeLast('.') + " (${++i})"
                }
            }
            var primary = true
            files.forEachIndexed { i,file ->
                val name = stem + suffixes[i]
                val row = ChangeEntity(batch=b.id,fileId=file.id,oldParent=file.parent,oldName=file.name,
                    newParent=parent,newName=name,path=folder)
                val result = when {
                    check.isFailure -> {
                        val failed = row.copy(status="FAILED",error=check.exceptionOrNull()!!.reason())
                        dao.record(failed)
                        stats = stats.copy(count=stats.count+1,failed=stats.failed+1)
                        progress(stats)
                        false
                    }
                    skip || !primary -> runOne(row.copy(status="SKIPPED",error=if (skip) "Conflict" else "Video failed"))
                    name == file.name && parent == file.parent -> runOne(row.copy(status="SKIPPED",error="Unchanged"))
                    else -> runOne(row,ignore=r.conflict == Conflict.IGNORE)
                }
                if (i == 0) primary = result
            }
            val show = p.show!!
            for (suffix in extras(p,r)) {
                val row = ChangeEntity(batch=b.id,fileId="",oldParent="",oldName=codec.encodeToString(Extra(show,p.episode)),
                    newParent=parent,newName=stem+suffix,path=folder,generated=true)
                runOne(if (primary) row else row.copy(status="SKIPPED",error="Video skipped"))
            }
            if (primary && (r.tvshowNfo || r.fanart || r.folderCover)) {
                val useShowRoot = show.tv && r.archive && p.id !in staying && p.folders.size >= 2
                val assetParent = if (useShowRoot) attempt { destination(root, p.folders.take(1)) }.getOrDefault(parent) else parent
                val assetPath = if (useShowRoot) p.folders.first() else folder
                val folderAssets = buildList {
                    if (r.tvshowNfo && show.tv) add(Triple("tvshow.nfo", "TVSHOW_NFO", true))
                    if (r.fanart && show.backdrop.isNotBlank()) add(Triple("fanart.jpg", "FANART", true))
                    if (r.folderCover && show.poster.isNotBlank()) add(Triple("folder.jpg", "FOLDER_COVER", true))
                }.filter { (fileName, _, _) -> emittedFolderAssets.add(assetParent to fileName) }
                if (folderAssets.isNotEmpty()) {
                    stats = stats.copy(total = stats.total + folderAssets.size)
                    progress(stats)
                    for ((fileName, kind, _) in folderAssets) {
                        val exists = attempt { occupied(assetParent, fileName, "") }.getOrDefault(false)
                        val row = ChangeEntity(batch=b.id,fileId="",oldParent="",
                            oldName=codec.encodeToString(Extra(show, null, kind)),
                            newParent=assetParent,newName=fileName,path=assetPath,generated=true)
                        runOne(if (exists) row.copy(status="SKIPPED", error="Already exists") else row)
                    }
                }
            }
        }
        val siblingsByParent = changes.map { it.file.parent }.distinct().associateWith { parent ->
            attempt { directory(parent).values.toList() }.getOrDefault(emptyList())
        }
        val orderedChanges = FolderPlanner.prepareExecution(changes, siblingsByParent, ignoreConflicts = r.conflict == Conflict.IGNORE)
        for (change in orderedChanges) {
            val f = change.file
            val row = ChangeEntity(batch=b.id,fileId=f.id,oldParent=f.parent,newParent=f.parent,
                oldName=f.name,newName=change.target,itemType="FOLDER")
            if (change.target == f.name) runOne(row.copy(status="SKIPPED",error="Unchanged"))
            else runOne(row, ignore = r.conflict == Conflict.IGNORE)
        }
        return finish(b)
    }
    suspend fun restoreOrRetry(batch: BatchEntity, retryKey: Long? = null): BatchEntity {
        require(batch.drive == drive) { "Switch to the original drive" }
        val entries = dao.entries(batch.id).asReversed().filter {
            if (retryKey != null) it.key == retryKey && it.status in listOf("FAILED","PENDING","UNDO_FAILED")
            else !it.generated && it.status in listOf("DONE","PENDING","UNDO_FAILED","FAILED")
        }
        stats = Progress(0,entries.size,0,0,0)
        progress(stats)
        for (row in entries) {
            val undo = retryKey == null || row.status == "UNDO_FAILED"
            if (!undo && row.newParent.isBlank()) {
                val dest = attempt { destination(batch.root,row.path.split('/').filter(String::isNotBlank)) }
                if (dest.isFailure) {
                    dao.update(row.copy(error=dest.exceptionOrNull()!!.reason()))
                    stats = stats.copy(count=stats.count+1,failed=stats.failed+1)
                    progress(stats)
                    continue
                }
                val resolved = row.copy(newParent=dest.getOrThrow())
                dao.update(resolved)
                runOne(resolved)
            } else runOne(row,reverse=undo)
        }
        return finish(batch)
    }
}
