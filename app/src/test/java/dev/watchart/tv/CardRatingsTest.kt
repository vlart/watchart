package dev.watchart.tv

import org.junit.Assert.*
import org.junit.Test

class CardRatingsTest {
    @Test fun localScoresOverrideOnlyTheirOwnSource() {
        val film = Film(471, "Die Hard", Kind.Movie, rating = 7.0, imdbRating = 8.0)
        val kp = Score(8.045, 12345)
        val imdb = Score(8.2, 1000000)
        assertEquals(CardRatings(kp, Score(8.0)), CardRatings(kp).forFilm(film))
        assertEquals(CardRatings(Score(7.0), imdb), CardRatings(imdb = imdb).forFilm(film))
        assertEquals(CardRatings(kp, imdb), CardRatings(kp, imdb).forFilm(film))
        assertEquals(CardRatings(), CardRatings().forFilm(Film(null, "TV", Kind.Series)))
    }

    @Test fun compactVoteCounts() {
        assertEquals("8.2", Score(8.2, 1234567).label(compact = true))
        assertEquals("8.2", Score(8.2).label())
        assertEquals("8.2 · 912", Score(8.2, 912).label())
        assertEquals("8.2 · 123 тыс.", Score(8.2, 123456).label())
        assertEquals("8.2 · 1.2 млн", Score(8.2, 1234567).label())
    }
}
