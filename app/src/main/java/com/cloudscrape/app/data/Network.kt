package com.cloudscrape.app.data

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

val http = OkHttpClient.Builder()
    .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .followRedirects(false)
    .retryOnConnectionFailure(false)
    .callTimeout(35, TimeUnit.SECONDS)
    .build()
inline fun <reified T> service(url: String, client: OkHttpClient = http): T =
    Retrofit.Builder().baseUrl(url).client(client)
        .addConverterFactory(codec.asConverterFactory("application/json".toMediaType()))
        .build().create(T::class.java)

class RequestGate(private val parallel: Int, private val interval: () -> Int) {
    private val slots = Semaphore(parallel)
    private val clock = Mutex()
    private var next = 0L
    suspend fun <T> send(call: suspend () -> T): T = slots.withPermit {
        var attempt = 0
        while (true) {
            clock.withLock {
                delay((next - System.nanoTime() / 1000000).coerceAtLeast(0))
                next = System.nanoTime() / 1000000 + interval()
            }
            try { return@withPermit call() }
            catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val status = (e as? HttpException)?.code()
                if (attempt >= 3 || (e !is IOException && status != 429 && status !in 500..599)) throw e
                val header = (e as? HttpException)?.response()?.headers()?.get("Retry-After")?.toLongOrNull()
                if (header != null && header > 120) throw e
                delay(maxOf((header ?: 0) * 1000,(500L shl attempt++) + Random.nextLong(200)))
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }
}

suspend fun <T> attempt(block: suspend () -> T): Result<T> =
    try { Result.success(block()) } catch (e: CancellationException) { throw e }
    catch (e: Exception) { Result.failure(e) }

fun Throwable.reason(): String = when (this) {
    is HttpException -> {
        if (code()==429) "请求过于频繁，请稍后再试 · Rate limited"
        else if (code()==401) "授权已失效，请重新授权 · Authorization expired"
        else if (code()==403) "无访问权限，请核对授权 · Permission denied"
        else {
        // Only display the server error identifier, never a request URL, token or response body.
        val id = runCatching {
            val json = codec.parseToJsonElement(response()?.errorBody()?.string().orEmpty()) as kotlinx.serialization.json.JsonObject
            (json["code"] ?: json["error"])?.toString()?.trim('"')?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,64}")) }
        }.getOrNull()
        "HTTP " + code() + " " + (id ?: message())
        }
    }
    is SecurityException -> "没有访问权限，请重新授权 · Grant access again"
    is java.io.FileNotFoundException -> "文件或目录不可用 · File or directory unavailable"
    is IOException -> "网络或文件读写中断，请检查后重试 · " + javaClass.simpleName
    is IllegalArgumentException, is IllegalStateException -> message?.take(140) ?: javaClass.simpleName
    else -> javaClass.simpleName
}

class ExpiredGrant internal constructor(mount: Int? = null) :
    IllegalStateException("授权已过期，请重新授权 · Reauthorize AliPan") {
    internal val mountId=mount
}
internal const val MAX_HISTORY_BYTES=8*1024*1024
internal suspend fun downloadHistory(link: String): ByteArray = withContext(Dispatchers.IO) {
    val req=runCatching { okhttp3.Request.Builder().url(link).get().build() }.getOrNull()
    require(req!=null && req.url.isHttps && req.url.username.isEmpty() && req.url.password.isEmpty()) {
        "无法取得安全下载链接 · No HTTPS download URL"
    }
    http.newCall(req).execute().use { reply ->
        check(reply.isSuccessful) { "读取备份失败 · HTTP ${reply.code}" }
        val stream=checkNotNull(reply.body).source()
        check(!stream.request(MAX_HISTORY_BYTES+1L)) { "备份超出 8 MiB · Backup too large" }
        stream.readByteArray()
    }
}
