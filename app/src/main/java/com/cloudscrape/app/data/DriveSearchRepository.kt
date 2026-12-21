package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class SearchHit(val file: CloudFile, val parents: List<CloudFile>) {
    val path get() = parents.joinToString("/") { it.name.trim('/') }.ifBlank { "/" }
}

/** A result always carries real parent ids. Names alone cannot identify a cloud file. */
class DriveSearchRepository(private val cloud: CloudStorageProvider) {
    fun find(keyword: String, crumbs: List<CloudFile>, hereOnly: Boolean): Flow<List<SearchHit>> = flow {
        val term = keyword.trim()
        if (term.isEmpty()) return@flow
        val seen = hashSetOf<String>()
        val root = listOf(CloudFile("root","","/",true))
        if (cloud is AliyunDriveClient) {
            val known = mutableMapOf("root" to root)
            if (hereOnly) known[crumbs.last().id] = crumbs
            suspend fun lineage(id: String): List<CloudFile> {
                known[id]?.let { return it }
                val missing = mutableListOf<CloudFile>()
                val visited = hashSetOf<String>()
                var parent = id
                while (parent !in known) {
                    check(parent.isNotBlank() && visited.add(parent)) { "路径无效，请刷新 · Invalid path" }
                    val folder = cloud.get(parent)
                    check(folder.folder && folder.id == parent)
                    missing += folder
                    parent = folder.parent
                }
                var path = known.getValue(parent)
                for (folder in missing.asReversed()) {
                    path = path + folder
                    known[folder.id] = path
                }
                return path
            }
            cloud.searchFiles(term,if (hereOnly) crumbs.last().id else null).collect { page ->
                for (group in page.chunked(8)) {
                    val hits = group.filter { it.id != "root" && seen.add(it.id) }.map { SearchHit(it,lineage(it.parent)) }
                    if (hits.isNotEmpty()) emit(hits)
                }
            }
        } else {
            // Unindexed mounts and SAF: stream real directory pages. No filename index
            // or account configuration is changed to enable search.
            val pending = ArrayDeque<List<CloudFile>>()
            pending.add(if (hereOnly) crumbs else root)
            seen.add(pending.first().last().id)
            while (pending.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val path = pending.removeFirst()
                cloud.pages(path.last().id).collect { page ->
                    val hits = mutableListOf<SearchHit>()
                    for (file in page) {
                        if (!seen.add(file.id)) continue
                        if (file.name.contains(term,ignoreCase=true)) hits += SearchHit(file,path)
                        if (file.folder && !hereOnly) pending.add(path+file)
                    }
                    if (hits.isNotEmpty()) emit(hits)
                }
            }
        }
    }.flowOn(Dispatchers.IO).buffer(0)
}
