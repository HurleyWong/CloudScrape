package com.cloudscrape.app.domain

object SafeName {
    private val illegal=Regex("""[\\/:*?"<>|\p{Cc}]""")
    fun valid(name: String) = name.isNotBlank() && name==name.trim() && !name.endsWith('.') &&
        name.toByteArray().size<=255 && !illegal.containsMatchIn(name)
    fun suffix(file: CloudFile): String {
        val i=file.name.lastIndexOf('.')
        return if (file.folder || i<=0 || i==file.name.lastIndex) "" else file.name.substring(i)
    }
    fun confirm(original: CloudFile, name: String) {
        require(original.id!="root" && name!=original.name && valid(name) &&
            name.endsWith(suffix(original)) && name.removeSuffix(suffix(original)).isNotBlank()) {
            "名称为空、无变化或包含非法字符 · Invalid name"
        }
    }
}

@androidx.compose.runtime.Immutable
@kotlinx.serialization.Serializable
data class FolderPlan(val file: CloudFile, val target: String, val depth: Int,
    val sources: Set<String>, val review: Boolean=false, val custom: Boolean=false) {
    val ready get() = file.id!="root" && file.parent.isNotBlank() && target!=file.name && SafeName.valid(target)
}

object FolderPlanner {
    private val param=Regex("""\{(title|originalTitle|year|season|tmdbId)(:02d)?\}""")
    private val seasonName=Regex("""(?i)^(?:season[ ._-]*|s)\d{1,3}$|^第.+季$|^(specials|特别篇)$""")
    private val common=setOf("movies","movie","tv","shows","series","anime","videos","media","电影","影视","剧集","动漫","电视剧","动画","美剧","下载","资源库","我的资源")

    fun valid(template:String, season:Boolean=false): Boolean {
        val literal=template.replace(param,"")
        return template.length<=220 && '{' !in literal && '}' !in literal &&
            (if (season) param.findAll(template).any { it.groupValues[1]=="season" } else "{title}" in template) &&
            param.findAll(template).all {
                (it.groupValues[1]!="season" || season) &&
                    (it.groupValues[2].isEmpty() || it.groupValues[1]=="season")
            } && SafeName.valid(param.replace(template,"x"))
    }

    fun render(template:String, show:Show, year:Int?, season:Int?=null): String {
        require(valid(template,season!=null)) { "文件夹模板无效 · Invalid folder template" }
        val raw=param.replace(template) { part ->
            when(part.groupValues[1]) {
                "title" -> show.title
                "originalTitle" -> show.original
                "year" -> year?.toString().orEmpty()
                "tmdbId" -> show.id.takeIf { it > 0 }?.toString().orEmpty()
                else -> season.toString().padStart(if (part.groupValues[2].isEmpty()) 1 else 2,'0')
            }
        }
        return Naming.clean(raw.replace(Regex("""\(\s*\)|（\s*）|\[\s*]"""),""))
    }

    internal fun indexedName(base: String, index: Int): String {
        val suffix = "-$index"
        val maxBaseBytes = 255 - suffix.toByteArray().size
        var trimmed = base.trim()
        while (trimmed.toByteArray().size > maxBaseBytes && trimmed.isNotEmpty()) {
            trimmed = trimmed.dropLast(1).trimEnd()
        }
        return "$trimmed$suffix"
    }

    private val indexedSuffix = Regex("""^(.+)-(\d+)$""")

    private fun isIndexedVariant(existingName: String, base: String): Boolean {
        val prefix = "${base.lowercase()}-"
        val lower = existingName.lowercase()
        if (!lower.startsWith(prefix)) return false
        val rest = lower.substring(prefix.length)
        return rest.isNotEmpty() && rest.all { it in '0'..'9' }
    }

    private fun compareNullableTime(a: Long?, b: Long?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b)
    }

    private data class Candidate(
        val plan: FolderPlan,
        val earliestChildTime: Long? = null,
    ) {
        val primaryTime: Long? get() = plan.file.createdAt ?: plan.file.updatedAt ?: earliestChildTime
    }

    private fun chronologicalComparator(): Comparator<Candidate> {
        val nameOrder = DriveItemComparator(SortOption(SortField.NAME, SortDirection.ASC, false))
        return Comparator { a, b ->
            val byPrimary = compareNullableTime(a.primaryTime, b.primaryTime)
            if (byPrimary != 0) return@Comparator byPrimary
            val byUpdated = compareNullableTime(a.plan.file.updatedAt, b.plan.file.updatedAt)
            if (byUpdated != 0) return@Comparator byUpdated
            val byChild = compareNullableTime(a.earliestChildTime, b.earliestChildTime)
            if (byChild != 0) return@Comparator byChild
            nameOrder.compare(a.plan.file, b.plan.file)
        }
    }

    /**
     * 对同一父目录下的同名文件夹按严格时间顺序（创建时间优先，缺省回退修改时间/子文件最早时间）
     * 追加 `-1`、`-2`、`-3`... 后缀以消除冲突，同时避开未参与改名的同级已存在文件夹名。
     */
    private fun resolveCandidates(
        candidates: List<Candidate>,
        existingSiblings: List<CloudFile>,
    ): List<FolderPlan> {
        if (candidates.isEmpty()) return emptyList()
        val siblingsByParent = existingSiblings.groupBy { it.parent }
        val resolvedById = HashMap<String, FolderPlan>(candidates.size)
        val comparator = chronologicalComparator()

        for ((parent, parentGroup) in candidates.groupBy { it.plan.file.parent }) {
            val activeIds = parentGroup.mapTo(HashSet()) { it.plan.file.id }
            val unselected = siblingsByParent[parent].orEmpty().filter { it.id !in activeIds }
            val unselectedLower = unselected.mapTo(HashSet()) { it.name.lowercase() }
            val unselectedFolders = unselected.filter { it.folder }
            val claimed = HashSet<String>()
            val pendingConflicts = linkedMapOf<String, MutableList<Candidate>>()
            val baseLabels = HashMap<String, String>()

            val byTarget = parentGroup.groupBy { it.plan.target.lowercase() }
            val candidateTargets = byTarget.keys
            for ((key, items) in byTarget) {
                if (key.isBlank()) {
                    items.forEach { resolvedById[it.plan.file.id] = it.plan }
                    continue
                }
                val base = items.first().plan.target
                val hasSeriesSibling = unselectedFolders.any { isIndexedVariant(it.name, base) }
                if (items.size == 1 && key !in unselectedLower && !hasSeriesSibling) {
                    val only = items.single().plan
                    resolvedById[only.file.id] = only
                    claimed += key
                } else {
                    val stemMatch = indexedSuffix.matchEntire(base)
                    val seriesBase = stemMatch?.groupValues?.get(1)?.takeIf { stem ->
                        val stemLower = stem.lowercase()
                        stemLower in unselectedLower ||
                            unselectedFolders.any { isIndexedVariant(it.name, stem) } ||
                            candidateTargets.any { it != key && (it == stemLower || isIndexedVariant(it, stem)) }
                    } ?: base
                    val seriesKey = seriesBase.lowercase()
                    baseLabels.putIfAbsent(seriesKey, seriesBase)
                    pendingConflicts.getOrPut(seriesKey) { mutableListOf() }.addAll(items)
                }
            }

            // If a re-grouped series shares a stem with an already-claimed sibling (e.g. XX-2), pull it into the same chronological series.
            for (seriesKey in pendingConflicts.keys.toList()) {
                val seriesBase = baseLabels.getValue(seriesKey)
                val extras = parentGroup.filter { candidate ->
                    val id = candidate.plan.file.id
                    val existing = resolvedById[id]
                    existing != null && existing.target.isNotBlank() &&
                        (existing.target.equals(seriesBase, true) || isIndexedVariant(existing.target, seriesBase))
                }
                if (extras.isNotEmpty()) {
                    extras.forEach { extra ->
                        val removed = resolvedById.remove(extra.plan.file.id)
                        if (removed != null) claimed.remove(removed.target.lowercase())
                    }
                    pendingConflicts.getValue(seriesKey).addAll(extras)
                }
            }

            for ((seriesKey, items) in pendingConflicts) {
                val base = baseLabels.getValue(seriesKey)
                val ordered = items.sortedWith(comparator)
                var index = 1
                for (candidate in ordered) {
                    var nextName = indexedName(base, index)
                    while (nextName.lowercase() in unselectedLower || nextName.lowercase() in claimed) {
                        index++
                        nextName = indexedName(base, index)
                    }
                    claimed += nextName.lowercase()
                    index++
                    resolvedById[candidate.plan.file.id] = candidate.plan.copy(target = nextName)
                }
            }
        }
        return candidates.map { resolvedById.getValue(it.plan.file.id) }
    }

    /**
     * 执行阶段针对真实云端同级目录进行兜底消重（处理未选中已存在同名目录或手动编辑导致的同名冲突），
     * 并按安全依赖顺序排列（若 A 的目标名正好是 B 的旧名，则先改 B 再改 A）。
     */
    internal fun prepareExecution(
        folders: List<FolderPlan>,
        siblingsByParent: Map<String, List<CloudFile>>,
        ignoreConflicts: Boolean = false,
    ): List<FolderPlan> {
        if (folders.isEmpty()) return emptyList()
        val unique = folders.distinctBy { it.file.id }
        val enriched = unique.map { plan ->
            val live = siblingsByParent[plan.file.parent]?.firstOrNull { it.id == plan.file.id }
            val mergedFile = if (live != null) {
                plan.file.copy(
                    createdAt = plan.file.createdAt ?: live.createdAt,
                    updatedAt = plan.file.updatedAt ?: live.updatedAt,
                )
            } else plan.file
            Candidate(plan.copy(file = mergedFile))
        }
        val resolved = if (ignoreConflicts) {
            enriched.map { it.plan }
        } else {
            val allSiblings = siblingsByParent.values.flatten()
            resolveCandidates(enriched, allSiblings)
        }
        return orderForExecution(resolved)
    }

    /**
     * 按 depth 降序（先子目录后父目录），并在同一父目录内先执行目标名不被其它待改名项旧名占用的条目，
     * 避免链式改名（如 XX -> XX-1 与 XX-1 -> XX-2）触发临时冲突。
     */
    internal fun orderForExecution(folders: List<FolderPlan>): List<FolderPlan> {
        val comparator = chronologicalComparator()
        val result = mutableListOf<FolderPlan>()
        for (depth in folders.map { it.depth }.distinct().sortedDescending()) {
            val atDepth = folders.filter { it.depth == depth }
            for ((_, parentGroup) in atDepth.groupBy { it.file.parent }) {
                val remaining = parentGroup
                    .sortedWith { a, b -> comparator.compare(Candidate(a), Candidate(b)) }
                    .toMutableList()
                while (remaining.isNotEmpty()) {
                    val occupiedOld = remaining.map { it.file.name.lowercase() }.toSet()
                    val readyIndex = remaining.indexOfFirst { item ->
                        val targetLower = item.target.lowercase()
                        targetLower == item.file.name.lowercase() || targetLower !in occupiedOld
                    }
                    result += remaining.removeAt(if (readyIndex >= 0) readyIndex else 0)
                }
            }
        }
        return result
    }

    fun build(plans: List<Plan>, rules: Rules, existingSiblings: List<CloudFile> = emptyList()): List<FolderPlan> {
        if (!rules.renameFolders) return emptyList()
        data class Proposal(val folder: CloudFile, val plan: Plan, val target: String, val depth: Int)
        val proposals = mutableListOf<Proposal>()
        for (p in plans) {
            val path = p.src.lineage
            val leaf = path.lastOrNull() ?: continue
            val show = p.show
            val isSeason = seasonName.matches(leaf.name) && show?.tv != false
            fun propose(index: Int, season: Boolean) {
                val item = path.getOrNull(index) ?: return
                if (item.id == "root" || item.parent.isBlank() || item.name.equals("CloudScrapeBackup", true)) return
                val template = if (season) rules.seasonFolder else if (show?.tv == true) rules.seriesFolder else rules.movieFolder
                val number = if (season) p.episode?.season ?: p.src.parsed.season else null
                val target = if (show == null || !p.ready || (season && number == null)) "" else
                    render(template, show, show.year ?: p.src.parsed.year, number)
                proposals += Proposal(item, p, target, index)
            }
            if (isSeason && rules.renameSeasons) propose(path.lastIndex, true)
            propose(path.lastIndex - (if (isSeason) 1 else 0), false)
        }
        val candidates = proposals.groupBy { it.folder.id }.map { (_, items) ->
            val item = items.first()
            val distinct = items.map { it.plan.show?.let { s -> s.tv to s.id } }.distinct()
            val name = if (distinct.size == 1) items.map { it.target }.distinct().singleOrNull().orEmpty() else ""
            val review = name.isBlank() || item.folder.name.lowercase() in common ||
                items.any { it.plan.match != Match.EXACT || it.plan.src.partial }
            val earliestChild = items.mapNotNull { it.plan.src.file.createdAt ?: it.plan.src.file.updatedAt }.minOrNull()
            Candidate(
                plan = FolderPlan(item.folder, name, items.maxOf { it.depth }, items.map { it.plan.id }.toSet(), review),
                earliestChildTime = earliestChild,
            )
        }
        val childTimeById = candidates.associate { it.plan.file.id to it.earliestChildTime }
        val comparator = chronologicalComparator()
        return resolveCandidates(candidates, existingSiblings)
            .filterNot { it.target == it.file.name }
            .sortedWith(
                compareByDescending<FolderPlan> { it.depth }
                    .thenComparator { a, b ->
                        comparator.compare(
                            Candidate(a, childTimeById[a.file.id]),
                            Candidate(b, childTimeById[b.file.id]),
                        )
                    }
            )
    }
}
