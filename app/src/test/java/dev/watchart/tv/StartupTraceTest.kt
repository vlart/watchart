package dev.watchart.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class StartupTraceTest {
    @Test fun earlySeriesStartChecksTheSavedEpisodeBeforeAcceptingResume() {
        val page = Page("Series", "", series = true)
        val saved = Progress(486.0, 2586.0, 3, 6, "")
        assertEquals(true, page.canStartEarly(saved, offer = false, playing = false))
        assertEquals(true, Playback(page, saved) { _, _ -> }.waitingForEpisode)
        assertEquals(false, page.canStartEarly(saved.copy(ended = true), true, false))
        assertEquals(false, page.copy(series = false).canStartEarly(saved, false, false))
    }

    @Test fun retrySharesStartButHasItsOwnMilestones() {
        var time = 1_000_000L
        val events = mutableListOf<String>()
        val trace = StartupTrace({ time }) { events.add(it) }
        trace.mark("watch")
        time += 30_000_000
        val initial = trace.attempt(0)
        initial.mark("page_started")
        initial.mark("page_started")
        time += 12_000_000
        trace.attempt(1).mark("page_started")
        assertEquals(listOf(
            "run=1000000 attempt=0 ms=0 event=watch",
            "run=1000000 attempt=1 ms=30 event=page_started",
            "run=1000000 attempt=2 ms=42 event=page_started"
        ), events)
    }
}
