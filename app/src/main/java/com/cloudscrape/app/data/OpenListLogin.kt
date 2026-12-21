package com.cloudscrape.app.data

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class AliChallenge(val id: String, val imageUrl: HttpUrl) {
    // Same HTTPS link carried by AliPan's authorization QR. No private app scheme.
    val link: String get() = "https://www.aliyundrive.com/o/oauth/authorize".toHttpUrl()
        .newBuilder().addQueryParameter("sid",id).build().toString()
}

internal class OpenListLogin(client: OkHttpClient = http) {
    private val relay="https://api.oplist.org/alicloud/".toHttpUrl()
    private val network=client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(18,TimeUnit.SECONDS).cache(null).cookieJar(object : CookieJar {
            private val jar=mutableMapOf<String,Cookie>()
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
        if (!id.matches(Regex("[A-Za-z0-9._~-]{12,256}")) || image==null || !image.isHttps ||
            image.port!=443 || image.username!="" || image.password!="" ||
            image.host !in setOf("openapi.alipan.com","openapi.aliyundrive.com")) {
            throw BridgeError("授权码不可用，请重试 · Cannot start authorization")
        }
        return AliChallenge(id,image)
    }

    suspend fun picture(challenge: AliChallenge)=bytes(challenge.imageUrl)

    suspend fun awaitGrant(challenge: AliChallenge,onScan: ()->Unit): AliGrant {
        val statusUrl="https://openapi.aliyundrive.com/oauth/qrcode/".toHttpUrl().newBuilder()
            .addPathSegment(challenge.id).addPathSegment("status").build()
        var failures=0
        repeat(60) {
            delay(2400)
            val state=try {
                json(statusUrl).str("status").also { failures=0 }
            } catch (e: IOException) {
                if (++failures>3) throw e
                return@repeat
            }
            when(state) {
                "WaitLogin" -> Unit
                "ScanSuccess","WaitConfirm" -> onScan()
                "LoginSuccess" -> {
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
