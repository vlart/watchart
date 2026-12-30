package dev.watchart.tv

import dev.watchart.poiskkino.*

import android.content.*
import android.view.*
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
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

    @Test fun bundledIndexResolvesMovieAndSeriesBothWays() = kotlinx.coroutines.runBlocking {
        val resolver = MediaIdResolver(ui.activity.applicationContext)
        for (title in listOf(Film(471, "Die Hard", Kind.Movie, tmdbId = 562),
                Film(474700, "The Middle", Kind.Series, tmdbId = 1422))) {
            assertEquals(title.id, resolver.lookup(title.copy(id = null)))
            assertEquals(title.tmdbId, resolver.tmdbId(title.copy(tmdbId = null)))
        }
    }

    // Opt-in real player check. The catalog and user history are never accessed.
    @Test fun pluginEpisodePlayback() = verifyAutoplay("pluginSeriesId", EpisodeId(3, 6))

    @Test fun pluginMoviePlayback() = verifyAutoplay("pluginMovieId", null)

    private fun verifyAutoplay(argument: String, episode: EpisodeId?) {
        val id = InstrumentationRegistry.getArguments().getString(argument)?.toLongOrNull()
        org.junit.Assume.assumeTrue(id != null && id > 0)
        val model = Library()
        model.newTrace = { StartupTrace { android.util.Log.i("WatchArtTest", it) } }
        val title = film.copy(id = id, title = "WatchArt",
            kind = if (episode == null) Kind.Movie else Kind.Series)
        ui.runOnIdle {
            model.select(title, fake)
            if (episode == null) model.watch(false) else model.playEpisode(episode)
        }
        ui.setContent { Watchart(model, fake, true) {} }
        fun position() = ui.runOnIdle {
            model.history.items.firstOrNull()?.progress?.takeIf { it.episodeId == episode }?.position
        }
        ui.waitUntil(60000) {
            position() != null && ui.onAllNodesWithContentDescription("Пауза").fetchSemanticsNodes().isNotEmpty()
        }
        val first = requireNotNull(position())
        ui.waitUntil(25000) { (position() ?: 0.0) >= first + 2.0 }
    }

    @Test fun automaticPlayerChange() {
        val id = InstrumentationRegistry.getArguments().getString("originMovieId")?.toLongOrNull()
        org.junit.Assume.assumeTrue(id != null && id > 0)
        val page = Page("Проверка", requireNotNull(film.copy(id = id).watchUrl), true, player = PoiskKinoPlugin.player)
        val prefs = ui.activity.getSharedPreferences("testOrigins", 0)
        prefs.edit().clear().apply()
        val origins = PlayerOrigins(prefs, "https://old.invalid")
        ui.setContent { Browser(page, {}, origins = origins) }
        ui.waitUntil(70000) { ui.runOnIdle { origins.current == BuildConfig.PLAYER_ORIGIN } }
        ui.onNodeWithText("Обновить адрес плеера?").assertDoesNotExist()
        assertEquals(BuildConfig.PLAYER_ORIGIN, PlayerOrigins(prefs, "https://old.invalid").current)
    }

    @Test fun hiddenPlayerCache() {
        val prefs = ui.activity.getSharedPreferences("testOrigins", 0)
        prefs.edit().clear().apply()
        val origins = PlayerOrigins(prefs, BuildConfig.PLAYER_ORIGIN)
        val good = "https://good.invalid"
        val bad = "https://bad.invalid"
        origins.record(good, true)
        origins.record(bad, false, 1000)
        val restored = PlayerOrigins(prefs, BuildConfig.PLAYER_ORIGIN)
        assertEquals(good, restored.current)
        assertFalse(restored.allowed(bad, 2000))
        assertTrue(restored.allowed(bad, 901000))
        restored.record(bad, true)
        assertTrue(PlayerOrigins(prefs, BuildConfig.PLAYER_ORIGIN).allowed(bad, 2000))
        assertEquals(bad, PlayerOrigins(prefs, BuildConfig.PLAYER_ORIGIN).current)
        ui.setContent { Watchart(Library().apply { settings = true }, fake, true) {} }
        ui.onNodeWithText("Адрес плеера").assertDoesNotExist()
    }

    @Test fun submitSearchFromKeyboard() {
        val model = Library()
        ui.setContent { Watchart(model, fake, true) {} }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNode(hasSetTextAction()).assertIsFocused().performTextInput("На")
        ui.runOnIdle { assertEquals("На", model.query) }
        ui.onNode(hasSetTextAction() and isFocused()).performImeAction()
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

    @Test fun pluginSeriesUsesCardSeasonsWithoutTmdb() {
        val model = Library()
        val plugin = object : Catalog by fake {
            override suspend fun details(film: Film) = parseFilm(org.json.JSONObject(
                """{"id":507,"name":"Север","isSeries":true,"seasonsInfo":[{"number":2,"episodesCount":3}]}"""))
        }
        ui.setContent { Watchart(model, plugin, true) {} }
        ui.runOnIdle { model.select(film.copy(kind = Kind.Series), plugin) }
        ui.onNodeWithText("Сезоны").performClick()
        ui.onNodeWithText("Сезон 2").assertIsFocused()
        ui.onNodeWithText("Серия 3").assertIsDisplayed()
        ui.onNodeWithText("Серия 4").assertDoesNotExist()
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
        ui.onNodeWithText("Ключ API").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNode(hasSetTextAction() and isFocused()).performTextInput("dummy")
        ui.onNode(hasSetTextAction() and isFocused()).performImeAction()
        ui.runOnIdle { assertTrue(stored) }
        ui.onNodeWithText("Загадка").performClick()
        ui.onNodeWithText("Неизвестно, фильм это или сериал").assertIsDisplayed()
        ui.onNodeWithText("Смотреть").assertDoesNotExist()
        ui.onNodeWithText("Трейлер").assertDoesNotExist()
        ui.onNodeWithText("Описание пока недоступно").assertIsDisplayed()
        ui.onNodeWithText("Назад").assertIsFocused()
    }

    @Test fun postersKeepSizeWithContinueWatching() {
        val model = Library()
        val media = object : MediaCatalog {
            override suspend fun trending() = listOf(film.copy(title = "Постер"))
            override suspend fun search(query: String) = trending()
            override suspend fun details(film: Film) = film
        }
        ui.setContent { Watchart(model, fake, true, media = media) {} }
        fun poster() = ui.onNodeWithTag("poster-0", useUnmergedTree = true)
            .fetchSemanticsNode().size
        val size = poster()
        assertEquals(size.width * 1.5, size.height.toDouble(), 1.0)
        ui.runOnIdle { model.history.record(film, Progress(60.0, 1500.0, null, null, ""), true) }
        ui.onNodeWithText("Продолжить просмотр").assertIsDisplayed()
        assertEquals(size, poster())
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Постер").assertIsFocused().assertIsDisplayed()
        assertEquals(size, poster())
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithText(film.title).assertIsFocused()
        ui.runOnIdle { model.history.hideFromContinue(requireNotNull(film.id)) }
        ui.onNodeWithText("Продолжить просмотр").assertDoesNotExist()
        assertEquals(size, poster())
    }

    @Test fun oneClickPlaybackAndCachedSeasons() {
        val prefs = ui.activity.getSharedPreferences("testSourceMatches", Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        fun cache() = SourceMatches({ prefs.getString(it, null) }) { key, value ->
            prefs.edit().putString(key, value).apply()
        }
        val series = film.copy(kind = Kind.Series)
        val entry = series.copy(id = null, tmdbId = 42)
        val media = object : MediaCatalog {
            override suspend fun trending() = listOf(entry)
            override suspend fun search(query: String) = trending()
            override suspend fun details(film: Film) = film.copy(seasons = mapOf(1 to 5))
        }
        var searches = 0
        val plugin = object : Catalog by fake {
            override suspend fun search(query: String): List<Film> {
                searches++
                return listOf(series)
            }
        }
        var resolved: Long? = null
        val model = Library(PlaybackSource { selected, _ ->
            resolved = selected.id
            null // Stop at the player boundary without opening a network connection.
        }).apply { matches = cache() }
        ui.setContent { Watchart(model, plugin, true, media = media) {} }
        ui.onNodeWithText(entry.title).performClick()
        ui.onNodeWithText("Смотреть").assertIsFocused()
        ui.onNodeWithText("Сезоны").assertIsDisplayed()
        assertEquals(0, searches)
        ui.onNodeWithText("Сезоны").performClick()
        ui.onNodeWithText("Сезон 1").assertIsDisplayed()
        assertEquals(0, searches)
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Смотреть").performClick()
        ui.runOnIdle {
            assertEquals(series.id, resolved)
            assertEquals(1, searches)
            model.matches = cache()
        }
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText(entry.title).performClick()
        ui.onNodeWithText("Сезоны").performClick()
        ui.onNodeWithText("Сезон 1").assertIsDisplayed()
        assertEquals(1, searches)
    }

    @Test fun independentCatalogWithPluginOff() {
        val model = Library().apply { enablePlugin(false); query = "На" }
        val media = object : MediaCatalog {
            val movie = film.copy(id = null, tmdbId = 42, rating = null, tmdbRating = 8.0)
            override suspend fun trending() = listOf(movie)
            override suspend fun search(query: String) = listOf(movie.copy(kind = Kind.Series, title = "Север"))
            override suspend fun details(film: Film) = film.copy(description = "Описание из TMDB")
        }
        val disabled = object : Catalog {
            override suspend fun search(query: String): List<Film> = error("Plugin search")
            override suspend fun details(film: Film): Film = error("Plugin details")
        }
        ui.setContent { Watchart(model, disabled, false, media = media) {} }
        ui.onNodeWithText("В тренде за неделю · TMDB").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText(film.title).assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Описание из TMDB").assertIsDisplayed()
        ui.onNodeWithText("TMDB 8.0").assertIsDisplayed()
        ui.onNodeWithText("Смотреть").assertDoesNotExist()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText(film.title).assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Север").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Описание из TMDB").assertIsDisplayed()
        ui.onNodeWithText("Сезоны").assertDoesNotExist()
        ui.onNodeWithText("Назад").assertIsFocused()
    }

    @Test fun pluginTogglePreservesHistoryAndKey() {
        val model = Library().apply { settings = true }
        val progress = Progress(60.0, 1500.0, null, null, "")
        model.history.record(film, progress, true)
        var saved = true
        ui.setContent {
            Watchart(model, fake, true, saveOptions = { saved = it.pluginEnabled }) { fail("Key changed") }
        }
        val toggle = ui.onNodeWithText(installedPlugin.name)
        fun save() {
            ui.onNodeWithText("Сохранить").performScrollTo().requestFocus().assertIsFocused()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
        }
        key(KeyEvent.KEYCODE_DPAD_UP)
        toggle.assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        toggle.assertIsOff()
        key(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertTrue(saved && model.pluginEnabled) }
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithContentDescription("Настройки").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_DPAD_UP)
        toggle.assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        toggle.assertIsOff()
        save()
        ui.onNodeWithText("Настроить плагины").assertIsFocused()
        ui.onNodeWithText("Найти").assertDoesNotExist()
        ui.runOnIdle { assertFalse(saved || model.pluginEnabled) }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText(film.title).assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Продолжить").assertDoesNotExist()
        ui.onNodeWithText("Назад").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        toggle.assertIsOff().assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        toggle.assertIsOn()
        save()
        ui.onNodeWithText("Найти").assertIsDisplayed()
        ui.runOnIdle {
            assertTrue(saved && model.pluginEnabled)
            assertEquals(progress, model.history.items.single().progress)
        }
    }

    @Test fun savingHintsPreservesTheExistingKey() {
        val model = Library().apply { settings = true }
        var hints = true
        ui.setContent {
            Watchart(model, fake, true, saveOptions = { hints = it.hints }) { fail("Unexpected API key change") }
        }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Показывать подсказки").assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Показывать подсказки").assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Автопропуск заставки").assertIsFocused().assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Автопропуск концовки").assertIsFocused().assertIsOff()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Продолжать с места остановки").assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Панель Watchart").assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Сохранять историю").assertIsFocused().assertIsOn()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Сохранить").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.runOnIdle {
            assertFalse(hints)
            model.settings = true
        }
        ui.onNodeWithText("Показывать подсказки").assertIsOff()
        ui.onNodeWithText("Удалить ключ").performScrollTo().assertIsDisplayed()
    }

    @Test fun removalHintsFollowSettings() {
        val model = Library()
        model.history.record(film, Progress(60.0, 1500.0, null, null, ""), true)
        ui.setContent { Watchart(model, fake, true) {} }
        fun checkHints(visible: Boolean) {
            ui.onNodeWithText(film.title).requestFocus()
            val home = ui.onNodeWithText("Удерживайте OK 1 секунду, чтобы убрать")
            if (visible) home.assertIsDisplayed() else home.assertDoesNotExist()
            ui.runOnIdle { model.historyOpen = true }
            ui.onNodeWithText("История просмотров").assertIsDisplayed()
            val history = ui.onNodeWithText("Удерживайте OK 1 секунду, чтобы удалить")
            if (visible) history.assertIsDisplayed() else history.assertDoesNotExist()
            key(KeyEvent.KEYCODE_BACK)
        }
        checkHints(true)
        for (enabled in listOf(false, true)) {
            ui.onNodeWithText("История").assertIsFocused()
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.onNodeWithText("Настройки").assertIsDisplayed()
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            val toggle = ui.onNodeWithText("Показывать подсказки").assertIsFocused()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            if (enabled) toggle.assertIsOn() else toggle.assertIsOff()
            ui.onNodeWithText("Сохранить").performScrollTo().requestFocus().assertIsFocused()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.onNodeWithText("Продолжить просмотр").assertIsDisplayed()
            checkHints(enabled)
        }
    }

    @Test fun compactHistoryAndWatchedToggle() {
        val model = Library().apply { historyOpen = true }
        for (i in 1..5) {
            model.history.record(film.copy(id = i.toLong(), title = "Фильм $i"),
                Progress(50.0, 600.0, null, null, ""), true, now = i.toLong())
        }
        ui.setContent { Watchart(model, fake, true) {} }
        for (i in 1..5) ui.onNodeWithText("Фильм $i").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithContentDescription("Отметить фильм как просмотренный").performClick()
        ui.runOnIdle { assertEquals(4, model.history.continuing.size) }
        ui.onNodeWithContentDescription("Снять отметку «Просмотрено»").performClick()
        ui.runOnIdle { assertEquals(5, model.history.continuing.size) }
    }

    @Test fun episodePreviewsFollowFocusAndReuseSeason() {
        val series = film.copy(kind = Kind.Series, tmdbId = 42, seasons = mapOf(1 to 3, 2 to 4))
        val requests = mutableListOf<Int>()
        val media = object : MediaCatalog by Tmdb("unused") {
            override suspend fun trending() = emptyList<Film>()
            override suspend fun previews(seriesId: Long, season: Int): Map<Int, EpisodePreview> {
                requests.add(season)
                return (1..3).associateWith { EpisodePreview("S${season}E$it", null, null, 21, null) }
            }
        }
        val model = Library().apply { selectHistory(series); seasonsOpen = true }
        ui.setContent { Watchart(model, fake, false, media = media) {} }
        fun preview(title: String) {
            ui.waitUntil(3000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(title).assertIsDisplayed()
        }
        preview("S1E1")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        preview("S1E2")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        preview("S2E1")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        preview("S1E1")
        ui.runOnIdle { assertEquals(listOf(1, 2), requests) }
    }

    @Test fun episodeHistory() {
        val model = Library().apply { historyOpen = true }
        val series = film.copy(kind = Kind.Series, seasons = mapOf(1 to 3, 2 to 4))
        model.history.record(series, Progress(500.0, 1500.0, 1, 1, "", ended = true), true, now = 100)
        model.history.record(series, Progress(60.0, 1500.0, 2, 3, ""), true, now = 100)
        ui.setContent { Watchart(model, fake, true) {} }
        ui.onNodeWithText("Сезон 2  ·  Серия 3").assertIsDisplayed()
        ui.onNodeWithText("Сезон 1  ·  Серия 1").assertIsDisplayed()
        ui.onNodeWithText("Просмотрено").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Сезоны").performClick()
        ui.onNodeWithText("Сезон 2").assertIsFocused()
        ui.onNodeWithContentDescription("Просмотрено 4%").assertIsDisplayed()
        ui.onNodeWithText("Нет прогресса").assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        ui.onNodeWithText("Сезон 1").assertIsFocused()
        ui.onNodeWithContentDescription("Просмотрено").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Серия 1").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Сезоны").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Сезон 2  ·  Серия 3").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Сезоны").performClick()
        ui.onNodeWithText("Сезон 1").assertIsFocused()
    }

    @Test fun longPressHistoryRemoval() {
        val model = Library().apply { historyOpen = true }
        val pos = Progress(60.0, 1500.0, 1, 1, "")
        model.history.record(film, pos, true)
        model.history.record(film.copy(id = 8, title = "Север", kind = Kind.Series), pos, true)
        ui.setContent { Watchart(model, fake, true) {} }
        fun hold(cancelEarly: Boolean = false) {
            val now = android.os.SystemClock.uptimeMillis()
            val center = KeyEvent.KEYCODE_DPAD_CENTER
            inst.sendKeySync(KeyEvent(now, now, KeyEvent.ACTION_DOWN, center, 0))
            try {
                if (cancelEarly) {
                    Thread.sleep(650)
                    return
                }
                ui.waitUntil(3000) {
                    ui.onAllNodesWithText("Удалить из истории?").fetchSemanticsNodes().isNotEmpty()
                }
                ui.onNodeWithText("Отмена").assertIsFocused()
                inst.sendKeySync(KeyEvent(now, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, center, 2))
            } finally {
                inst.sendKeySync(KeyEvent(now, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, center, 0))
            }
            ui.onNodeWithText("Отмена").assertIsFocused()
        }
        ui.onNodeWithText("Север").assertIsFocused()
        hold(cancelEarly = true)
        ui.onNodeWithText("Удалить из истории?").assertDoesNotExist()
        ui.onNodeWithText("Север").assertIsFocused()
        hold()
        ui.onNodeWithText("Отмена").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertEquals(2,model.history.items.size) }
        hold()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText(film.title).assertIsFocused()
        ui.runOnIdle { assertEquals(507L,model.history.items.single().film.id) }
        hold()
        ui.onNodeWithText("Удалить").performClick()
        ui.runOnIdle { assertTrue(model.history.items.isEmpty()) }
        ui.onNodeWithText("Назад").assertIsFocused()
    }

    @Test fun mixedHistoryAndClear() {
        val model = Library()
        val progress = Progress(500.0, 1500.0, null, null, "")
        model.history.record(film, progress, true)
        model.history.record(film.copy(id = 8, title = "Север"), progress.copy(ended = true), true)
        ui.setContent { Watchart(model, fake, true) {} }
        ui.onNodeWithText("Север").assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithText("История").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Просмотрено").assertIsDisplayed()
        ui.onNodeWithText(film.title).assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("История").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Очистить историю").performScrollTo().requestFocus()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.runOnIdle { assertEquals(2, model.history.items.size) }
        ui.onNodeWithText("Точно очистить?").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.runOnIdle { assertTrue(model.history.items.isEmpty()) }
    }

    @Test fun holdToHideFromContinue() {
        val model = Library()
        val movie = Progress(61.0, 1500.0, null, null, "")
        model.history.record(film, movie, true)
        model.history.record(film.copy(id = 8, title = "Север", kind = Kind.Series),
            movie.copy(season = 1, episode = 2), true)
        ui.setContent { Watchart(model, fake, true) {} }
        fun hold() {
            val start = android.os.SystemClock.uptimeMillis()
            val ok = KeyEvent.KEYCODE_DPAD_CENTER
            inst.sendKeySync(KeyEvent(start, start, KeyEvent.ACTION_DOWN, ok, 0))
            try {
                ui.waitUntil(2600) {
                    ui.onAllNodesWithText("Убрать из «Продолжить просмотр»?").fetchSemanticsNodes().isNotEmpty()
                }
            } finally {
                inst.sendKeySync(KeyEvent(start, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, ok, 0))
            }
            ui.onNodeWithText("Отмена").assertIsFocused()
        }
        ui.onNodeWithText("Север").requestFocus()
        hold()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Север").assertIsFocused()
        hold()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText(film.title).assertIsFocused()
        hold()
        ui.onNodeWithText("Убрать").performClick()
        ui.onNodeWithText("Продолжить просмотр").assertDoesNotExist()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNode(hasSetTextAction()).assertIsFocused()
        ui.runOnIdle { assertEquals(2, historyEntries(model.history.items).size) }
    }

    private fun descriptionLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    @Test fun fiveLinesNeedNoExtraFocus() {
        val text = (1..5).joinToString("\n") { "Строка $it" }
        ui.setContent { Details(Card(film.copy(description = text), false), Library(), true, true) }
        assertFalse(descriptionLayout(text).isLineEllipsized(4))
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithText("Смотреть").assertIsFocused()
    }

    @Test fun expandDescriptionWithRemote() {
        val text = (1..6).joinToString("\n") { "Строка $it" }
        ui.setContent { Details(Card(film.copy(description = text), false), Library(), true, true) }
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithText(text).assertIsFocused()
        assertTrue(descriptionLayout(text).isLineEllipsized(4))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(6, descriptionLayout(text).lineCount)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText("Смотреть").assertIsFocused()
        assertTrue(descriptionLayout(text).isLineEllipsized(4))
    }

    @Test fun scrollInsideSeriesDescription() {
        val text = (1..40).joinToString("\n") { "Строка $it" }
        val model = Library()
        val card = Card(film.copy(kind = Kind.Series, description = text), false)
        ui.setContent { Details(card, model, true, false) }
        val button = ui.onNodeWithText("Смотреть")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText(text).assertIsFocused()
        assertEquals(40, descriptionLayout(text).lineCount)
        fun offset() = ui.onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals(0f, offset(), 0f)
        val y = button.fetchSemanticsNode().boundsInRoot.top
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(offset() > 0f)
        assertEquals(y, button.fetchSemanticsNode().boundsInRoot.top, 1f)
        key(KeyEvent.KEYCODE_BACK)
        assertTrue(descriptionLayout(text).isLineEllipsized(4))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(0f, offset(), 0f)
    }

    @Test fun openRecentBeforeDetailsLoad() {
        val model = Library()
        val series = film.copy(kind = Kind.Series, title = "Сериал", id = 55)
        val description = "Описание из каталога. ".repeat(48)
        val catalog = object : Catalog by fake {
            override suspend fun details(film: Film): Film {
                kotlinx.coroutines.delay(500)
                return film.copy(description = description, genres = listOf("Драма", "Комедия"),
                    rating = 8.5, imdbRating = 8.1, trailer = "https://example.invalid/trailer")
            }
        }
        for (title in listOf(film, series)) {
            model.history.record(title.copy(genres = emptyList(), rating = null),
                Progress(61.0, 1500.0, 1, 2, "Дубляж"), true)
        }
        ui.setContent { Watchart(model, catalog, true) {} }
        for (title in listOf(series, film)) {
            ui.onNodeWithText(title.title).requestFocus()
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            ui.waitUntil(4000) { ui.onAllNodesWithText(description).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Продолжить").assertIsFocused()
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue(descriptionLayout(description).lineCount > 5)
            key(KeyEvent.KEYCODE_BACK)
            key(KeyEvent.KEYCODE_BACK)
            ui.onNodeWithText(title.title).assertIsFocused()
        }
    }

    @Test fun historyAndStartOver() {
        val model = Library()
        val progress = Progress(951.293, 2799.15, 1, 2, "Original")
        model.history.record(film.copy(kind = Kind.Series), progress, true)
        ui.setContent { Watchart(model, fake, true) {} }
        ui.onNodeWithText("Продолжить просмотр").assertIsDisplayed()
        ui.onNodeWithText("15:51  /  46:39").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithText(film.title).assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Продолжить").assertIsFocused()
        ui.onNodeWithText("С начала").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText(film.title).assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithContentDescription("Убрать из «Продолжить просмотр»").performClick()
        ui.onNodeWithText("Убрать").performClick()
        ui.onNodeWithText("Продолжить").assertIsFocused()
        ui.onNodeWithContentDescription("Убрать из «Продолжить просмотр»").assertDoesNotExist()
        ui.runOnIdle { assertEquals(progress, model.history.items.single().progress) }
        key(KeyEvent.KEYCODE_BACK)
        ui.onNodeWithText("Продолжить просмотр").assertDoesNotExist()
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
        ui.setContent { Browser(Page("Сериал", "data:text/html;base64,$data", true, series = true), {}, options = PlayerOptions(hints = false)) }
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

    private fun openTestPlayer(html: String, series: Boolean, options: PlayerOptions = PlayerOptions()): WebView {
        val data = android.util.Base64.encodeToString(html.toByteArray(), android.util.Base64.NO_WRAP)
        val closed = androidx.compose.runtime.mutableStateOf(false)
        ui.setContent {
            if (!closed.value) Browser(Page("Сериал", "data:text/html;base64,$data", true, series = series),
                { closed.value = true }, options)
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

    @Test fun separateAutoskipsSaveAndCancel() {
        val model = Library().apply { settings = true }
        var saved = PlayerOptions()
        ui.setContent {
            Watchart(model, fake, true, saveOptions = { saved = it }) { fail("API key changed") }
        }
        ui.onNodeWithText("Автопропуск заставки").assertIsOff().performScrollTo().performClick()
        ui.onNodeWithText("Автопропуск концовки").assertIsOff()
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(PlayerOptions(skipIntro = true), saved)
            model.settings = true
        }
        ui.onNodeWithText("Автопропуск заставки").assertIsOn()
        ui.onNodeWithText("Автопропуск концовки").performScrollTo().performClick()
        ui.onNodeWithText("Отмена").performScrollTo().performClick()
        ui.runOnIdle { model.settings = true }
        ui.onNodeWithText("Автопропуск концовки").assertIsOff().performScrollTo().performClick()
        ui.onNodeWithText("Сохранить").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(PlayerOptions(skipIntro = true, skipEnding = true), saved) }
    }

    // Local, silent controls with persistent prompts expose duplicate activation.
    private fun openPrompt(label: String, options: PlayerOptions, series: Boolean = true): WebView {
        val html = """<!doctype html><meta charset="utf-8"><div id="player">
            <style>
              #player {background:black}
              #prompt {position:absolute;right:1.04vw;bottom:6.25vw;height:3.44vw;padding:0 1.04vw;
                border:0;border-radius:.52vw;background:#23282f;color:white;font:bold 1.3vw sans-serif}
            </style>
            <button id="prompt">$label</button></div>
            <script>
              const p = document.getElementById('prompt')
              let count = 0
              p.onclick = () => document.title = 'hit ' + (++count)
              document.addEventListener('keydown', e => {
                if (e.key === 'f') document.getElementById('player').requestFullscreen()
                if (e.key === ' ') e.preventDefault()
                if (e.key === 'n') p.textContent = 'Далее 12 серия'
                if (e.key === 'i') p.textContent = 'Пропустить заставку'
              })
              document.title = 'ready'
            </script>"""
        val web = openTestPlayer(html, series, options)
        Thread.sleep(500)
        return web
    }

    private fun expectHits(web: WebView, count: Int) {
        ui.waitUntil(5500) { ui.runOnIdle { web.title == "hit $count" } }
    }

    @Test fun manualNextEpisode() {
        val web = openPrompt("Далее 2 серия", PlayerOptions())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2000) { ui.onAllNodesWithText("Следующая серия", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectHits(web, 1)
    }

    @Test fun autoEndingOnlyWhilePlaying() {
        val web = openPrompt("Пропустить заставку", PlayerOptions(skipEnding = true))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        Thread.sleep(2000)
        assertEquals("ready", ui.runOnIdle { web.title })
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_N)
        Thread.sleep(1700)
        assertEquals("ready", ui.runOnIdle { web.title })
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectHits(web, 1)
        Thread.sleep(2200)
        assertEquals("hit 1", ui.runOnIdle { web.title })
    }

    @Test fun autoIntroOnly() {
        val web = openPrompt("Далее 3 серия", PlayerOptions(skipIntro = true))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        Thread.sleep(2200)
        assertEquals("ready", ui.runOnIdle { web.title })
        key(KeyEvent.KEYCODE_I)
        expectHits(web, 1)
    }

    @Test fun autoCreditsMovie() {
        val web = openPrompt("Пропустить титры", PlayerOptions(skipEnding = true), series = false)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expectHits(web, 1)
    }

    @Test fun autoSkipIgnoresUnrelatedButton() {
        val web = openPrompt("Открыть настройки", PlayerOptions(skipIntro = true, skipEnding = true))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        Thread.sleep(2300)
        assertEquals("ready", ui.runOnIdle { web.title })
    }

    @Test fun autoSkipRespectsManualCancel() {
        val web = openPrompt("Далее 3 серия", PlayerOptions(skipEnding = true))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitUntil(2000) { ui.onAllNodesWithText("Следующая серия", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        Thread.sleep(2100)
        assertEquals("ready", ui.runOnIdle { web.title })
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
