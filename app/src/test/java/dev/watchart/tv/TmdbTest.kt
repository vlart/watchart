package dev.watchart.tv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TmdbTest {
    private val movie = tmdbList(JSONObject("""{"results":[
        {"id":7,"media_type":"movie","title":"Дюна","original_title":"Dune",
            "release_date":"2021-09-15","vote_average":8,"poster_path":"/image.jpg"},
        {"id":8,"media_type":"person"},{"id":9,"media_type":"tv","name":"Сериал","adult":true}
    ]}""")).single()

    @Test fun seriesDetailsKeepRegularSeasonsAndSavedData() {
        val series = Film(12, "Сериал", Kind.Series, tmdbId = 10)
        val updated = tmdbDetails(series, JSONObject("""{"overview":"Описание","seasons":[
            {"season_number":0,"episode_count":4},{"season_number":1,"episode_count":24},
            {"season_number":2,"episode_count":0},{"season_number":3,"episode_count":22}]}"""))
        assertEquals(mapOf(1 to 24, 3 to 22), updated.seasons)
        assertEquals("Описание", updated.description)
        assertEquals(updated, tmdbDetails(updated, JSONObject()))
    }

    @Test fun catalogIdsCannotStartPlayback() {
        assertEquals(7L, movie.tmdbId)
        assertNull(movie.id)
        assertNull(installedPlugin.resolve(movie, null))
        assertNull(movie.rating)
        assertEquals(8.0, movie.tmdbRating)
        assertEquals("https://image.tmdb.org/t/p/w342/image.jpg", movie.thumb)
    }

    @Test fun onlyUniqueMatchOfSameTypeYearAndNameCanPlay() {
        val source = Film(123, "Dune", Kind.Movie, 2021)
        val other = listOf(source.copy(year = 1984), source.copy(kind = Kind.Series), source.copy(title = "Другой"))
        assertNull(movie.matchSource(other))
        assertNull(movie.matchSource(listOf(source, source.copy(id = 456))))
        val result = requireNotNull(movie.matchSource(other + source))
        assertEquals(123L, result.id)
        assertEquals("Дюна", result.title)
    }
}
