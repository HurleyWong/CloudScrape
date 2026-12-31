package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.sync.*
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.http.*
import java.util.concurrent.ConcurrentHashMap

interface TmdbService {
    @GET("authentication") suspend fun validate(): TmdbValidation
    @GET("search/movie") suspend fun movies(@Query("query") q: String, @Query("year") year: Int?, @Query("language") lang: String): ResultDto
    @GET("search/tv") suspend fun tv(@Query("query") q: String, @Query("first_air_date_year") year: Int?, @Query("language") lang: String): ResultDto
    @GET("movie/{id}") suspend fun movie(@Path("id") id: Int, @Query("language") lang: String): TitleDto
    @GET("tv/{id}") suspend fun series(@Path("id") id: Int, @Query("language") lang: String): TitleDto
    @GET("tv/{id}/episode_groups") suspend fun groups(@Path("id") id: Int, @Query("language") lang: String): GroupsDto
    @GET("tv/episode_group/{group}") suspend fun group(@Path("group") group: String, @Query("language") lang: String): OrderDto
    @GET("tv/{id}/season/{season}") suspend fun season(@Path("id") id: Int, @Path("season") season: Int, @Query("language") lang: String): SeasonDto
}
interface Posters {
    @GET("w780/{file}") suspend fun download(@Path("file") file: String): ResponseBody
    @GET("w1280/{file}") suspend fun backdrop(@Path("file") file: String): ResponseBody
}

@kotlinx.serialization.Serializable
data class TmdbValidation(val success: Boolean = false)

internal fun tmdbService(key: String, base: String = "https://api.themoviedb.org/3/"): TmdbService =
    service(base, http.newBuilder().addInterceptor { chain ->
        val request = chain.request()
        // OkHttp asynchronous interceptors must report failures as IOExceptions.
        if (key.isBlank() || key.any { it.code !in 33..126 }) throw java.io.IOException("TMDB credential unavailable")
        val builder = request.newBuilder()
        if (key.contains('.')) builder.header("Authorization","Bearer $key")
        else builder.url(request.url.newBuilder().addQueryParameter("api_key",key).build())
        chain.proceed(builder.build())
    }.build())

internal enum class TmdbCheck { OK, INVALID, FORMAT, RATE_LIMITED, NETWORK, UNAVAILABLE }

internal suspend fun checkTmdb(
    input: String,
    create: (String) -> TmdbService = { tmdbService(it) }
): TmdbCheck {
    val key = input.trim()
    if (key.isEmpty() || key.any { it.isWhitespace() || it.code !in 33..126 }) return TmdbCheck.FORMAT
    return try {
        val response = kotlinx.coroutines.withTimeoutOrNull(12_000L) { create(key).validate() }
        when (response?.success) {
            true -> TmdbCheck.OK
            false -> TmdbCheck.INVALID
            null -> TmdbCheck.NETWORK
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: HttpException) {
        when (e.code()) {
            401, 403 -> TmdbCheck.INVALID
            429 -> TmdbCheck.RATE_LIMITED
            else -> TmdbCheck.UNAVAILABLE
        }
    } catch (_: java.io.IOException) {
        TmdbCheck.NETWORK
    } catch (_: Exception) {
        // Never render URLs, raw responses or credentials in the settings UI.
        TmdbCheck.UNAVAILABLE
    }
}

class TmdbCatalog(
    private val key: String,
    private val lang: String,
    private val api: TmdbService = tmdbService(key),
    private val postersApi: Posters = sharedPosters,
) : Catalog {
    private val gate = RequestGate(4) { 110 }
    private val cache = ConcurrentHashMap<String, Any>()
    private val locks = Array(32) { Mutex() }
    private val imageLock = Any()
    private val imageCache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>): Boolean = size > 16
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> once(key: String, block: suspend () -> T): T =
        locks[key.hashCode() and 31].withLock {
            cache[key] as? T ?: block().also { if (cache.size > 1500) cache.clear(); cache[key] = it }
        }
    private suspend fun <T> localized(valid: (T) -> Boolean, fetch: suspend (String) -> T): T {
        val first = gate.send { fetch(lang) }
        return if (lang == "en-US" || valid(first)) first else gate.send { fetch("en-US") }
    }
    override suspend fun search(query: String, tv: Boolean, year: Int?) = once("q:$tv:$year:${query.trim().lowercase()}") {
        localized({ it: ResultDto -> it.results.any { r -> r.show(tv).title.isNotBlank() } }) {
            if (tv) api.tv(query,year,it) else api.movies(query,year,it)
        }.results.map { it.show(tv) }.filter { it.title.isNotBlank() }
    }
    override suspend fun details(id: Int, tv: Boolean) = once("d:$tv:$id") {
        localized({ it: TitleDto -> it.show(tv).title.isNotBlank() }) {
            if (tv) api.series(id,it) else api.movie(id,it)
        }.show(tv)
    }
    override suspend fun groups(id: Int) = once("groups:$id") {
        localized({ it: GroupsDto -> it.results.isNotEmpty() }) { api.groups(id,it) }.results.map { Group(it.id,it.name) }
    }
    override suspend fun episode(id: Int, season: Int, number: Int, group: String?): Episode? {
        try {
            if (group != null) {
                val order = once("g:$group") {
                    localized({ it: OrderDto -> it.groups.isNotEmpty() }) { api.group(group,it) }
                }
                return order.groups.firstOrNull { it.order == season }?.episodes
                    ?.firstOrNull { it.order + 1 == number }?.episode()
            }
            val list = once("s:$id:$season") {
                try {
                    localized({ it: SeasonDto -> it.episodes.isNotEmpty() && it.episodes.all { e -> e.name.isNotBlank() } }) {
                        api.season(id,season,it)
                    }.episodes
                } catch (e: HttpException) { if (e.code() == 404) emptyList() else throw e }
            }
            return list.firstOrNull { it.episode_number == number }?.episode()
        } catch (e: HttpException) { if (e.code() == 404) return null else throw e }
    }

    private suspend fun cachedImage(cacheKey: String, fetch: suspend () -> ByteArray): ByteArray {
        synchronized(imageLock) { imageCache[cacheKey] }?.let { return it }
        return locks[cacheKey.hashCode() and 31].withLock {
            synchronized(imageLock) { imageCache[cacheKey] }?.let { return@withLock it }
            fetch().also { bytes ->
                if (bytes.size <= 2 * 1024 * 1024) {
                    synchronized(imageLock) { imageCache[cacheKey] = bytes }
                }
            }
        }
    }

    override suspend fun poster(show: Show): ByteArray {
        require(show.poster.isNotBlank()) { "No poster" }
        val file = show.poster.removePrefix("/")
        return cachedImage("p:$file") {
            gate.send { postersApi.download(file).use { it.bytes() } }
        }
    }

    override suspend fun backdrop(show: Show): ByteArray {
        require(show.backdrop.isNotBlank()) { "No backdrop" }
        val file = show.backdrop.removePrefix("/")
        return cachedImage("b:$file") {
            gate.send { postersApi.backdrop(file).use { it.bytes() } }
        }
    }

    companion object {
        private val sharedPosters: Posters by lazy { service("https://image.tmdb.org/t/p/") }
    }
}
