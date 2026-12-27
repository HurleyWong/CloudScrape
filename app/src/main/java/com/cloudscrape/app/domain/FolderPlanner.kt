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
    fun build(plans: List<Plan>,rules: Rules): List<FolderPlan> {
        if (!rules.renameFolders) return emptyList()
        data class Proposal(val folder: CloudFile,val plan:Plan,val target:String,val depth:Int)
        val proposals=mutableListOf<Proposal>()
        for (p in plans) {
            val path=p.src.lineage
            val leaf=path.lastOrNull() ?: continue
            val show=p.show
            val isSeason=seasonName.matches(leaf.name) && show?.tv!=false
            fun propose(index:Int,season:Boolean) {
                val item=path.getOrNull(index) ?: return
                if (item.id=="root" || item.parent.isBlank() || item.name.equals("CloudScrapeBackup",true)) return
                val template=if (season) rules.seasonFolder else if (show?.tv==true) rules.seriesFolder else rules.movieFolder
                val number=if (season) p.episode?.season ?: p.src.parsed.season else null
                val target=if (show==null || !p.ready || (season && number==null)) "" else
                    render(template,show,show.year ?: p.src.parsed.year,number)
                proposals+=Proposal(item,p,target,index)
            }
            if (isSeason && rules.renameSeasons) propose(path.lastIndex,true)
            propose(path.lastIndex-(if (isSeason) 1 else 0),false)
        }
        return proposals.groupBy { it.folder.id }.mapNotNull { (_,items) ->
            val item=items.first()
            val distinct=items.map { it.plan.show?.let { s -> s.tv to s.id } }.distinct()
            val name=if (distinct.size==1) items.map { it.target }.distinct().singleOrNull().orEmpty() else ""
            if (name==item.folder.name) return@mapNotNull null
            val review=name.isBlank() || item.folder.name.lowercase() in common ||
                items.any { it.plan.match!=Match.EXACT || it.plan.src.partial }
            FolderPlan(item.folder,name,items.maxOf { it.depth },items.map { it.plan.id }.toSet(),review)
        }.sortedByDescending { it.depth }
    }
}
