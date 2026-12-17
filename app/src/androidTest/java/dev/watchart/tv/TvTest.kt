package dev.watchart.tv

import android.content.*
import android.view.*
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TvTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val film = Film(507, "На орбите", Kind.Movie, 2025, 8.4, genres = listOf("фантастика"))
    private val fake = object : Catalog {
        override suspend fun search(query: String) = listOf(film, film.copy(id = 8, title = "Север"))
        override suspend fun details(film: Film) =
            film.copy(description = "Два путешественника встречают рассвет на орбите.",
                trailer = "https://test.invalid/trailer")
    }

    private fun key(code: Int) {
        inst.sendKeyDownUpSync(code)
        inst.waitForIdleSync()
        ui.waitForIdle()
    }

    @Test fun submitSearchFromKeyboard() {
        val model = Library()
        ui.setContent { Watchart(model, fake, true) {} }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNode(hasSetTextAction()).assertIsFocused().performTextInput("На")
        ui.runOnIdle { assertEquals("На", model.query) }
        ui.onNode(hasSetTextAction()).performImeAction()
        ui.onNodeWithText("На орбите").assertIsFocused()
    }

    @Test fun searchSelectAndBackWithRemote() {
        // Keep the system keyboard out of this test: it handles Back independently.
        val model = Library().apply { query = "На" }
        ui.setContent { Watchart(model, fake, true) {} }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithContentDescription("Голосовой поиск").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithText("Найти").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("На орбите").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithText("Север").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Смотреть").assertIsFocused()
        ui.onNodeWithText("Трейлер").assertIsDisplayed()
        ui.onNodeWithText("Север").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Север").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Идеи для поиска").assertIsDisplayed()
    }

    @Test fun noKeyAndUnknownTitle() {
        val model = Library()
        val invalid = object : Catalog {
            override suspend fun search(query: String) =
                listOf(Film(33, "Загадка", Kind.Unknown))
            override suspend fun details(film: Film) = film
        }
        var stored = false
        ui.setContent { Watchart(model, invalid, false) { stored = it.isNotEmpty() } }
        ui.onNodeWithText("Дюна").performClick()
        ui.onNodeWithText("Настройки").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNode(hasSetTextAction()).performTextInput("dummy")
        ui.onNode(hasSetTextAction()).performImeAction()
        ui.runOnIdle { assertTrue(stored) }
        ui.onNodeWithText("Загадка").performClick()
        ui.onNodeWithText("Неизвестно, фильм это или сериал").assertIsDisplayed()
        ui.onNodeWithText("Смотреть").assertDoesNotExist()
        ui.onNodeWithText("Трейлер").assertDoesNotExist()
        ui.onNodeWithText("Описание пока недоступно").assertIsDisplayed()
        ui.onNodeWithText("Назад").assertIsFocused()
    }

    @Test fun savingHintsPreservesTheExistingKey() {
        val model = Library().apply { settings = true }
        var hints = true
        ui.setContent {
            Watchart(model, fake, true, saveHints = { hints = it }) { fail("Unexpected API key change") }
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Показывать подсказки").assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Показывать подсказки").assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Сохранить").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.runOnIdle {
            assertFalse(hints)
            model.settings = true
        }
        ui.onNodeWithText("Показывать подсказки").assertIsOff()
        ui.onNodeWithText("Удалить ключ").assertIsDisplayed()
    }

    @Test fun externalIntentAndMissingBrowser() {
        var sent: Intent? = null
        val handler = object : ContextWrapper(ui.activity) {
            override fun startActivity(intent: Intent) { sent = intent }
        }
        val url = film.watchUrl!!
        assertNull(openExternal(handler, url))
        assertEquals(Intent.ACTION_VIEW, sent?.action)
        assertEquals(url, sent?.dataString)
        val missing = object : ContextWrapper(ui.activity) {
            override fun startActivity(intent: Intent) { throw ActivityNotFoundException() }
        }
        ui.setContent {
            Browser(Page("Проверка", "about:blank"), {}) { _, link -> openExternal(missing, link) }
        }
        ui.onNodeWithText("Внешний браузер").performClick()
        ui.onNodeWithText("На телевизоре нет браузера для этой ссылки").assertIsDisplayed()
    }

    @Test fun playerWithPercentageHeightFillsWebView() {
        // An explicit pixel height would hide the WebView WRAP_CONTENT bug.
        val html = """<!doctype html><style>
            html,body,iframe {display:block;margin:0;border:0;width:100%;height:100%}
            body {background:#2a3440}
            </style><iframe srcdoc="<body style='background:#00ff00'>"></iframe>"""
        val data = android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
        ui.setContent { Browser(Page("Проверка", "data:text/html;base64,$data"), {}) }
        val web = ui.runOnIdle { requireNotNull(findBrowser(ui.activity.window.decorView)) }
        ui.waitUntil(10000) { ui.runOnIdle { web.progress == 100 && web.width > 0 && web.height > 0 } }
        val bounds = ui.runOnIdle {
            val location = IntArray(2)
            web.getLocationOnScreen(location)
            Triple(location[0] + web.width / 2, location[1], web.height)
        }
        val (x, y, height) = bounds
        ui.waitUntil(10000) {
            val screen = inst.uiAutomation.takeScreenshot()
            try {
                listOf(1, 5, 9).all { step ->
                    val pixel = screen.getPixel(x, y + height * step / 10)
                    android.graphics.Color.green(pixel) > 200 && android.graphics.Color.red(pixel) < 50
                }
            } finally { screen.recycle() }
        }
    }

    @Test fun playerShortcutOkAndDirectBack() {
        // A local, silent test video. No remote page, requests or script injection.
        val fixture = """<!doctype html><body><div id="player">
            <video muted playsinline></video>
            <button style="position:absolute;left:1.04vw;top:1.04vw;width:9.375vw;height:3.65vw;
                background:#23282f;border:none" onclick="list=true;document.title='list'">audio</button></div>
            <script>
            const v = document.querySelector('video')
            const c = document.createElement('canvas')
            const ctx = c.getContext('2d')
            v.srcObject = c.captureStream(10)
            setInterval(() => ctx.fillRect(0,0,100,100), 100)
            const controls = document.querySelector('button')
            v.onplaying = () => {
                controls.style.visibility = 'hidden'
                document.title = "playing"
            }
            v.onpause = () => document.title = "paused"
            let list = false, row = 1
            document.addEventListener('mousemove', () => {
                controls.style.visibility = 'visible'
            })
            document.addEventListener('keydown', event => {
                if (event.key === 'f') document.getElementById('player').requestFullscreen()
                if (event.key === ' ') {
                    event.preventDefault()
                    v.paused ? v.play() : v.pause()
                }
                if (event.key === 'Tab') {
                    event.preventDefault()
                    if (list) document.title = "list"
                }
                if (list && event.key === 'ArrowDown') {
                    event.preventDefault()
                    document.title = "row " + (++row)
                }
                if (event.key === 'Escape' && list) {
                    event.preventDefault()
                    list = false
                    document.title = "cancel"
                }
                if (event.key === 'Enter') {
                    event.preventDefault()
                    list = !list
                    document.title = list ? "list" : "selected " + row
                }
            })</script></body>"""
        val data = android.util.Base64.encodeToString(fixture.toByteArray(), android.util.Base64.NO_WRAP)
        val closed = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            if (!closed.value) Browser(Page("Тест", "data:text/html;base64,$data", true), { closed.value = true })
        }
        val web = ui.runOnIdle { requireNotNull(findBrowser(ui.activity.window.decorView)) }
        ui.onNodeWithText("Внешний браузер").assertDoesNotExist()
        ui.waitUntil(10000) { ui.runOnIdle {
            val root = ui.activity.window.decorView
            val overlay = root.findFocus()
            overlay != null && overlay !== web && overlay.width == root.width && overlay.height == root.height
        } }
        fun expectTitle(value: String) {
            ui.waitUntil(5000) { ui.runOnIdle { web.title == value } }
        }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playing")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("paused")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playing")
        Thread.sleep(480)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("list")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        expectTitle("row 2")
        Thread.sleep(4400)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("selected 2")
        ui.onNodeWithText("Выбор меню", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("paused")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        Thread.sleep(4200)
        ui.onNodeWithText("Выбор кнопки", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playing")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Выбор кнопки", substring = true).assertIsDisplayed()
        Thread.sleep(4450)
        ui.onNodeWithText("Выбор кнопки", substring = true).assertDoesNotExist()
        key(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertTrue(closed.value) }
        ui.runOnIdle { assertNull(findBrowser(ui.activity.window.decorView)) }
    }

    @Test fun seriesMenuTargetsTopControlsAndKeepsArrowFocus() {
        val html = """<!doctype html><body><div id="player">
            <style>button {position:absolute;top:1.04vw;width:9.375vw;height:3.65vw;border:none;background:#23282f}</style>
            <button style="left:1.04vw">season</button><button style="left:11.46vw">episode</button>
            <button style="left:21.88vw">audio</button></div>
            <script>
            let field, row
            document.querySelectorAll('button').forEach(b => b.onclick = () => {
                if (field === b.textContent) {
                    field = null
                    document.title = "cancel"
                } else {
                    field = b.textContent
                    row = 0
                }
            })
            document.addEventListener('keydown', e => {
                e.preventDefault()
                if (e.key === 'f') document.getElementById('player').requestFullscreen()
                if (e.key === 'Tab' || e.key === 'ArrowDown') document.title = field + (++row)
                if (e.key === 'Escape') document.exitFullscreen()
                if (e.key === 'Enter') document.title = "confirmed " + field + row
                if (e.key === ' ') document.title = "playback"
            })</script></body>"""
        val data = android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
        ui.setContent { Browser(Page("Сериал", "data:text/html;base64,$data", true, series = true), {}, showHints = false) }
        val web = ui.runOnIdle { requireNotNull(findBrowser(ui.activity.window.decorView)) }
        ui.waitUntil(10000) { ui.runOnIdle {
            val root = ui.activity.window.decorView
            val focus = root.findFocus()
            focus != null && focus !== web && focus.width == root.width && focus.height == root.height
        } }
        fun expectTitle(value: String) {
            try {
                ui.waitUntil(4000) { ui.runOnIdle { web.title == value } }
            } catch (e: ComposeTimeoutException) {
                assertEquals(value, ui.runOnIdle { web.title?.take(64) })
            }
        }
        key(KeyEvent.KEYCODE_DPAD_UP)
        for (name in listOf("season", "episode", "audio")) {
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            expectTitle(name + "1")
            ui.onNodeWithText("Выбор пункта", substring = true).assertDoesNotExist()
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            expectTitle(name + "2")
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            if (name == "audio") {
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                expectTitle("confirmed audio2")
            } else {
                key(KeyEvent.KEYCODE_BACK)
                expectTitle("cancel")
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playback")
    }

    // In this player Escape can exit fullscreen even with a dropdown open.
    // A source change also moves keyboard focus to Play after a network delay.
    private fun openSeriesPlayer(): WebView {
        val html = """<!doctype html><body><div id="player">
            <style>
                button {position:absolute;top:1.04vw;width:9.375vw;height:3.65vw;border:none;background:#23282f}
                #play {position:absolute;left:1vw;bottom:1vw;width:3.4vw;height:3.4vw}
                #play:focus {background:#00b2ff}
            </style>
            <button style="left:1.04vw">season</button>
            <button style="left:11.46vw">episode</button>
            <button style="left:21.88vw">audio</button>
            <div id="play" tabindex="0"></div><div tabindex="0"></div></div>
            <script>
            const play = document.getElementById('play')
            let active = null
            document.getElementById('player').addEventListener('click', event => {
                if (event.clientY < innerHeight * .9) return
                const x = event.clientX / innerWidth
                if (x > .77 && x < .81) document.title = 'previous'
                if (x > .81 && x < .85) document.title = 'next'
            })
            document.querySelectorAll('button').forEach(b => b.onclick = () => {
                active = active ? null : b.textContent
                document.title = active || "cancelled"
            })
            document.addEventListener('keydown', e => {
                if (e.key === 'f') document.getElementById('player').requestFullscreen()
                if (e.key === 'Escape') document.exitFullscreen()
                if (!active && e.key.startsWith('Arrow')) document.title = e.key
                if (active && e.key === 'Tab') e.preventDefault()
                if (active && e.key === 'Enter') {
                    e.preventDefault()
                    document.title = 'selected ' + active
                    active = null
                    setTimeout(() => {
                        play.focus()
                        let flashed = false
                        const until = performance.now() + 500
                        function observe() {
                            if (getComputedStyle(play).backgroundColor === 'rgb(0, 178, 255)') flashed = true
                            if (performance.now() < until) requestAnimationFrame(observe)
                            else document.title = flashed ? 'Play flashed' : 'No flash'
                        }
                        requestAnimationFrame(observe)
                    }, 1300)
                }
            })
            </script></body>"""
        return openTestPlayer(html, true)
    }

    private fun openTestPlayer(html: String, series: Boolean): WebView {
        val data = android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
        val closed = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            if (!closed.value) Browser(Page("Сериал", "data:text/html;base64,$data", true, series = series),
                { closed.value = true })
        }
        val web = ui.runOnIdle { requireNotNull(findBrowser(ui.activity.window.decorView)) }
        ui.waitUntil(10000) { ui.runOnIdle {
            val root = ui.activity.window.decorView
            val focus = root.findFocus()
            focus != null && focus !== web && focus.width == root.width && focus.height == root.height
        } }
        return web
    }

    private fun openSkipPlayer(series: Boolean): WebView {
        // This is a local player fixture. The skip button is separate from the toolbar.
        val html = """<!doctype html><meta charset="utf-8"><div id="player">
            <style>
                #player {background:black}
                #skip {position:absolute;right:1.04vw;bottom:6.25vw;width:15.68vw;height:3.44vw;
                    border:0;border-radius:.52vw;background:#23282f;color:white;font:bold 1.3vw sans-serif}
            </style>
            <button id="skip">Пропустить заставку</button>
            </div><script>
            const skip = document.getElementById("skip")
            skip.onclick = () => { skip.hidden = true; document.title = "skipped" }
            document.getElementById("player").onclick = e => {
                if (e.target !== skip) document.title = "missed"
            }
            document.addEventListener("keydown", e => {
                if (e.key === 'f') document.getElementById('player').requestFullscreen()
                if (e.key === 'u') { skip.hidden = true; document.title = 'expired' }
                if (e.key === 'ArrowRight') document.title = 'seek'
                if (e.key === ' ') { e.preventDefault(); document.title = 'pause' }
            })
            </script>"""
        val web = openTestPlayer(html, series)
        // Allow the loading cover to fade before the first frame is sampled.
        Thread.sleep(450)
        return web
    }

    @Test fun skipRechecksTheButtonBeforeTapping() {
        val web = openSkipPlayer(series = false)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2500) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_U)
        // Wait until the button has disappeared from the page, before the periodic check.
        ui.waitUntil(1500) { ui.runOnIdle { web.title == "expired" } }
        Thread.sleep(90)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(2000) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isEmpty() }
        Thread.sleep(200)
        assertEquals("expired", ui.runOnIdle { web.title })
    }

    @Test fun movieSkipIntroWithRemote() {
        val web = openSkipPlayer(series = false)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2500) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(2500) { ui.runOnIdle { web.title == "skipped" } }
        ui.onNodeWithText("Пропустить заставку", substring = true).assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2500) { ui.runOnIdle { web.title == "seek" } }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(2500) { ui.runOnIdle { web.title == "pause" } }
    }

    @Test fun seriesSkipIntroWithRemote() {
        val web = openSkipPlayer(series = true)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "skipped" } }
    }

    @Test fun skipFromPlayCanBeCancelled() {
        val web = openSkipPlayer(series = true)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        ui.waitUntil(2500) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        ui.onNodeWithText("Выбор кнопки", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(2500) { ui.runOnIdle { web.title == "pause" } }
    }

    @Test fun expiredIntroCannotBeClicked() {
        val web = openSkipPlayer(series = true)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2500) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_U)
        ui.waitUntil(2000) { ui.runOnIdle { web.title == "expired" } }
        ui.waitUntil(2000) { ui.onAllNodesWithText("Пропустить заставку", substring = true)
            .fetchSemanticsNodes().isEmpty() }
        assertEquals("expired", ui.runOnIdle { web.title })
    }

    @Test fun timelineAndEpisodeButtonsWithRemote() {
        val web = openSeriesPlayer()
        fun expectTitle(title: String) {
            ui.waitUntil(3000) { ui.runOnIdle { web.title == title } }
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        // A rapid Down, Right, OK is queued while the toolbar is fading in.
        ui.waitUntil(3000) {
            ui.onAllNodesWithText("Перемотка", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Перемотка", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        expectTitle("ArrowLeft")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        expectTitle("ArrowRight")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("previous")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("next")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("season")
    }

    @Test fun recoverFullscreenFocusAfterClosingMenu() {
        val web = openSeriesPlayer()
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "season" } }
        key(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "cancelled" } }
        // Chromium can return Android focus to the parent after a Tab.
        val fullScreen = ui.runOnIdle {
            val view = requireNotNull(ui.activity.window.decorView.findFocus())
            assertNotSame(web, view)
            view.clearFocus()
            view
        }
        ui.waitUntil(2000) { ui.runOnIdle { fullScreen.hasFocus() } }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "episode" } }
    }

    @Test fun fastBackCancelsOnlyTheDropdown() {
        val web = openSeriesPlayer()
        key(KeyEvent.KEYCODE_DPAD_UP)
        Thread.sleep(500)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "cancelled" } }
        ui.onNodeWithText("Выбор меню", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "episode" } }
        Thread.sleep(400)
        key(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(3000) { ui.runOnIdle { web.title == "cancelled" } }
        key(KeyEvent.KEYCODE_BACK)
        ui.waitUntil(3000) { ui.runOnIdle { findBrowser(ui.activity.window.decorView) == null } }
    }

    @Test fun latePlayFocusAfterSelection() {
        val web = openSeriesPlayer()
        key(KeyEvent.KEYCODE_DPAD_UP)
        for (name in listOf("season", "episode", "audio")) {
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.waitUntil(3000) { ui.runOnIdle { web.title == name } }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.waitUntil(3000) { ui.runOnIdle { web.title == "selected " + name } }
            ui.waitUntil(5000) { ui.runOnIdle { web.title in setOf("Play flashed", "No flash") } }
            assertEquals(name, "No flash", ui.runOnIdle { web.title })
            ui.onNodeWithText("Выбор меню", substring = true).assertIsDisplayed()
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    @Test fun coverTimeoutRetryAndBackWhileLoading() {
        val closed = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            if (!closed.value) Browser(Page("Тест", "about:blank", true), { closed.value = true })
        }
        ui.onNodeWithText("Подготавливаем плеер…").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("На весь экран").assertDoesNotExist()
        ui.waitUntil(20000) {
            ui.onAllNodes(hasText("Повторить") and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Показать страницу").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Подготавливаем плеер…").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertTrue(closed.value) }
    }

    @Test fun localWebPageAndFullScreenBack() {
        val closed = androidx.compose.runtime.mutableStateOf(false)
        val localPage = Page("Страница", "data:text/html;base64," + android.util.Base64.encodeToString(
            "<body><details><summary>Open</summary><div style='height:3000px'></div></details></body>".toByteArray(), android.util.Base64.NO_WRAP))
        ui.setContent { if (!closed.value) Browser(localPage, { closed.value = true }) }
        val web = ui.runOnIdle { requireNotNull(findBrowser(ui.activity.window.decorView)) }
        ui.waitUntil(5000) { ui.runOnIdle { web.progress == 100 } }
        ui.runOnIdle { assertTrue(web.hasFocus()) }
        ui.waitUntil(3000) { ui.runOnIdle { web.contentHeight > 0 } }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        // Only activating the native HTML disclosure exposes the tall block.
        ui.waitUntil(3000) { ui.runOnIdle { web.contentHeight >= 3000 } }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.waitUntil(3000) { ui.runOnIdle { web.scrollY > 0 } }
        // Let Chromium finish its smooth down-scroll before reversing direction.
        Thread.sleep(450)
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.waitUntil(3000) { ui.runOnIdle { !web.canScrollVertically(-1) } }
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithText("На весь экран").assertIsFocused()
        // Wait for Chromium to finish its scroll and release the D-pad to Compose.
        ui.waitUntil(3000) { ui.runOnIdle { !web.hasFocus() } }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(3000) {
            ui.onAllNodes(hasText("Внешний браузер") and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.runOnIdle { assertTrue(web.hasFocus()) }
        var hidden = false
        ui.runOnIdle { web.webChromeClient!!.onShowCustomView(View(ui.activity)) { hidden = true } }
        ui.waitForIdle()
        key(KeyEvent.KEYCODE_BACK)
        assertTrue(hidden)
        assertTrue(closed.value)
    }

    private fun findBrowser(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findBrowser(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
