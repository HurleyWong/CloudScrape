package com.cloudscrape.app.data

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Only a public client ID belongs in a mobile build. The verifier never leaves the
 * encrypted store except for the code exchange with the registered authorization server. */
@Serializable
data class MobileAuthorization(val client: String, val state: String, val verifier: String, val started: Long) {
    companion object {
        const val REDIRECT = "com.cloudscrape.app://oauth/alipan"
        const val SESSION = "oauth.pkce.pending"
        const val PACKAGE = "com.alicloud.databox"
        private const val TIMEOUT = 600_000L
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val random = SecureRandom()
        private fun nonce() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))

        fun start(client: String, now: Long = System.currentTimeMillis()): MobileAuthorization {
            require(client.isNotBlank())
            return MobileAuthorization(client,nonce(),nonce(),now)
        }
    }

    fun requestUrl(): String {
        val challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return AliyunDriveClient.authorization(client,REDIRECT,state,challenge)
    }

    fun code(url: String, expectedClient: String, now: Long = System.currentTimeMillis()): String? {
        if (client.isEmpty() || client != expectedClient || (now-started) !in 0..TIMEOUT || !url.startsWith("$REDIRECT?")) return null
        return runCatching {
            val uri = URI(url)
            if (uri.rawFragment != null) return null
            val params = uri.rawQuery.split('&').map {
                URLDecoder.decode(it.substringBefore('='),"UTF-8") to URLDecoder.decode(it.substringAfter('=',""),"UTF-8")
            }
            if (params.singleOrNull { it.first=="state" }?.second != state || params.any { it.first=="error" }) return null
            params.singleOrNull { it.first=="code" }?.second?.takeIf { it.isNotBlank() && it.length <= 4096 }
        }.getOrNull()
    }
}
