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

    @Test fun oldSeriesUsesReverseIndexAndCachesDetailsWithoutChangingProgress() {
        val model = library()
        val series = Film(474700, "Бывает и хуже", Kind.Series)
        val progress = Progress(50.0, 1200.0, 1, 2, "Original")
        model.history.record(series, progress, true)
        model.localTmdbId = { assertEquals(series.id, it.id); 1422L }
        val tmdb = object : MediaCatalog by media {
            override suspend fun details(film: Film): Film {
                assertEquals(1422L, film.tmdbId)
                return film.copy(description = "Описание", seasons = mapOf(1 to 24))
            }
        }
        model.selectHistory(series, media = tmdb)
        val saved = History().apply { restore(model.history.encode()) }.continuing.single()
        assertEquals(series.copy(tmdbId = 1422, description = "Описание", seasons = mapOf(1 to 24)), saved.film)
        assertEquals(progress, saved.progress)
        model.localTmdbId = { error("Already mapped") }
        model.selectHistory(saved.film, media = object : MediaCatalog by media {
            override suspend fun details(film: Film): Film = throw IOException()
        })
        assertEquals(Card(saved.film, false), model.card)
        assertFalse(model.refreshingHistory)
    }

    @Test fun watchOnceThenReopenFromPersistentStore() {
        val plugin = catalog { listOf(source) }
        val first = library()
        val events = mutableListOf<String>()
        first.newTrace = { StartupTrace { events.add(it.substringAfter("event=")) } }
        first.select(movie, media)
        assertEquals(0, calls)
        first.watchFromCard(plugin, true)
        assertEquals(listOf("watch", "lookup", "fallback", "source_ready", "movie_target"), events)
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

    @Test fun indexHitPlaysWithoutCatalogAndKeepsTmdbMetadata() {
        val events = mutableListOf<String>()
        val model = library()
        model.newTrace = { StartupTrace { events.add(it.substringAfter("event=")) } }
        model.localId = { if (it.kind == Kind.Movie && it.tmdbId == 7L) 507L else null }
        model.select(movie, media)
        assertEquals("TMDB", model.card?.film?.description)
        model.watchFromCard(null, true)
        assertEquals("https://test.invalid/507", model.page?.url)
        assertTrue("index_hit" in events)
        assertTrue(stored.isEmpty())
    }

    @Test fun indexMissFallsBackAndCacheWinsOnReopen() {
        val model = library()
        model.localId = { null }
        model.select(movie, media)
        model.watchFromCard(catalog { listOf(source) }, true)
        assertEquals(1, calls)
        val reopened = library()
        reopened.localId = { error("Known match must skip index") }
        reopened.select(movie, media)
        assertEquals(507L, reopened.card?.film?.id)
        reopened.enablePlugin(false)
        reopened.select(movie, media)
        assertNull(reopened.card?.film?.id)
    }

    @Test fun quickWatchWhileIndexLoadsDoesNotSpendQuota() {
        val pending = CompletableDeferred<Long>()
        val model = library()
        model.localId = { pending.await() }
        model.select(movie, media)
        model.watchFromCard(catalog { emptyList() }, true)
        pending.complete(507L)
        assertEquals(0, calls)
        assertEquals("https://test.invalid/507", model.page?.url)
    }

    @Test fun labFallbackUsesOriginalAndStopsOnAmbiguity() {
        val show = Film(null, "Канк о кино", Kind.Series, 2026, tmdbId = 335981, originalTitle = "Cunk on Cinema")
        val result = show.copy(id = 15174966, title = "Cunk on Cinema", tmdbId = null)
        val queries = mutableListOf<String>()
        var response = listOf(result)
        val api = object : Catalog {
            override suspend fun search(query: String): List<Film> {
                queries += query
                return if (query == show.originalTitle) response else listOf(result.copy(title = show.title))
            }
            override suspend fun details(film: Film) = error("Unexpected details")
        }
        runTest {
            assertEquals(15174966L, show.findSource(api, true)?.id)
            assertEquals(listOf("Cunk on Cinema"), queries)
            response = listOf(result, result.copy(id = 5))
            assertNull(show.findSource(api, true))
            assertEquals(2, queries.size)
            response = emptyList()
            assertEquals(15174966L, show.findSource(api, true)?.id)
            assertEquals(listOf("Cunk on Cinema", "Канк о кино"), queries.takeLast(2))
        }
    }
}
