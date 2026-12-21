package com.cloudscrape.app.data

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlinx.serialization.Serializable
import kotlinx.coroutines.channels.Channel
import java.net.URLEncoder
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.TimeUnit

// Only a short-lived, opaque session is handed to the installed AliPan client.
// Never accept a host, intent or callback URI from an external activity.
internal class AliChallenge(val id: String) {
    init { require(validId(id)) }
    val link: String get() = "https://www.aliyundrive.com/o/oauth/authorize".toHttpUrl()
        .newBuilder().addQueryParameter("sid",id).build().toString()
    val appLink: String get() = "smartdrive://webview?source_type=scheme&url=" +
        URLEncoder.encode(link, "UTF-8")
    companion object {
        fun validId(value: String) = value.matches(Regex("[A-Za-z0-9._~-]{12,256}"))
    }
}

// Stored only in Vault, excluded from Android backups. No login result or client secret.
@Serializable
internal class PendingAliLogin(
    val sid: String, val drive: String, val label: String, val priorKey: String?,
    val started: Long = System.currentTimeMillis()
) {
    fun valid(now: Long = System.currentTimeMillis()) =
        now - started in 0L until TTL && AliChallenge.validId(sid) &&
            drive in setOf("resource","backup","default")
    companion object {
        const val KEY = "openlist.pending.login"
        const val TTL = 144_000L
    }
}

internal class OpenListLogin(client: OkHttpClient = http) {
    private val relay="https://api.oplist.org/alicloud/".toHttpUrl()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    fun clientReturned() { wake.trySend(Unit) }
    private val jar=mutableMapOf<String,Cookie>()
    // OpenList uses two routing cookies. Restore only these public selectors, never
    // browser cookies, when Android has recreated the process during authorization.
    fun resume(pending: PendingAliLogin): AliChallenge {
        require(pending.valid())
        for ((name,value) in mapOf("driver_txt" to "alicloud_qr", "server_use" to "true")) {
            jar[name] = Cookie.Builder().name(name).value(value).hostOnlyDomain(relay.host)
                .path("/alicloud").secure().build()
        }
        return AliChallenge(pending.sid)
    }
    private val network=client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(18,TimeUnit.SECONDS).cache(null).cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                if (url.host==relay.host) cookies.filter { it.name=="driver_txt" || it.name=="server_use" }
                    .forEach { jar[it.name]=it }
            }
            override fun loadForRequest(url: HttpUrl) =
                if (url.host==relay.host) jar.values.filter { it.matches(url) } else emptyList()
        }).build()

    private suspend fun bytes(url: HttpUrl): ByteArray = withContext(Dispatchers.IO) {
        val req=Request.Builder().url(url).header("Cache-Control","no-store").build()
        network.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw BridgeError("授权服务暂不可用 · HTTP ${response.code}")
            val source=checkNotNull(response.body).source()
            if (source.request(1_048_577)) throw BridgeError("授权响应过大 · Response too large")
            source.readByteArray()
        }
    }
    private suspend fun json(url: HttpUrl): JsonObject {
        val data=bytes(url)
        return runCatching { codec.parseToJsonElement(data.decodeToString()).jsonObject }.getOrNull()
            ?: throw BridgeError("授权服务响应异常 · Invalid response")
    }

    suspend fun start(): AliChallenge {
        val response=json(relay.newBuilder().addPathSegment("requests")
            .addQueryParameter("client_uid","").addQueryParameter("client_key","")
            .addQueryParameter("driver_txt","alicloud_qr").addQueryParameter("server_use","true").build())
        val id=response.str("sid")
        val image=runCatching { response.str("text").toHttpUrl() }.getOrNull()
        if (!AliChallenge.validId(id) || image==null || !image.isHttps ||
            image.port!=443 || image.username!="" || image.password!="" ||
            image.host !in setOf("openapi.alipan.com","openapi.aliyundrive.com")) {
            throw BridgeError("授权码不可用，请重试 · Cannot start authorization")
        }
        return AliChallenge(id)
    }

    suspend fun awaitGrant(challenge: AliChallenge, started: Long = System.currentTimeMillis(), onConfirm: ()->Unit): AliGrant {
        val statusUrl="https://openapi.aliyundrive.com/oauth/qrcode/".toHttpUrl().newBuilder()
            .addPathSegment(challenge.id).addPathSegment("status").build()
        var failures=0
        repeat(80) {
            if (it > 0) withTimeoutOrNull(2400L) { wake.receive() }
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() - started !in 0L until PendingAliLogin.TTL)
                throw BridgeError("授权超时，请重试 · Authorization expired")
            val state=try {
                json(statusUrl).str("status").also { failures=0 }
            } catch (e: IOException) {
                if (++failures>3) throw e
                return@repeat
            }
            when(state) {
                "WaitLogin" -> Unit
                "ScanSuccess","WaitConfirm" -> onConfirm()
                "LoginSuccess" -> {
                    currentCoroutineContext().ensureActive()
                    val result=json(relay.newBuilder().addPathSegment("callback")
                        .addQueryParameter("code",challenge.id).build())
                    val refresh=result.str("refresh_token")
                    if (refresh.isBlank()) throw BridgeError("未取得授权，请重试 · Authorization incomplete")
                    val info=result.obj("user_info")
                    val name=info.str("nick_name").ifBlank { result.str("nick_name") }
                    val avatar=info.str("avatar").ifBlank { result.str("avatar") }
                    return AliGrant(refresh,result.str("access_token"),name.take(100),
                        avatar.takeIf { it.startsWith("https://") }.orEmpty())
                }
                "LoginCanceled","LoginCancelled","Canceled" -> throw BridgeError("已取消授权 · Cancelled")
                else -> throw BridgeError("授权码已失效，请重新获取 · Code expired")
            }
        }
        throw BridgeError("授权超时，请重新获取 · Code expired")
    }
}
