package dev.watchart.tv

import android.content.SharedPreferences
import androidx.core.content.edit
import java.net.URI

// Accept an origin only, never a playback URL, credentials or a wildcard.
internal fun playerOrigin(input: String): String? {
    val value = input.trim().removeSuffix("/").lowercase()
    if (!Regex("https://[a-z0-9.-]{1,253}(:[0-9]{1,5})?").matches(value)) return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (host.endsWith('.') || '.' !in host || host.split('.').any { it.length > 63 }) return null
    return when (uri.port) {
        -1, 443 -> "https://$host"
        in 1..65535 -> "https://$host:${uri.port}"
        else -> null
    }
}

// Only reuse an origin when it appears on the viewer. Never scan stored hosts.
internal class PlayerOrigins(private val prefs: SharedPreferences, private val fallback: String) {
    private val verified = prefs.getString("verifiedPlayers", prefs.getString("playerOrigin", null))
        .orEmpty().split(' ').mapNotNull(::playerOrigin).toMutableList()
    private val rejected = prefs.getStringSet("failedPlayers", emptySet()).orEmpty().mapNotNull {
        val time = it.substringBefore(' ').toLongOrNull() ?: return@mapNotNull null
        val host = playerOrigin(it.substringAfter(' ')) ?: return@mapNotNull null
        host to time
    }.toMap().toMutableMap()

    val current get() = verified.firstOrNull() ?: fallback

    fun allowed(host: String, now: Long = System.currentTimeMillis()): Boolean {
        val failed = rejected[host] ?: return true
        return now - failed !in 0 until 15 * 60_000L
    }

    fun record(host: String, connected: Boolean, now: Long = System.currentTimeMillis()) {
        if (connected && host == verified.firstOrNull()) return
        if (!connected && host !in verified && host != fallback) {
            rejected[host] = now
        } else if (connected) {
            rejected.remove(host)
            verified.remove(host)
            verified.add(0, host)
        } else return // A single failed title cannot invalidate a known player.
        prefs.edit {
            putString("verifiedPlayers", verified.take(8).joinToString(" "))
            putStringSet("failedPlayers", rejected.entries.sortedByDescending { it.value }.take(8)
                .map { "${it.value} ${it.key}" }.toSet())
            remove("playerOrigin")
            remove("pendingOrigin")
        }
    }
}

internal fun WebPlayer.secureViewer(url: String): String? {
    if (!url.startsWith("http://")) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val origin = playerOrigin("https://${uri.rawAuthority}") ?: return null
    if (origin != viewer && origin != alternateViewer) return null
    return "https://" + url.removePrefix("http://")
}
