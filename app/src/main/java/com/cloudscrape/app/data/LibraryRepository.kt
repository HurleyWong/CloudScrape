package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow

private val SEASON_FOLDER_REGEX = Regex("""(?i)^(Season\s*|S)\d{1,2}$|^第.+季$""")

class LibraryRepository(private val dao: LibraryDao, private val provider: CloudStorageProvider,
    private val drive: String, private val catalog: Catalog, private val ai: AiNameResolver?) {

    fun scan(parent: CloudFile, selected: List<CloudFile>, rules: Rules, crumbs: List<CloudFile> = listOf(parent),
        discovered: (Int) -> Unit = {}) = flow {
        val matching = MatchUseCase(catalog)
        val dirs = ArrayDeque<CloudFile>()
        dirs.addAll(selected.filter { it.folder })
        if (selected.any { it.video }) dirs.addFirst(parent)
        val seen = hashSetOf<String>()
        val paths = mutableMapOf(parent.id to crumbs)
        selected.filter { it.folder }.forEach { paths[it.id] = crumbs + it }
        val ids = selected.mapTo(hashSetOf()) { it.id }
        dao.prune(System.currentTimeMillis() - 30L * 86400000)
        while (dirs.isNotEmpty()) {
            val folder = dirs.removeFirst()
            if (!seen.add(folder.id)) continue
            val contents = provider.children(folder.id).distinctBy { it.id }
            if (folder != parent) {
                for (child in contents) {
                    if (child.folder) {
                        paths[child.id] = paths.getValue(folder.id) + child
                        dirs.add(child)
                    }
                }
            }
            val hint = if (SEASON_FOLDER_REGEX.matches(folder.name))
                (paths[folder.id]?.dropLast(1)?.lastOrNull()?.name.orEmpty() + " " + folder.name).trim() else folder.name
            val links = MediaFilenameParser.associate(contents)
            val videos = contents.filter { it.video && (folder != parent || it.id in ids) }
            discovered(videos.size)
            val folderPath = paths.getValue(folder.id)
            val partial = folder == parent
            for (group in videos.chunked(6)) {
                val cachedById = dao.cachedBatch(drive, group.map { it.id }).associateBy { it.id }
                val newEntities = java.util.Collections.synchronizedList(mutableListOf<ScanEntity>())
                val now = System.currentTimeMillis()
                val result = coroutineScope {
                    group.map { f -> async {
                        val cache = cachedById[f.id]
                        val parsed = if (cache != null && cache.name == f.name && cache.parent == f.parent)
                            codec.decodeFromString<Parsed>(cache.parsed)
                        else MediaFilenameParser.parse(f.name, hint).also {
                            newEntities += ScanEntity(drive, f.id, f.parent, f.name, codec.encodeToString(it), now)
                        }
                        val p = if (!parsed.confident && ai != null && rules.aiAuto)
                            attempt { ai.resolve(f.name) }.getOrDefault(parsed) else parsed
                        // An explicitly selected leaf gives no evidence about sibling works.
                        val src = Source(f, p, links[f.id].orEmpty(), folderPath, partial = partial)
                        attempt { matching.match(src, rules) }.getOrElse { Plan(src, null, null, Match.MISSING, note = it.reason()) }
                    } }.awaitAll()
                }
                if (newEntities.isNotEmpty()) dao.saveAll(newEntities)
                emit(result)
            }
        }
    }
}
