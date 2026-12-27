package com.cloudscrape.app.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val REPO = "HurleyWong/CloudScrape"
internal const val RELEASES = "https://github.com/$REPO/releases"
internal const val MIRROR = "https://gh-proxy.com/"
private const val API = "https://api.github.com/repos/$REPO/releases/latest"
private val stable = Regex("""(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})""")
private val sha = Regex("[a-f0-9]{64}")
private val json = Json { ignoreUnknownKeys = true }
internal val updateClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS).readTimeout(22, TimeUnit.SECONDS)
    .followSslRedirects(false).build()

@Serializable
internal data class Release(val version: String, val size: Long, val digest: String, val notes: String = "") {
    init {
        require(stable.matches(version) && size in 1..536870912L && sha.matches(digest))
    }
    val name get() = "CloudScrape-$version-release.apk"
    val url get() = "$RELEASES/download/v$version/$name"
    fun newerThan(installed: String): Boolean {
        require(stable.matches(installed))
        return version.split('.').zip(installed.split('.'))
            .firstOrNull { (a,b) -> a != b }?.let { (a,b) -> a.toInt() > b.toInt() } == true
    }
}

@Serializable private data class Listing(
    val tag_name: String, val draft: Boolean, val prerelease: Boolean, val assets: List<Asset>,
    val body: String = ""
)
@Serializable private data class Asset(
    val name: String, val size: Long, val state: String, val digest: String? = null
)

internal fun parseRelease(raw: String): Release {
    val listing = json.decodeFromString<Listing>(raw)
    require(!listing.draft && !listing.prerelease && listing.tag_name.startsWith("v"))
    val version = listing.tag_name.drop(1)
    val asset = listing.assets.singleOrNull {
        it.name == "CloudScrape-$version-release.apk" && it.state == "uploaded"
    } ?: throw IllegalArgumentException("Missing release APK")
    val hash = requireNotNull(asset.digest)
    require(hash.startsWith("sha256:"))
    // Construct URLs locally. Never follow a download URL supplied in release metadata.
    return Release(version, asset.size, hash.removePrefix("sha256:"), listing.body.trim().take(4000))
}

internal class RateLimit : IOException()
internal fun latestRelease(mirror: Boolean): Release {
    fun read(url: String): Release {
        val request = Request.Builder().url(url).header("Accept","application/json")
            .header("Cache-Control", "no-cache").build()
        val call = updateClient.newCall(request)
        call.timeout().timeout(18, TimeUnit.SECONDS)
        return call.execute().use {
            if (it.code == 403 || it.code == 429) throw RateLimit()
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            val source = it.body?.source() ?: throw IOException()
            require(!source.request(524289))
            parseRelease(source.readUtf8())
        }
    }
    return try {
        read(API)
    } catch (error: IOException) {
        if (!mirror) throw error
        read("$MIRROR$RELEASES/latest/download/CloudScrape-update.json")
    }
}
