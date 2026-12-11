package com.kachat.app.services

import java.net.URI

/**
 * Whether pushes come from K's own push server (iOS 1c54aa68 `SharedDataManager.isBuiltInPushServer`,
 * audit 2026-12-10-6 S1). Who sent a 1:1 message, payment or tip is only the push server's word in a
 * push: 1:1 messages carry no sender signature. So a push names the sender only for K's own server;
 * with another one it says "New message" or "Received payment" until K has checked it.
 */
object PushServerIdentity {
    /** K's own push server, however it was typed: case, spaces, a trailing slash, http, https or no
     *  scheme, and the scheme's default port written out. */
    fun isBuiltIn(url: String?, builtIn: String = com.kachat.app.repository.AppSettingsRepository.DEFAULT_PUSH_INDEXER_URL): Boolean {
        val ours = normalized(builtIn) ?: return false
        return normalized(url.orEmpty()) == ours
    }

    /** "host[:port]/path", null when it can't be read or carries a user, query or fragment. */
    internal fun normalized(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        val lowered = value.lowercase()
        if (!lowered.startsWith("http://") && !lowered.startsWith("https://")) {
            if (value.contains("://")) return null
            value = "https://$value"
        }
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        val port = if (uri.port == -1) (if (scheme == "http") 80 else 443) else uri.port
        // http and https name the same server here; any other port is another server
        val portPart = if (port == 80 || port == 443) "" else ":$port"
        return host + portPart + uri.rawPath.orEmpty().trimEnd('/').lowercase()
    }
}
