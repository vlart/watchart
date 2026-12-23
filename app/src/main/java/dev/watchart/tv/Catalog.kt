package dev.watchart.tv

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

enum class Kind(val label: String, val template: String?) {
    Movie("Фильм", BuildConfig.FILM_URL),
    Series("Сериал", BuildConfig.SERIES_URL),
    Unknown("Тип не указан", null)
}

internal fun searchUrl(query: String) =
    BuildConfig.SEARCH_URL.replace("{query}", URLEncoder.encode(query, "UTF-8"))

internal fun detailsUrl(id: Long) = BuildConfig.DETAILS_URL.replace("{id}", id.toString())

data class Film(
    val id: Long?,
    val title: String,
    val kind: Kind,
    val year: Int? = null,
    val rating: Double? = null,
    val poster: String? = null,
    val thumb: String? = null,
    val backdrop: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val trailer: String? = null,
    val seasons: Map<Int, Int> = emptyMap(),
    val imdbRating: Double? = null,
) {
    val problem: String? get() = when {
        id == null || id <= 0 -> "У этого результата нет корректного ID"
        kind == Kind.Unknown -> "Неизвестно, фильм это или сериал"
        else -> null
    }

    val watchUrl: String? get() =
        if (problem != null) null else kind.template?.replace("{id}", id.toString())
}

private fun JSONObject.text(key: String) =
    (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

private fun JSONObject.https(key: String) = text(key)?.takeIf {
    val uri = runCatching { URI(it) }.getOrNull()
    uri?.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null
}

private fun JSONObject.kind(): Kind {
    val flag = opt("isSeries") as? Boolean
    val fromType = when (text("type")) {
        "movie", "cartoon" -> false
        "tv-series", "animated-series" -> true
        else -> null
    }
    if (flag != null && fromType != null && flag != fromType) return Kind.Unknown
    return when (flag ?: fromType) {
        true -> Kind.Series
        false -> Kind.Movie
        null -> Kind.Unknown
    }
}

internal fun JSONObject.seasonSizes(): Map<Int, Int> {
    val list = optJSONArray("seasonsInfo") ?: return emptyMap()
    return buildMap {
        for (i in 0 until list.length()) {
            val season = list.optJSONObject(i) ?: continue
            val number = season.optInt("number")
            val count = season.optInt("episodesCount")
            if (number in 1..10000 && count in 1..100000) put(number, count)
        }
    }
}

internal fun parseFilm(json: JSONObject): Film = with(json) {
    val poster = optJSONObject("poster")
    val genres = optJSONArray("genres")
    val videos = optJSONObject("videos")?.optJSONArray("trailers")
    Film(
        seasons = seasonSizes(),
        trailer = videos?.let { list ->
            (0 until list.length()).firstNotNullOfOrNull { list.optJSONObject(it)?.https("url") }
        },
        id = (opt("id") as? Number)?.toString()?.toLongOrNull(),
        title = text("name") ?: text("alternativeName") ?: text("enName") ?: "Без названия",
        kind = kind(),
        year = optInt("year").takeIf { it in 1..9999 },
        rating = optJSONObject("rating")?.optDouble("kp")?.takeIf { it > 0 && it <= 10 },
        imdbRating = optJSONObject("rating")?.optDouble("imdb")?.takeIf { it > 0 && it <= 10 },
        poster = poster?.https("url") ?: poster?.https("previewUrl"),
        thumb = poster?.https("previewUrl") ?: poster?.https("url"),
        backdrop = optJSONObject("backdrop")?.https("url"),
        description = text("description") ?: text("shortDescription"),
        genres = List(genres?.length() ?: 0) { genres?.optJSONObject(it)?.text("name") }
            .filterNotNull().distinct()
    )
}

internal fun parseSearch(json: JSONObject): List<Film> {
    val docs = json.getJSONArray("docs")
    return List(docs.length()) { parseFilm(docs.getJSONObject(it)) }
}

interface Catalog {
    suspend fun search(query: String): List<Film>
    suspend fun details(film: Film): Film
    suspend fun seasons(film: Film): Map<Int, Int> = details(film).seasons
}

class CatalogFailure(val reason: String) : IOException()

class PoiskKino(private val token: () -> String) : Catalog {
    private suspend fun <T> request(address: String, decode: (JSONObject) -> T): T =
        withContext(Dispatchers.IO) {
            val url = URL(address)
            if (url.host.endsWith(".invalid", ignoreCase = true)) {
                throw CatalogFailure("Каталог не настроен. Укажите адреса в .env и пересоберите приложение")
            }
            val key = token()
            if (key.isBlank()) throw CatalogFailure("Добавьте ключ в настройках")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 9000
                connection.readTimeout = 12000
                connection.setRequestProperty("X-API-KEY", key)
                when (connection.responseCode) {
                    200 -> connection.inputStream.bufferedReader().use { decode(JSONObject(it.readText())) }
                    401 -> throw CatalogFailure("Проверьте ключ в настройках")
                    403, 429 -> throw CatalogFailure("Доступ ограничен или исчерпан лимит запросов")
                    404 -> throw CatalogFailure("Карточка не найдена")
                    else -> throw CatalogFailure("Каталог временно недоступен")
                }
            } catch (_: JSONException) {
                throw CatalogFailure("Не удалось прочитать ответ каталога")
            } finally {
                connection.disconnect()
            }
        }

    override suspend fun search(query: String) =
        request(searchUrl(query), ::parseSearch)

    override suspend fun seasons(film: Film): Map<Int, Int> {
        val id = film.id ?: return emptyMap()
        val url = BuildConfig.SEASONS_URL.replace("{id}", id.toString())
        if (URI(url).authority != URI(detailsUrl(id)).authority) return emptyMap()
        return request(url) { data ->
            val docs = data.getJSONArray("docs")
            val clean = org.json.JSONArray()
            for (i in 0 until docs.length()) {
                val row = docs.optJSONObject(i) ?: continue
                if (row.optLong("movieId") == id) clean.put(row)
            }
            JSONObject().put("seasonsInfo", clean).seasonSizes()
        }
    }

    override suspend fun details(film: Film) = request(detailsUrl(film.id
        ?: throw CatalogFailure("Не указан ID карточки"))) { data ->
        val full = parseFilm(data)
        if (full.id != film.id) throw CatalogFailure("ID карточки не совпадает")
        full.copy(
            title = if (data.text("name") == null) film.title else full.title,
            kind = when {
                !data.has("isSeries") && !data.has("type") -> film.kind
                film.kind != Kind.Unknown && full.kind != film.kind -> Kind.Unknown
                else -> full.kind
            },
            poster = full.poster ?: film.poster, backdrop = full.backdrop ?: film.backdrop,
            description = full.description ?: film.description,
            imdbRating = full.imdbRating ?: film.imdbRating,
            rating = full.rating ?: film.rating, year = full.year ?: film.year,
            seasons = full.seasons.ifEmpty { film.seasons },
            genres = full.genres.ifEmpty { film.genres }
        )
    }
}
