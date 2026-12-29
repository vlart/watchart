package dev.watchart.tv

import java.io.IOException
import org.json.JSONObject

enum class Kind(val label: String) {
    Movie("Фильм"), Series("Сериал"), Unknown("Тип не указан")
}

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
    val tmdbId: Long? = null,
    val tmdbRating: Double? = null,
    val originalTitle: String? = null,
) {
    val problem: String? get() = when {
        id == null || id <= 0 -> "У этого результата нет корректного ID"
        kind == Kind.Unknown -> "Неизвестно, фильм это или сериал"
        else -> null
    }
}

interface Catalog {
    suspend fun search(query: String): List<Film>
    suspend fun details(film: Film): Film
    suspend fun seasons(film: Film): Map<Int, Int> = details(film).seasons
}

class CatalogFailure(val reason: String) : IOException()

fun JSONObject.seasonSizes(): Map<Int, Int> {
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
