package dev.watchart.tv

import dev.watchart.poiskkino.*

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HistoryTest {
    private val film = Film(7, "Example", Kind.Series, 1990)
    private val progress = Progress(951.293465, 2799.15, 1, 2, "Original")

    @Test fun restoredCardOpensAndResumesWithoutCatalog() {
        val series = film.copy(description = "Описание", genres = listOf("Драма"), tmdbId = 42,
            rating = 7.1, imdbRating = 7.5, tmdbRating = 7.3, trailer = "https://example.org/video")
        val history = History().apply { record(series, progress, true) }
        val model = Library()
        model.history.restore(history.encode())
        val entry = historyEntries(model.history.items).single()
        model.selectHistory(entry.title.film, entry.episodeId)
        assertEquals(Card(series, false), model.card)
        assertEquals(EpisodeId(1, 2), model.selectedEpisode)
        model.selectHistory(model.history.continuing.single().film)
        assertNull(model.selectedEpisode)
        model.watchFromCard(null, resume = true)
        assertTrue(requireNotNull(model.page).resume)
    }

    @Test fun oldMovieCardNeedsOnlySavedIdForPlayback() {
        val model = Library()
        model.history.restore("""[{"id":7,"title":"Example","kind":"Movie","time":60,"length":900}]""")
        val saved = model.history.continuing.single()
        model.selectHistory(saved.film)
        assertEquals(Card(Film(7, "Example", Kind.Movie), false), model.card)
        model.watchFromCard(null, resume = true)
        assertTrue(requireNotNull(model.page).resume)
    }

    @Test fun removalBarWaitsBeforeFilling() {
        assertEquals(0f, holdFraction(0), 0f)
        assertEquals(0f, holdFraction(150), 0f)
        assertEquals(.5f, holdFraction(575), 0f)
        assertTrue(holdFraction(999) < 1f)
        assertEquals(1f, holdFraction(1000), 0f)
        assertEquals(1f, holdFraction(1200), 0f)
    }

    @Test fun hidingSeriesPreservesEveryEpisodeAcrossRestart() {
        val history = History()
        history.record(film, progress.copy(episode = 1, ended = true), true, 100)
        history.record(film, progress, true, 200)
        val before = history.items.single()
        history.hideFromContinue(7)
        val restored = History().apply { restore(history.encode()) }
        assertEquals(before.copy(hiddenFromContinue = true), restored.items.single())
        assertEquals(2, historyEntries(restored.items).size)
        assertTrue(restored.continuing.isEmpty())
        assertTrue(previewPlan(restored.items, emptyList()).cards.isEmpty())
        restored.record(film, progress.copy(position = 990.0), false, 300)
        assertEquals(2, restored.continuing.single().episodes.size)
    }

    @Test fun hiddenMovieCanStillBeRemovedFromHistory() {
        val history = History()
        history.record(film.copy(kind = Kind.Movie), progress.copy(episode = null, season = null), true)
        history.hideFromContinue(7)
        history.enable(false)
        history.enable(true)
        assertTrue(history.continuing.isEmpty())
        val entry = historyEntries(history.items).single()
        assertFalse(entry.done)
        history.removeEntry(entry)
        assertTrue(history.items.isEmpty())
    }

    @Test fun manualMarkPreservesResumeAndEpisodeState() {
        val history = History()
        history.record(film, progress, true)
        history.toggleWatched(film)
        val restored = History().apply { restore(history.encode()) }
        assertTrue(restored.continuing.isEmpty())
        assertTrue(historyEntries(restored.items).single().done)
        restored.toggleWatched(film)
        assertEquals(progress, restored.continuing.single().progress)
        assertFalse(historyEntries(restored.items).single().done)
    }

    @Test fun manualMarkWithoutPlayback() {
        val history = History()
        history.toggleWatched(film)
        history.restore(history.encode())
        assertNull(historyEntries(history.items).single().position)
        assertTrue(history.continuing.isEmpty())
        history.toggleWatched(film)
        assertTrue(history.items.isEmpty())
        history.enable(false)
        history.toggleWatched(film)
        assertTrue(history.items.isEmpty())
    }

    @Test fun persistenceAndRemoval() {
        val history = History()
        history.record(film, progress, false)
        history.record(film.copy(id = 8), progress, true)
        history.record(film, progress.copy(position = 959.75), true)
        val read = History().apply { restore(history.encode()) }
        assertEquals(listOf(7L, 8L), read.items.map { it.film.id })
        assertEquals(progress.copy(position = 959.75), read.items.first().progress)
        assertEquals("15:59", read.items.first().progress!!.clock)
        read.remove(7)
        assertEquals(8L, read.items.single().film.id)
        read.clear()
        assertTrue(read.items.isEmpty())
    }

    @Test fun periodicWritesAndPause() {
        val history = History()
        history.record(film, progress, false, 100)
        history.record(film, progress.copy(position = 955.0), false, 1000)
        assertEquals(progress, history.items.single().progress)
        history.record(film, progress.copy(position = 957.0), true, 1100)
        assertEquals(957.0, history.items.single().progress!!.position, 0.0)
        history.record(film, progress.copy(episode = 3), false, 1400)
        assertEquals(3, history.items.single().progress!!.episode)
    }

    @Test fun ignoreInvalidAndUnloadedPositions() {
        assertNull(Progress.read(JSONObject()))
        assertNull(Progress.read(progress.copy(duration = 0.0).json()))
        assertNull(Progress.read(progress.copy(position = 0.0).json()))
        assertNull(Progress.read(progress.copy(position = 3000.0).json()))
        assertFalse(progress.complete)
        assertTrue(progress.copy(position = 5603.54, duration = 5643.58).complete)
        assertEquals("1:33:23", progress.copy(position = 5603.54).clock)
        assertTrue(History().apply { restore("invalid") }.items.isEmpty())
    }

    @Test fun retainAllCatalogIds() {
        val history = History()
        for (id in 1L..45L) history.record(film.copy(id = id), progress, true)
        assertEquals(45, History().apply { restore(history.encode()) }.continuing.size)
        assertEquals(1L, history.items.last().film.id)
        history.record(film.copy(id = null), progress, true)
        assertEquals(45L, history.items.first().film.id)
    }

    @Test fun pauseRecordingAndRestore() {
        val h = History()
        h.record(film, progress, true)
        h.enable(false)
        h.record(film, progress.copy(position = 1800.0), true)
        h.record(film.copy(id = 9), progress, true)
        assertTrue(h.continuing.isEmpty())
        assertEquals(progress, h.items.single().progress)
        h.enable(true)
        assertEquals(7L, h.continuing.single().film.id)
        h.clear()
        assertTrue(h.continuing.isEmpty())
    }

    @Test fun completedEpisodeWithSuccessorRemainsAvailable() {
        val h = History()
        val ended = progress.copy(ended = true, hasNext = true)
        h.record(film, ended, true)
        h.record(film.copy(id = 8, kind = Kind.Movie), ended, true)
        h.record(film.copy(id = 9), ended.copy(hasNext = false), true)
        val restored = History().apply { restore(h.encode()) }
        assertEquals(3, restored.items.size)
        assertTrue(restored.continuing.single().nextEpisode)
        assertEquals(7L, restored.continuing.single().film.id)
    }

    @Test fun syncMigratesPinnedCardAndRemovesStaleAndDuplicateRows() {
        val newest = Watched(film, progress, 300)
        val older = Watched(film.copy(id = 8), progress, 200)
        val finished = Watched(film.copy(id = 9), progress.copy(ended = true), 100)
        val old = listOf(1L to "watchart.preview.single", 2L to "watchart.resume.8",
            3L to "watchart.resume.8", 4L to "watchart.resume.9")
        val plan = previewPlan(listOf(newest, older, finished), old)
        assertEquals(listOf(1L,2L,4L), plan.remove)
        assertEquals(listOf(null,3L), plan.cards.map { it.oldId })
        assertEquals(listOf(2,1), plan.cards.map { it.weight })
        assertEquals(old.map { it.first }, previewPlan(emptyList(),old).remove)
    }

    @Test fun seasonsFromCatalogAndLegacyProgress() {
        val data = JSONObject("""{"id":7,"name":"Series","type":"tv-series","seasonsInfo":[
            {"number":2,"episodesCount":4},{"number":1,"episodesCount":3},{"number":0,"episodesCount":2}]}""")
        val series = parseFilm(data)
        val legacy = Watched(series, progress, 100).json().apply { remove("episodes") }
        val h = History().apply { restore("[$legacy]") }
        val item = h.items.single()
        assertEquals(mapOf(1 to 3, 2 to 4), item.film.seasons)
        assertEquals(listOf(1, 2, 3, 4), episodeNumbers(4, emptyList()))
        assertEquals(listOf(1, 2, 3, 7), episodeNumbers(2, listOf(7, 1, 3)))
        assertEquals(listOf(2, 5), episodeNumbers(0, listOf(5, 2)))
        assertEquals(setOf(EpisodeId(1,2)),item.episodes.keys)
        assertEquals(progress,item.episodes[EpisodeId(1,2)]?.progress)
    }

    @Test fun deletingMiddleEpisodePreservesOtherEpisodesAcrossRestart() {
        val history = History()
        for (n in 1..3) history.record(film, progress.copy(episode = n, ended = true), true, n.toLong())
        history.removeEntry(historyEntries(history.items)[1])
        history.restore(history.encode())
        assertEquals(listOf(3, 1), historyEntries(history.items).map { it.position?.episode })
        assertTrue(historyEntries(history.items).all { it.done })
        assertEquals(3, history.items.single().progress?.episode)
    }

    @Test fun deletingLatestEpisodeRestoresPreviousSeasonAndResumeOrder() {
        val history = History()
        history.record(film, progress, true, 100)
        history.record(film.copy(id = 8), progress, true, 200)
        history.record(film, progress.copy(season = 2), true, 300)
        history.removeEntry(historyEntries(history.items).first())
        history.restore(history.encode())
        assertEquals(listOf(8L, 7L), history.continuing.map { it.film.id })
        assertEquals(progress, history.continuing.last().progress)
        assertEquals(setOf(EpisodeId(1, 2)), history.items.last().episodes.keys)
        history.removeEntry(historyEntries(history.items).last())
        assertEquals(8L, history.items.single().film.id)
    }

    @Test fun independentEpisodeProgressAndHistoryOrder() {
        val h = History()
        h.record(film, progress.copy(ended = true), true, 100)
        h.record(film, progress.copy(season = 2), true, 200)
        h.record(film, progress.copy(position = 60.0), true, 300)

        val restored = History().apply { restore(h.encode()) }
        val item = restored.items.single()
        assertEquals(2,item.episodes.size)
        assertTrue(item.episodes.getValue(EpisodeId(1,2)).watched)
        assertFalse(item.episodes.getValue(EpisodeId(2,2)).watched)
        assertEquals(listOf(1,2), historyEntries(restored.items).map { it.position?.season })
        assertEquals(60.0,item.progress!!.position,0.0)

        restored.remove(7)
        restored.record(film,progress,true)
        assertEquals(1,restored.items.single().episodes.size)
    }
}
