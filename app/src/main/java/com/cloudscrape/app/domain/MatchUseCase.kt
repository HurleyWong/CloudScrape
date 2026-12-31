package com.cloudscrape.app.domain

private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}]""")

class MatchUseCase(private val catalog: Catalog) {
    private fun norm(s: String) = s.lowercase().replace(NON_ALNUM_REGEX, "")
    suspend fun match(src: Source, r: Rules, manual: Show? = null, group: Group? = null): Plan {
        val p = src.parsed
        val tv = p.episode != null || p.season != null || p.kind == Kind.TV
        if (p.title.isBlank() && manual == null) return Plan(src,null,null,Match.MISSING)
        val found = if (manual != null) listOf(manual) else {
            val list = catalog.search(p.title,tv,p.year)
            if (list.isEmpty() && p.year != null) catalog.search(p.title,tv) else list
        }
        fun same(it: Show) = norm(p.title) == norm(it.title) || norm(p.title) == norm(it.original)
        val likely = found.filter { same(it) && (p.year == null || p.year == it.year) }
        val show = manual ?: likely.firstOrNull() ?: found.firstOrNull() ?: return Plan(src,null,null,Match.MISSING)
        var exact = manual != null || (p.confident && likely.size == 1)
        val ep = if (show.tv) {
            val n = p.episode ?: return Plan(src,show,null,Match.REVIEW,note = "S__E__",group = group)
            val season = p.season ?: 1
            val actual = catalog.episode(show.id,season,n,group?.id)
            if (actual == null && (r.strict || group != null)) {
                return Plan(src,show,null,Match.REVIEW,note = "TMDB · S${season}E$n ?",group = group)
            }
            if (actual == null) exact = false
            actual ?: Episode(season,n,"")
        } else null
        val candidates = if (!show.tv && "{year}" !in r.movie) catalog.search(show.title,false) + found else found
        val duplicate = !show.tv && candidates.any { it.id != show.id && norm(it.title) == norm(show.title) }
        return Plan(src,show,ep,if (exact) Match.EXACT else Match.REVIEW,Naming.name(r,p,show,ep,duplicate),
            Naming.folders(r,show,ep,show.year ?: p.year),group = group)
    }

    fun disambiguate(plans: List<Plan>, rules: Rules): List<Plan> {
        val titles = plans.mapNotNull { it.show }.filterNot { it.tv }.groupBy { norm(it.title) }
            .filterValues { group -> group.distinctBy { it.id }.size > 1 }
        return plans.map {
            val show = it.show
            if (show == null || show.tv || norm(show.title) !in titles || !it.ready) it
            else runCatching { it.copy(target = Naming.name(rules,it.src.parsed,show,null,true)) }
                .getOrElse { _ -> it.copy(match = Match.REVIEW,target = "",note = "Year ?") }
        }
    }
}
