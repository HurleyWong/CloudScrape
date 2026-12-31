package com.cloudscrape.app.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Base64

internal fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(name: String) = get(name) as? JsonObject ?: JsonObject(emptyMap())

internal open class BridgeError(message: String, val mountId: Int? = null) : IllegalStateException(message)

internal class AliGrant(
    val refresh: String,
    val access: String = "",
    val nickname: String = "",
    val avatar: String = "",
)

internal fun validSegment(value: String) = value.isNotBlank() && value != "." && value != ".." &&
    value.none { it == '/' || it == '\\' || it.isISOControl() }

internal fun decodeJwtPayload(token: String): JsonObject? {
    val parts = token.split('.')
    if (parts.size != 3) return null
    return runCatching {
        val bytes = Base64.getUrlDecoder().decode(parts[1])
        codec.parseToJsonElement(bytes.decodeToString()) as? JsonObject
    }.getOrNull()
}

internal fun jwtSubject(token: String): String? =
    decodeJwtPayload(token)?.str("sub")?.takeIf { it.isNotBlank() }

internal fun jwtExpiryMillis(token: String, nowMillis: Long = System.currentTimeMillis()): Long {
    if (token.isBlank()) return 0L
    val expSeconds = decodeJwtPayload(token)?.str("exp")?.toLongOrNull()
    return if (expSeconds != null && expSeconds > 0L) expSeconds * 1000L else nowMillis + 7_000_000L
}
