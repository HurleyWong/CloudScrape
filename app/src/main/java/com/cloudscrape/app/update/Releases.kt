package com.cloudscrape.app.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val REPO = "HurleyWong/CloudScrape"
internal const val RELEASES = "https://github.com/$REPO/releases"

internal data class DownloadMirror(val name: String, val prefix: String)

internal data class DownloadSource(
    val url: String,
    val label: String,
    val isMirror: Boolean,
)

/**
 * 经实测可用、支持 HTTPS + HTTP 206 分片续传且返回完整 APK 字节流的加速镜像节点池。
 * 实际下载前会并发测速并动态优选最快节点；所有安装包均需通过官方 SHA-256 与 X.509 签名校验。
 */
internal val MIRRORS = listOf(
    DownloadMirror("gh-proxy.org", "https://gh-proxy.org/"),
    DownloadMirror("gh-proxy.com", "https://gh-proxy.com/"),
    DownloadMirror("cdn.gh-proxy.com", "https://cdn.gh-proxy.com/"),
    DownloadMirror("edgeone.gh-proxy.com", "https://edgeone.gh-proxy.com/"),
    DownloadMirror("ghproxy.net", "https://ghproxy.net/"),
    DownloadMirror("gh.ddlc.top", "https://gh.ddlc.top/"),
)

internal const val MIRROR = "https://gh-proxy.org/"
private const val API = "https://api.github.com/repos/$REPO/releases/latest"
private val stable = Regex("""(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})""")
private val sha = Regex("[a-f0-9]{64}")
private val json = Json { ignoreUnknownKeys = true }

internal val updateClient = OkHttpClient.Builder()
    .dispatcher(Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 8
    })
    .connectionPool(ConnectionPool(10, 2, TimeUnit.MINUTES))
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .followSslRedirects(false)
    .build()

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
            .firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a.toInt() > b.toInt() } == true
    }
}

internal fun downloadSources(release: Release, mirror: Boolean): List<DownloadSource> {
    val direct = DownloadSource(url = release.url, label = "GitHub", isMirror = false)
    if (!mirror) return listOf(direct)
    return MIRRORS.map { m ->
        DownloadSource(url = m.prefix + release.url, label = m.name, isMirror = true)
    } + direct
}

@Serializable
private data class Listing(
    val tag_name: String, val draft: Boolean, val prerelease: Boolean, val assets: List<Asset>,
    val body: String = ""
)

@Serializable
private data class Asset(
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
    fun read(url: String, timeoutSeconds: Long): Release {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("Cache-Control", "no-cache").build()
        val call = updateClient.newCall(request)
        call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
        return call.execute().use {
            if (it.code == 403 || it.code == 429) throw RateLimit()
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            val source = it.body?.source() ?: throw IOException()
            require(!source.request(524289))
            parseRelease(source.readUtf8())
        }
    }
    return try {
        read(API, if (mirror) 10L else 18L)
    } catch (error: IOException) {
        if (!mirror) throw error
        var lastError: IOException = error
        for (m in MIRRORS) {
            try {
                return read("${m.prefix}$RELEASES/latest/download/CloudScrape-update.json", 10L)
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError
    }
}
