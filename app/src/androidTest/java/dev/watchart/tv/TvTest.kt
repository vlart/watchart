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
        ui.onNodeWithText("Настройки поиска").assertIsDisplayed()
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
        val fixture = """<!doctype html><body><div id="player"><video muted playsinline></video></div>
            <script>
            const v = document.querySelector('video')
            const c = document.createElement('canvas')
            const ctx = c.getContext('2d')
            v.srcObject = c.captureStream(10)
            setInterval(() => ctx.fillRect(0,0,100,100), 100)
            v.onplaying = () => document.title = "playing"
            v.onpause = () => document.title = "paused"
            let list = false, row = 1
            document.addEventListener('keydown', event => {
                if (event.key === 'f') document.getElementById('player').requestFullscreen()
                if (event.key === ' ') {
                    event.preventDefault()
                    v.paused ? v.play() : v.pause()
                }
                if (event.key === 'Tab') {
                    event.preventDefault()
                    document.title = list ? "wrong row" : "field"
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
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("list")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        expectTitle("row 2")
        Thread.sleep(5200) // Reading a list must not turn OK into playback.
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("selected 2")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("paused")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        expectTitle("field")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("list")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        expectTitle("cancel")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playing")
        key(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertTrue(closed.value) }
        ui.runOnIdle { assertNull(findBrowser(ui.activity.window.decorView)) }
    }

    @Test fun seriesMenuTargetsTopControlsAndKeepsArrowFocus() {
        val html = """<!doctype html><body><div id="player">
            <style>button {position:absolute;top:1.04vw;width:9.375vw;height:3.65vw}</style>
            <button style="left:1.04vw">season</button><button style="left:11.46vw">episode</button>
            <button style="left:21.88vw">audio</button></div>
            <script>
            let field, row
            document.querySelectorAll('button').forEach(b => b.onclick = () => {
                field = b.textContent
                row = 0
            })
            document.addEventListener('keydown', e => {
                e.preventDefault()
                if (e.key === 'f') document.getElementById('player').requestFullscreen()
                if (e.key === 'Tab' || e.key === 'ArrowDown') document.title = field + (++row)
                if (e.key === 'Escape') document.title = "cancel"
                if (e.key === 'Enter') document.title = "confirmed " + field + row
                if (e.key === ' ') document.title = "playback"
            })</script></body>"""
        val data = android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
        ui.setContent { Browser(Page("Сериал", "data:text/html;base64,$data", true, series = true), {}) }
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
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            expectTitle(name + "2")
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            if (name == "audio") {
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                expectTitle("confirmed audio2")
            } else {
                key(KeyEvent.KEYCODE_DPAD_LEFT)
                expectTitle("cancel")
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
        }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectTitle("playback")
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
