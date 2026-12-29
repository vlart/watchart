package dev.watchart.tv

// Sources receive a catalog ID via Film, never the catalog credential.
fun interface PlaybackSource {
    fun resolve(film: Film, episode: EpisodeId?): PlaybackTarget?
}

data class EpisodeId(val season: Int, val number: Int)

data class PlaybackTarget(val url: String, val player: WebPlayer? = null)

data class WebPlayer(
    val viewer: String,
    val alternateViewer: String,
    val initialOrigin: String,
    val assetDirectory: String,
    val originCache: String
)

interface MediaPlugin : PlaybackSource {
    val id: String
    val name: String
    val keyBot: String
    val catalogSite: String
    fun catalog(token: () -> String): Catalog
}
