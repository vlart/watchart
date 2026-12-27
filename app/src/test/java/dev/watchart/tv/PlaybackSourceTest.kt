package dev.watchart.tv

import org.junit.Assert.*
import org.junit.Test

class PlaybackSourceTest {
    private val series = Film(55, "Сериал", Kind.Series, trailer = "https://trailer.invalid/watch")
    private val episode = EpisodeId(3, 6)

    @Test fun builtInPlayerHandlesResumeAndExplicitEpisode() {
        val model = Library()
        model.resumePreview(series, true)
        val resume = requireNotNull(model.page)
        assertTrue(resume.resume && resume.series && resume.autoFullscreen)
        assertNotNull(resume.player)
        model.back()
        model.playEpisode(episode)
        val explicit = requireNotNull(model.page)
        assertEquals(resume.url, explicit.url)
        assertEquals(3, explicit.targetSeason)
        assertEquals(6, explicit.targetEpisode)
        assertFalse(explicit.resume)
        assertEquals(resume.player, explicit.player)
    }

    @Test fun alternativeSourceUsesItsOwnEpisodeLinksWithoutThePlayerBridge() {
        val model = Library(PlaybackSource { film, ep ->
            PlaybackTarget("https://second.invalid/${film.id}/${ep?.number ?: 0}")
        })
        model.resumePreview(series, true)
        assertEquals("https://second.invalid/55/0", model.page?.url)
        model.back()
        model.playEpisode(episode)
        assertEquals("https://second.invalid/55/6", model.page?.url)
        assertNull(model.page?.player)
        assertFalse(requireNotNull(model.page).autoFullscreen)
        model.back()
        model.trailer()
        assertEquals(series.trailer, model.page?.url)
        assertNull(model.page?.player)
    }

    @Test fun unavailableSourceKeepsCardAndHistory() {
        val model = Library(PlaybackSource { _, _ -> null })
        model.history.record(series, Progress(60.0, 1200.0, 3, 6, "Original"), true)
        val before = model.history.encode()
        model.resumePreview(series, true)
        assertNull(model.page)
        assertEquals(series, model.card?.film)
        assertNotNull(model.card?.error)
        assertEquals(before, model.history.encode())
    }
}
