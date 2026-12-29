package dev.watchart.poiskkino

import dev.watchart.tv.*

object PoiskKinoPlugin : MediaPlugin {
    override val id = "poiskkino"
    override val name = "ПоискКино"
    override val keyBot = BuildConfig.KEY_BOT
    override val catalogSite = BuildConfig.CATALOG_SITE
    override fun catalog(token: () -> String): Catalog = PoiskKino(token)

    val player = WebPlayer(
        BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN,
        BuildConfig.PLAYER_ORIGIN, assetDirectory = "poiskkino",
        originCache = "interface" // Preserve previously verified origins on upgrade.
    )

    override fun resolve(film: Film, episode: EpisodeId?): PlaybackTarget? {
        if (film.problem != null) return null
        val template = when (film.kind) {
            Kind.Movie -> BuildConfig.FILM_URL
            Kind.Series -> BuildConfig.SERIES_URL
            Kind.Unknown -> return null
        }
        return PlaybackTarget(template.replace("{id}", film.id.toString()), player)
    }
}
