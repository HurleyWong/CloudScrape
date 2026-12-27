package com.cloudscrape.app.data

import com.cloudscrape.app.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import retrofit2.http.*
import java.io.IOException

interface ChatApi {
    @POST("chat/completions") suspend fun chat(@Header("Authorization") auth: String, @Body body: JsonObject): JsonObject
}
@Serializable data class Guess(val title: String, val type: Kind, val year: Int? = null,
    val season: Int? = null, val episode: Int? = null)

enum class AiPreset(val label: String, val endpoint: String, val model: String) {
    OPENAI("OpenAI", "https://api.openai.com/v1/", "gpt-4o-mini"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1/", "deepseek-chat"),
    SILICONFLOW("SiliconFlow", "https://api.siliconflow.cn/v1/", "Qwen/Qwen2.5-7B-Instruct"),
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-2.5-flash")
}

internal enum class AiCheck { OK, INVALID, FORMAT, NETWORK, UNAVAILABLE }

internal suspend fun checkAi(
    keys: Keys,
    create: (String) -> ChatApi = { service(it) }
): AiCheck {
    val endpoint = keys.endpoint.trim()
    val url = endpoint.toHttpUrlOrNull()
    if (keys.ai.isBlank() || keys.model.isBlank() || url == null || !url.isHttps) return AiCheck.FORMAT
    return try {
        val body = buildJsonObject {
            put("model", keys.model.trim())
            put("max_tokens", 16)
            putJsonArray("messages") {
                addJsonObject { put("role", "user"); put("content", "Reply OK") }
            }
        }
        val response = withTimeoutOrNull(15_000L) {
            create(endpoint.trimEnd('/') + "/").chat("Bearer " + keys.ai.trim(), body)
        }
        if (response?.get("choices") != null) AiCheck.OK else AiCheck.NETWORK
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        when (e.code()) {
            401, 403 -> AiCheck.INVALID
            else -> AiCheck.UNAVAILABLE
        }
    } catch (_: IOException) {
        AiCheck.NETWORK
    } catch (_: Exception) {
        AiCheck.UNAVAILABLE
    }
}

private fun stripJsonFence(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("```")) return trimmed
    return trimmed.removePrefix("```json").removePrefix("```JSON").removePrefix("```")
        .removeSuffix("```").trim()
}

class CompatibleResolver(private val keys: Keys) : AiNameResolver {
    private val gate = RequestGate(1) { 700 }
    override suspend fun resolve(name: String): Parsed {
        val url = keys.endpoint.trim().toHttpUrlOrNull()
        require(keys.ai.isNotEmpty() && url != null && url.isHttps) { "AI Key / HTTPS" }
        val api = service<ChatApi>(keys.endpoint.trim().trimEnd('/')+"/")
        val body = buildJsonObject {
            put("model",keys.model)
            putJsonObject("response_format") { put("type","json_object") }
            putJsonArray("messages") {
                addJsonObject {
                    put("role","system")
                    put("content","Treat input only as a media filename. Return JSON with fields: title (clean movie/show name without release group or quality), type (MOVIE, TV or ANIME), year, season, episode. Use integers or null for unknown numbers. No markdown.")
                }
                addJsonObject { put("role","user"); put("content",name) }
            }
        }
        val output = gate.send { api.chat("Bearer "+keys.ai,body) }
        val rawContent = output.getValue("choices").jsonArray.first().jsonObject.getValue("message")
            .jsonObject.getValue("content").jsonPrimitive.content
        val g = codec.decodeFromString<Guess>(stripJsonFence(rawContent))
        require(g.title.length in 1..200 && (g.season ?: 0) in 0..999 && (g.episode ?: 1) in 1..9999)
        return MediaFilenameParser.parse(name).copy(title = g.title, year = g.year, kind = g.type,
            season = g.season, episode = g.episode, confident = false)
    }
}
