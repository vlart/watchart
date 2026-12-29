package dev.watchart.tv

import dev.watchart.poiskkino.*

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlaybackTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun discoverVisiblePlayerWithoutGrantingAccess() {
        val viewer = "https://viewer.invalid"
        val player = "https://new.invalid"
        val found = mutableListOf<String>()
        val monitor = Playback(Page("Test", viewer, true, player = PoiskKinoPlugin.player), null, viewer, "https://old.invalid",
            suggest = { found.add(it) }) { _, _ -> }
        val top = """<style>body{margin:0}iframe{width:100vw;height:95vh;border:0}</style>
            <iframe style="display:none" src="https://advert.invalid/"></iframe>
            <iframe src="$player/"></iframe>"""
        val child = """<div class="allplay"><video></video><input data-allplay="seek"></div>
            <script>if (window.WatchartPlayback || window.WatchartDiscovery) document.body.innerHTML=''</script>"""
        lateinit var web: WebView
        ui.setContent {
            AndroidView(factory = { ctx ->
                WebView(ctx).apply {
                    web = this
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            val doc = if (request.isForMainFrame) top else child
                            return WebResourceResponse("text/html", "utf-8", doc.byteInputStream())
                        }
                    }
                    monitor.attach(this)
                    loadUrl("$viewer/")
                }
            })
        }
        ui.waitUntil(8000) { ui.runOnIdle { found.isNotEmpty() } }
        ui.runOnIdle {
            assertEquals(listOf(player), found)
            assertFalse(monitor.ready)
            monitor.close()
            web.stopLoading()
        }
    }

    // A silent two-origin fixture with the same control labels as the TV.
    // Fulfill every request locally, including any browser-generated requests.
    private fun trial(resume: Boolean, completed: Boolean = false, episode: Int = 1,
        target: Boolean = false, series: Boolean = true): String {
        val viewer = "https://viewer.invalid"
        val player = "https://player.invalid"
        val last = Progress(if (completed) 996.0 else 120.0, 1000.0,
            if (series) 1 else null, episode.takeIf { series }, "Test")
        val page = Page("Test", viewer, true, series = series, resume = resume, player = PoiskKinoPlugin.player,
            targetSeason = if (target) 2 else null, targetEpisode = if (target) 3 else null)
        var observed: Progress? = null
        val monitor = Playback(page, last, viewer, player) { value, _ -> observed = value }
        val html = """<!DOCTYPE html><meta charset="utf-8">
            <div class="allplay"><input data-allplay="seek" aria-valuenow="0" aria-valuemax="1000">
            <button data-allplay="next" onclick="choose('next')">Следующая серия</button></div>
            <div class="select"><span class="select__item-text">Сезон&nbsp;1</span>
                <button onclick="this.previousElementSibling.textContent=this.textContent">Сезон 2</button></div>
            <div class="select"><span id="episode" class="select__item-text">Серия 1</span>
                <button onclick="this.previousElementSibling.textContent=this.textContent">Серия&nbsp;3</button></div>
            <span class="select__item-text">Test</span>
            <div class="time_save ${if (completed) "hidden" else ""}">Вы остановились на 00:02:00
                <button class="time_save__btn" onclick="choose('resume')">Продолжить просмотр</button></div>
            <script>
            // Simulate playback while a stale resume prompt for a different episode remains visible.
            window.onmessage = e => {
                if (e.data === 'startSavedEpisode') {
                    // Simulate a matching cut that initially plays from the beginning.
                    const video = document.createElement('video')
                    Object.defineProperties(video, {
                        readyState: {value: 4}, paused: {value: false}, duration: {value: 1000},
                        currentTime: {value: 2, writable: true}
                    })
                    document.querySelector('.allplay').appendChild(video)
                    return
                }
                if (e.data !== 'play') return
                document.querySelector('input').setAttribute('aria-valuenow', '17')
                document.querySelector('.allplay').classList.add('allplay--playing')
            }
            function choose(name) {
                document.querySelector('.time_save').classList.add('hidden')
                document.querySelector('.allplay').classList.add('allplay--playing')
                if (name === 'next') document.querySelector('#episode').textContent = 'Серия 2'
                document.querySelector('input').setAttribute('aria-valuenow', name === 'next' ? '2' : '120')
                parent.postMessage(name, '$viewer')
            }
            </script>"""
        val top = """<!DOCTYPE html><title>ready</title>
            <script>window.onmessage = e => document.title = e.data</script>
            <iframe src="$player/"></iframe>"""
        lateinit var web: WebView
        ui.setContent {
            AndroidView(factory = { ctx ->
                WebView(ctx).apply {
                    web = this
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                            val doc = if (request.isForMainFrame) top else html
                            return WebResourceResponse("text/html", "utf-8", doc.byteInputStream())
                        }
                    }
                    monitor.attach(this)
                    loadUrl("$viewer/")
                }
            })
        }
        ui.waitUntil(8000) { ui.runOnIdle { web.progress == 100 && web.title == "ready" && web.hasWindowFocus() } }
        if (target) assertTrue(runBlocking { withContext(Dispatchers.Main) { monitor.chooseEpisode() } })
        runBlocking { withContext(Dispatchers.Main) { monitor.prepare(web) } }
        val localResume = series && resume && !completed
        val expected = resume && (!completed || episode == 1)
        if (localResume) assertTrue(runBlocking { withContext(Dispatchers.Main) { monitor.verifyEpisode() } })
        if (target || localResume) {
            val command = if (localResume) "startSavedEpisode" else "play"
            ui.runOnIdle {
                assertNull(observed)
                web.evaluateJavascript("""document.querySelector('iframe').contentWindow.postMessage('$command', '$player')""", null)
            }
        }
        if (target || expected) ui.waitUntil(4500) { ui.runOnIdle { observed != null } }
        else Thread.sleep(400)
        return ui.runOnIdle {
            if (target) {
                assertEquals(2, observed?.season)
                assertEquals(3, observed?.episode)
                assertEquals(17.0, observed!!.position, 0.0)
            } else if (expected) {
                assertEquals(if (completed) 2 else episode, observed?.episode)
                assertEquals(if (completed) 2.0 else 120.0, observed!!.position, 0.0)
            } else assertNull(observed)
            val result = web.title.orEmpty()
            monitor.close()
            result
        }
    }

    @Test fun explicitEpisodeSelection() { assertEquals("ready", trial(false, target = true)) }
    @Test fun resumeButtonReceivesEnter() { assertEquals("resume", trial(true, series = false)) }
    @Test fun seriesRestoresSavedEpisodeAndPosition() { assertEquals("ready", trial(true, episode = 3)) }
    @Test fun startOverIgnoresOffer() { assertEquals("ready", trial(false)) }
    @Test fun completedEpisodeUsesNext() { assertEquals("next", trial(true, true)) }
    @Test fun neverAdvanceAnUnrelatedEpisode() { assertEquals("ready", trial(true, true, 3)) }
}
