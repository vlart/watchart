package dev.watchart.tv

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

data class EpisodePreview(
    val title: String?, val overview: String?, val still: String?, val minutes: Int?, val rating: Double?
)

interface MediaCatalog : Catalog {
    suspend fun previews(seriesId: Long, season: Int): Map<Int, EpisodePreview> = emptyMap()
    suspend fun trending(): List<Film>
}

internal class Tmdb(private val token: String) : MediaCatalog {
    private suspend fun request(path: String, query: String = "") = withContext(Dispatchers.IO) {
        val key = token.matches(Regex("[a-fA-F0-9]{32}"))
        val auth = if (key) "&api_key=$token" else ""
        val url = URL("https://api.themoviedb.org/3/$path?language=ru-RU$query$auth")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 9000
            connection.readTimeout = 12000
            if (!key) connection.setRequestProperty("Authorization", "Bearer $token")
            when (connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                401, 403 -> throw CatalogFailure("Проверьте ключ TMDB в настройках")
                429 -> throw CatalogFailure("Лимит TMDB исчерпан. Повторите позже")
                else -> throw CatalogFailure("TMDB временно недоступен")
            }
        } catch (_: JSONException) {
            throw CatalogFailure("Не удалось прочитать ответ TMDB")
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun previews(seriesId: Long, season: Int) =
        tmdbPreviews(request("tv/$seriesId/season/$season"), season)

    override suspend fun trending() = tmdbList(request("trending/all/week"))
    override suspend fun search(query: String) = tmdbList(request("search/multi",
        "&include_adult=false&query=" + URLEncoder.encode(query, "UTF-8")))

    override suspend fun details(film: Film): Film {
        val type = if (film.kind == Kind.Movie) "movie" else "tv"
        val data = request("$type/${requireNotNull(film.tmdbId)}")
        if (data.optLong("id") != film.tmdbId) throw CatalogFailure("Карточка TMDB не найдена")
        return tmdbDetails(film, data)
    }
}

internal fun tmdbDetails(film: Film, data: JSONObject): Film {
    val genres = data.optJSONArray("genres")
    val seasons = data.optJSONArray("seasons")
    val sizes = buildMap {
        if (film.kind == Kind.Series && seasons != null) for (i in 0 until seasons.length()) {
            val row = seasons.optJSONObject(i) ?: continue
            val number = row.optInt("season_number")
            val count = row.optInt("episode_count")
            if (number in 1..10000 && count in 1..100000) put(number, count)
        }
    }
    return film.copy(
        genres = List(genres?.length() ?: 0) { genres?.optJSONObject(it)?.text("name") }.filterNotNull().ifEmpty { film.genres },
        description = film.description ?: data.text("overview"),
        tmdbRating = data.optDouble("vote_average").takeIf { it > 0 && it <= 10 } ?: film.tmdbRating,
        seasons = sizes.ifEmpty { film.seasons })
}

private fun JSONObject.text(key: String) = (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

private fun JSONObject.image(key: String, size: String) =
    text(key)?.takeIf { it.matches(Regex("/[A-Za-z0-9_-]+\\.[a-zA-Z]+")) }
        ?.let { "https://image.tmdb.org/t/p/$size$it" }

internal fun tmdbPreviews(data: JSONObject, season: Int): Map<Int, EpisodePreview> = buildMap {
    val episodes = data.optJSONArray("episodes") ?: return@buildMap
    for (i in 0 until episodes.length()) {
        val row = episodes.optJSONObject(i) ?: continue
        val number = row.optInt("episode_number")
        if (row.optInt("season_number", -1) != season || number !in 1..100000) continue
        put(number, EpisodePreview(row.text("name"), row.text("overview"), row.image("still_path", "w780"),
            row.optInt("runtime").takeIf { it > 0 },
            row.optDouble("vote_average").takeIf { it > 0 && it <= 10 }))
    }
}

internal fun tmdbList(data: JSONObject): List<Film> {
    val results = data.optJSONArray("results") ?: throw CatalogFailure("Нет данных TMDB")
    return (0 until results.length()).mapNotNull { i ->
        val row = results.optJSONObject(i) ?: return@mapNotNull null
        if (row.optBoolean("adult")) return@mapNotNull null
        val movie = when (row.text("media_type")) {
            "movie" -> true
            "tv" -> false
            else -> return@mapNotNull null
        }
        val titleKey = if (movie) "title" else "name"
        val original = row.text("original_$titleKey")
        Film(id = null, tmdbId = row.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null,
            title = row.text(titleKey) ?: original ?: return@mapNotNull null, originalTitle = original,
            kind = if (movie) Kind.Movie else Kind.Series,
            year = row.text(if (movie) "release_date" else "first_air_date")?.take(4)?.toIntOrNull(),
            tmdbRating = row.optDouble("vote_average").takeIf { it > 0 && it <= 10 },
            description = row.text("overview"), poster = row.image("poster_path", "w500"),
            thumb = row.image("poster_path", "w342"), backdrop = row.image("backdrop_path", "w1280"))
    }
}

private fun Film.sourceCandidates(candidates: List<Film>, aliases: Boolean) =
    candidates.filter {
        it.problem == null && it.kind == kind && it.year == year &&
            (it.title.equals(title, true) || it.title.equals(originalTitle, true) ||
                (aliases && originalTitle != null && originalTitle.equals(it.originalTitle, true)))
    }

internal suspend fun Film.findSource(catalog: Catalog, useOriginal: Boolean): Film? {
    if (year == null) return null
    val original = originalTitle?.takeIf { useOriginal && it.isNotBlank() && !it.equals(title, true) }
    if (original != null) {
        val hits = sourceCandidates(catalog.search(original), true)
        if (hits.isNotEmpty()) return hits.singleOrNull()?.let { withSourceData(it) }
    }
    return matchSource(catalog.search(title), useOriginal)
}

internal fun Film.matchSource(candidates: List<Film>, aliases: Boolean = false): Film? {
    if (year == null) return null
    val match = sourceCandidates(candidates, aliases).singleOrNull() ?: return null
    return withSourceData(match)
}

private fun Film.withSourceData(match: Film) =
    copy(id = match.id, rating = match.rating, imdbRating = match.imdbRating,
        trailer = match.trailer, seasons = seasons.ifEmpty { match.seasons })
