package dev.watchart.tv

import org.json.JSONObject

// One private store per plugin. Movie and TV IDs overlap in TMDB.
internal class SourceMatches(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit
) {
    private fun key(film: Film): String? {
        val id = film.tmdbId ?: return null
        if (id <= 0 || film.kind == Kind.Unknown || film.year == null) return null
        return "${film.kind.name}:$id:${film.year}"
    }

    fun restore(film: Film): Film {
        val raw = read(key(film) ?: return film) ?: return film
        val data = runCatching { JSONObject(raw) }.getOrNull() ?: return film
        val id = data.optLong("id").takeIf { it > 0 } ?: return film
        return film.copy(id = id, rating = data.optDouble("kp").takeIf { it > 0 && it <= 10 },
            imdbRating = data.optDouble("imdb").takeIf { it > 0 && it <= 10 })
    }

    fun save(film: Film) {
        if (film.problem != null) return
        write(key(film) ?: return, JSONObject().put("id", film.id)
            .put("kp", film.rating).put("imdb", film.imdbRating).toString())
    }
}
