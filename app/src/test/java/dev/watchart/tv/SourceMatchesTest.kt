package dev.watchart.tv

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class SourceMatchesTest {
    private val stored = mutableMapOf<String, String>()
    private val movie = Film(null, "Дюна", Kind.Movie, 2021, tmdbId = 7, tmdbRating = 8.1)
    private val source = Film(507, movie.title, movie.kind, movie.year, rating = 7.8, imdbRating = 8.0)
    private val media = object : MediaCatalog {
        override suspend fun trending() = listOf(movie)
        override suspend fun search(query: String) = trending()
        override suspend fun details(film: Film) = film.copy(description = "TMDB")
    }
    private var calls = 0
    private fun catalog(result: suspend () -> List<Film>) = object : Catalog {
        override suspend fun search(query: String): List<Film> {
            calls++
            return result()
        }
        override suspend fun details(film: Film) = error("Unexpected details request")
    }
    private fun library() = Library(PlaybackSource { film, _ -> PlaybackTarget("https://test.invalid/${film.id}") })
        .apply { matches = SourceMatches(stored::get) { key, value -> stored[key] = value } }

    @Before fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun watchOnceThenReopenFromPersistentStore() {
        val plugin = catalog { listOf(source) }
        val first = library()
        val events = mutableListOf<String>()
        first.newTrace = { StartupTrace { events.add(it.substringAfter("event=")) } }
        first.select(movie, media)
        assertEquals(0, calls)
        first.watchFromCard(plugin, true)
        assertEquals(listOf("watch", "lookup", "source_ready", "movie_target"), events)
        events.clear()
        assertEquals("https://test.invalid/507", first.page?.url)
        val reopened = library()
        reopened.newTrace = first.newTrace
        reopened.select(movie, media)
        val film = requireNotNull(reopened.card).film
        assertEquals(507L, film.id)
        assertEquals("TMDB", film.description)
        assertEquals(movie.tmdbRating, film.tmdbRating)
        assertEquals(source.rating, film.rating)
        assertEquals(source.imdbRating, film.imdbRating)
        reopened.watchFromCard(plugin, false)
        assertEquals(listOf("start_over", "cache_hit", "source_ready", "movie_target"), events)
        assertEquals(false, reopened.page?.resume)
        assertEquals(1, calls)
        reopened.select(movie.copy(year = 1984), media)
        assertNull(reopened.card?.film?.id)
        reopened.enablePlugin(false)
        reopened.select(movie, media)
        assertNull(reopened.card?.film?.id)
        reopened.withSource(plugin) { fail("Disabled plugin") }
    }

    @Test fun sameTmdbNumberDifferentTypeAndSeasonsAction() {
        val model = library()
        model.select(movie, media)
        model.withSource(catalog { listOf(source) }) { model.watch() }
        model.back()
        model.back()
        model.select(movie.copy(kind = Kind.Series), media)
        assertNull(model.card?.film?.id)
        model.withSource(catalog { listOf(source.copy(kind = Kind.Series, id = 99)) }) { model.seasonsOpen = true }
        assertEquals(99L, model.card?.film?.id)
        assertTrue(model.seasonsOpen)
        assertNull(model.page)
        assertEquals(2, stored.size)
    }

    @Test fun ambiguousMissingAndNetworkFailuresRemainRetryable() {
        val model = library()
        model.select(movie, media)
        for (plugin in listOf(catalog { emptyList() }, catalog { listOf(source, source.copy(id = 9)) },
            catalog { throw IOException() })) {
            model.withSource(plugin) { fail("No match") }
            assertNotNull(model.card?.error)
            assertTrue(stored.isEmpty())
        }
        model.withSource(catalog { listOf(source) }) { model.watch() }
        assertNotNull(model.page)
    }

    @Test fun quickWatchDuringTmdbLoadingDoesNotLoseClick() {
        val pending = CompletableDeferred<Film>()
        val slow = object : MediaCatalog by media {
            override suspend fun details(film: Film) = pending.await()
        }
        val model = library()
        model.select(movie, slow)
        model.withSource(catalog { listOf(source) }) { model.watch() }
        pending.complete(movie)
        assertEquals("https://test.invalid/507", model.page?.url)
        assertEquals(507L, model.card?.film?.id)
        assertEquals(1, calls)
    }

    @Test fun duplicateClickAndBackDuringSearch() {
        val response = CompletableDeferred<List<Film>>()
        val plugin = catalog { response.await() }
        val model = library()
        model.select(movie, media)
        repeat(2) { model.withSource(plugin) { fail("Cancelled lookup") } }
        assertEquals(1, calls)
        model.back()
        response.complete(listOf(source))
        assertNull(model.card)
        assertTrue(stored.isEmpty())
    }
}
