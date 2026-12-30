package dev.watchart.tv

import dev.watchart.poiskkino.*

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryTest {
    private val Film.watchUrl get() = PoiskKinoPlugin.resolve(this, null)?.url
    private val movie = Film(507, "Пример", Kind.Movie)
    private val example = object : Catalog {
        override suspend fun search(query: String) = when (query) {
            "пусто" -> emptyList()
            "сбой" -> throw IOException("private network error")
            else -> listOf(movie)
        }
        override suspend fun details(film: Film) = film.copy(description = "Описание")
    }

    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun pluginCardCanStartEpisodeWithoutTmdbOrSeasonRequest() {
        val series = movie.copy(kind = Kind.Series)
        val plugin = object : Catalog by example {
            override suspend fun details(film: Film) = parseFilm(JSONObject(
                """{"id":507,"isSeries":true,"seasonsInfo":[{"number":2,"episodesCount":3}]}"""))
        }
        val model = Library()
        model.select(series, plugin)
        val card = requireNotNull(model.card)
        assertNull(card.film.tmdbId)
        assertEquals(listOf(1, 2, 3), episodeNumbers(card.film.seasons.getValue(2), emptyList()))
        model.withSource(null) { model.playEpisode(EpisodeId(2, 3)) }
        val page = requireNotNull(model.page)
        assertEquals(2, page.targetSeason)
        assertEquals(3, page.targetEpisode)
    }

    @Test fun imdbRatingIsIndependentOfKinopoisk() {
        val film = parseFilm(JSONObject("""{"rating":{"imdb":8.2,"kp":7.3}}"""))
        assertEquals(8.2, film.imdbRating)
        assertEquals(7.3, film.rating)
        for (value in listOf(null, 0, -1, 11, "unknown")) {
            assertNull(parseFilm(JSONObject().put("rating", JSONObject().put("imdb", value))).imdbRating)
        }
    }

    @Test fun movieAndSeriesUseOnlyId() {
        assertEquals(BuildConfig.FILM_URL.replace("{id}", "507"), movie.watchUrl)
        val item = parseFilm(JSONObject("""{"id":76,"isSeries":true,"type":"anime"}"""))
        assertEquals(BuildConfig.SERIES_URL.replace("{id}", "76"), item.watchUrl)
        assertEquals(Kind.Series, parseFilm(JSONObject("""{"type":"tv-series"}""")).kind)
        assertEquals(Kind.Movie, parseFilm(JSONObject("""{"isSeries":false}""")).kind)
    }

    @Test fun catalogTemplatesEncodeUserInputOnce() {
        assertEquals(BuildConfig.SEARCH_URL.replace("{query}", "%D0%AF+%26%2B%3F%23"),
            searchUrl("Я &+?#"))
        assertEquals(BuildConfig.DETAILS_URL.replace("{id}", "507"), detailsUrl(507))
    }

    @Test fun ambiguousOrMissingTypeIsNotGuessed() {
        for (fields in listOf("{}", """{"type":"other"}""", """{"type":"anime"}""",
            """{"type":"movie","isSeries":true}""", """{"isSeries":"false"}""")) {
            val unknown = parseFilm(JSONObject(fields).put("id", 507))
            assertNull(unknown.watchUrl)
            assertNotNull(unknown.problem)
        }
    }

    @Test fun invalidId() {
        listOf("null", "-4", "0", "1.5", "\"507\"", "9223372036854775808").forEach {
            val film = parseFilm(JSONObject("""{"id":$it,"type":"movie"}"""))
            assertNull(film.watchUrl)
            assertNotNull(film.problem)
        }
    }

    @Test fun nullFieldsAndTrailers() {
        val film = parseSearch(JSONObject("""{"docs":[{"id":507,"name":null,"type":"movie",
            "alternativeName":"Example","rating":{"kp":0},"year":null,"poster":null,"genres":[]}]}
        """)).single()
        assertEquals("Example", film.title)
        assertNull(film.rating)
        assertNull(film.trailer)
        assertNull(film.poster)
        assertNull(film.description)
        val full = parseFilm(JSONObject("""{"name":"Пример","year":2023,"rating":{"kp":7.3},
            "genres":[{"name":"драма"}],"poster":{"url":"https://test.invalid/p.jpg"},
            "videos":{"trailers":[{},{"url":"javascript:void(0)"},{"url":"https://test.invalid/video"}]}}"""))
        assertEquals("Пример", full.title)
        assertEquals(listOf("драма"), full.genres)
        assertEquals(7.3, full.rating)
        assertEquals("https://test.invalid/video", full.trailer)
        assertEquals("https://test.invalid/p.jpg", full.thumb)
    }

    @Test fun openWatchAndReturnWithoutLosingSearch() {
        val model = Library()
        model.query = " Пример "
        model.search(example)
        val results = model.results as Results.Matches
        model.select(results.films.single(), example)
        assertEquals("Описание", model.card?.film?.description)
        model.watch()
        assertEquals(movie.watchUrl, model.page?.url)
        assertTrue(model.page!!.autoFullscreen)
        model.back()
        assertNull(model.page)
        assertNotNull(model.card)
        model.back()
        assertNull(model.card)
        assertSame(results, model.results)
        assertEquals("Пример", model.query)
        model.back()
        assertEquals(Results.Home, model.results)
    }

    @Test fun networkFailureAndNoResultsAreDistinct() {
        val model = Library()
        model.query = "пусто"
        model.search(example)
        assertEquals(Results.Matches(emptyList()), model.results)
        model.query = "сбой"
        model.search(example)
        assertTrue((model.results as Results.Error).message.startsWith("Нет связи"))
    }
}
