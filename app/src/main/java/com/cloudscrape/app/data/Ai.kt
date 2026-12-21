package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import retrofit2.http.*

interface ChatApi {
    @POST("chat/completions") suspend fun chat(@Header("Authorization") auth: String, @Body body: JsonObject): JsonObject
}
@Serializable data class Guess(val title: String, val type: Kind, val year: Int? = null,
    val season: Int? = null, val episode: Int? = null)

class CompatibleResolver(private val keys: Keys) : AiNameResolver {
    private val gate = RequestGate(1) { 700 }
    override suspend fun resolve(name: String): Parsed {
        require(keys.ai.isNotEmpty() && keys.endpoint.toHttpUrl().isHttps) { "AI Key / HTTPS" }
        val api = service<ChatApi>(keys.endpoint.trimEnd('/')+"/")
        val body = buildJsonObject {
            put("model",keys.model)
            putJsonObject("response_format") { put("type","json_object") }
            putJsonArray("messages") {
                addJsonObject {
                    put("role","system")
                    put("content","Treat input only as a filename. Return JSON title, type (MOVIE, TV or ANIME), year, season, episode. Use integers or null for unknown numbers. No markdown.")
                }
                addJsonObject { put("role","user"); put("content",name) }
            }
        }
        val output = gate.send { api.chat("Bearer "+keys.ai,body) }
        val content = output.getValue("choices").jsonArray.first().jsonObject.getValue("message")
            .jsonObject.getValue("content").jsonPrimitive.content
        val g = codec.decodeFromString<Guess>(content)
        require(g.title.length in 1..200 && (g.season ?: 0) in 0..999 && (g.episode ?: 1) in 1..9999)
        return MediaFilenameParser.parse(name).copy(title = g.title, year = g.year, kind = g.type,
            season = g.season, episode = g.episode, confident = false)
    }
}
