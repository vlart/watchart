package dev.watchart.tv

import dev.watchart.poiskkino.*

import android.view.KeyEvent.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class NativePanelTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun controlsAndSkip() {
        val p = NativePanel(true)
        val sent = mutableListOf<String>()
        p.send = { sent.add(it) }
        val frame = ui.runOnUiThread { PlayerFrame(ui.activity).apply { window = ui.activity.window } }
        p.progress(org.json.JSONObject("""{"time":742,"length":2100,"season":2,"episode":3,"playing":false,"next":true,"prev":true,"skip":"Intro"}"""))
        ui.setContent { PanelView(p, "Бывает и хуже", PlayerOptions(), frame) {} }
        fun key(code: Int) = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        ui.onNodeWithText("Пропустить заставку").assertIsDisplayed()
        ui.onNodeWithText("12:22").assertIsDisplayed()
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_CENTER)
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_DOWN)
        repeat(2) { key(KEYCODE_DPAD_RIGHT) }
        key(KEYCODE_DPAD_CENTER)
        key(KEYCODE_BACK)
        key(KEYCODE_DPAD_LEFT)
        ui.runOnIdle {
            org.junit.Assert.assertEquals(listOf("seek:60", "skip:Intro", "next", "seek:-10"), sent)
            org.junit.Assert.assertFalse(p.visible)
            org.junit.Assert.assertFalse(Control.Next in NativePanel(false).buttons)
        }
    }

    @Test fun timelineHintAndSeekSteps() {
        val p = NativePanel(false)
        val hints = androidx.compose.runtime.mutableStateOf(true)
        val sent = mutableListOf<String>()
        p.send = { sent.add(it) }
        val frame = ui.runOnUiThread { PlayerFrame(ui.activity).apply { window = ui.activity.window } }
        ui.setContent { PanelView(p, "Перемотка", PlayerOptions(hints = hints.value), frame) {} }
        fun key(code: Int) = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        val hint = ui.onNodeWithText("← −1 мин · +1 мин →")
        hint.assertDoesNotExist()
        key(KEYCODE_DPAD_UP)
        hint.assertIsDisplayed()
        key(KEYCODE_DPAD_LEFT)
        ui.runOnIdle { hints.value = false }
        hint.assertDoesNotExist()
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_CENTER)
        key(KEYCODE_DPAD_LEFT)
        key(KEYCODE_DPAD_LEFT)
        key(KEYCODE_DPAD_CENTER)
        key(KEYCODE_BACK)
        key(KEYCODE_DPAD_RIGHT)
        ui.runOnIdle {
            org.junit.Assert.assertEquals(listOf("seek:-60", "seek:60", "seek:10", "seek:-10", "seek:10"), sent)
        }
    }

    @Test fun heldSeekPreviewsBeforeReleaseAndIgnoresDelayedClock() {
        val p = NativePanel(false)
        val frame = ui.runOnUiThread { PlayerFrame(ui.activity).apply { window = ui.activity.window } }
        fun progress(seconds: Int) = p.progress(org.json.JSONObject().put("time", seconds).put("length", 7200))
        fun arrow(code: Int, repeat: Int) {
            val event = android.view.KeyEvent(100, 100L + repeat * 50, ACTION_DOWN, code, repeat)
            p.key(event, {}, {})
        }
        progress(742)
        p.focus = Control.Timeline
        ui.setContent { PanelView(p, "Перемотка", PlayerOptions(), frame) {} }
        ui.runOnIdle { arrow(KEYCODE_DPAD_RIGHT, 0) }
        ui.onNodeWithText("13:22").assertIsDisplayed()
        ui.runOnIdle {
            for (i in 1..29) arrow(KEYCODE_DPAD_RIGHT, i)
            progress(802)
        }
        ui.onNodeWithText("42:22").assertIsDisplayed()
        ui.onNodeWithText("−1:17:38").assertIsDisplayed()
        ui.runOnIdle {
            arrow(KEYCODE_DPAD_LEFT, 0)
            progress(2542)
        }
        ui.onNodeWithText("41:22").assertIsDisplayed()
        ui.runOnIdle { progress(2482); progress(2485) }
        ui.onNodeWithText("41:25").assertIsDisplayed()
        ui.runOnIdle { progress(7199); arrow(KEYCODE_DPAD_RIGHT, 0) }
        ui.onNodeWithText("2:00:00").assertIsDisplayed()
        ui.runOnIdle { progress(7200); progress(4); arrow(KEYCODE_DPAD_LEFT, 0) }
        ui.onNodeWithText("00:00").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(4100)
        ui.onNodeWithText("00:04").assertIsDisplayed()
    }

    private fun position() = ui.onAllNodes(SemanticsMatcher("elapsed time") { node ->
        node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().any {
            it.text.matches(Regex("[0-9]+:[0-9]{2}(:[0-9]{2})?"))
        }
    }).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)
        ?.firstOrNull()?.text?.split(":")?.fold(0) { total, part -> 60 * total + part.toInt() } ?: 0

    @Test fun liveSeekSteps() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val id = InstrumentationRegistry.getArguments().getString("seekId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Movie).watchUrl)
        ui.setContent {
            Browser(Page("Проверка перемотки", url, true, player = PoiskKinoPlugin.player, resume = false), {})
        }
        fun key(code: Int) = inst.sendKeyDownUpSync(code)
        fun waitFor(label: String) = ui.waitUntil(35000) {
            ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        waitFor("Воспроизвести")
        key(KEYCODE_DPAD_CENTER)
        waitFor("Пауза")
        key(KEYCODE_DPAD_CENTER)
        waitFor("Воспроизвести")
        key(KEYCODE_DPAD_UP)
        ui.onNodeWithText("← −1 мин · +1 мин →").assertIsDisplayed()
        fun checkStep(step: Int, seek: () -> Unit) {
            val before = position()
            seek()
            // Wait past the local preview so we assert the video clock.
            Thread.sleep(5000)
            val after = position()
            inst.sendStatus(0, android.os.Bundle().apply { putString("stream", "$before -> $after s\n") })
            org.junit.Assert.assertEquals(step.toDouble(), (after - before).toDouble(), 1.0)
        }
        checkStep(60) { key(KEYCODE_DPAD_RIGHT) }
        checkStep(-60) { key(KEYCODE_DPAD_LEFT) }
        key(KEYCODE_BACK)
        checkStep(10) { key(KEYCODE_DPAD_RIGHT); key(KEYCODE_DPAD_DOWN) }
        key(KEYCODE_DPAD_LEFT)
        checkStep(-10) { key(KEYCODE_DPAD_CENTER) }
    }

    @Test fun switchTranslationEpisode3() = switchTranslationWhilePlaying(3)
    @Test fun switchTranslationEpisode6() = switchTranslationWhilePlaying(6)
    @Test fun switchTranslationEpisode12() = switchTranslationWhilePlaying(12)

    private fun switchTranslationWhilePlaying(number: Int) {
        val id = InstrumentationRegistry.getArguments().getString("translationId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Series).watchUrl)
        ui.setContent {
            Browser(Page("Проверка переводов", url, true, player = PoiskKinoPlugin.player, series = true, resume = false,
                targetSeason = 3, targetEpisode = number), {})
        }
        val inst = InstrumentationRegistry.getInstrumentation()
        fun key(code: Int) = inst.sendKeyDownUpSync(code)
        fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        fun waitFor(matcher: SemanticsMatcher, timeout: Long = 35000) =
            ui.waitUntil(timeout) { exists(matcher) }
        val episode = hasText("Сезон 3  ·  Серия $number")
        val newStudio = hasText("NewStudio", ignoreCase = true)
        val tvShows = hasText("✓  TVShows", ignoreCase = true)
        val switching = hasText("Переключаем перевод…")
        waitFor(episode)
        waitFor(hasContentDescription("Воспроизвести"))
        val playing = hasContentDescription("Пауза")
        repeat(3) {
            if (!exists(playing)) {
                key(KEYCODE_DPAD_CENTER)
                try {
                    waitFor(playing, 9000)
                } catch (_: ComposeTimeoutException) {
                    // The selected episode can still be preparing its stream.
                }
            }
        }
        check(exists(playing)) { "S03E$number never started\n" + ui.onRoot().printToString() }
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_RIGHT)
        ui.waitUntil(12000) { position() >= 50 }
        key(KEYCODE_DPAD_DOWN)
        repeat(4) { key(KEYCODE_DPAD_RIGHT) }
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasText("Озвучка"), 6000)
        fun log(line: String) = inst.sendStatus(0, android.os.Bundle().apply { putString("stream", line + "\n") })
        log("S03E$number menu\n" + ui.onRoot().printToString(maxDepth = 2))
        waitFor(newStudio.or(hasText("✓  NewStudio", ignoreCase = true)), 5000)
        fun chooseTranslation(row: Int, label: String) {
            repeat(8) { key(KEYCODE_DPAD_UP) }
            repeat(row) { key(KEYCODE_DPAD_DOWN) }
            val before = position()
            key(KEYCODE_DPAD_CENTER)
            waitFor(switching, 3000)
            ui.waitUntil(24000) { !exists(switching) }
            ui.onNodeWithText("Не удалось восстановить позицию после смены перевода").assertDoesNotExist()
            waitFor(episode, 2500)
            val after = position()
            org.junit.Assert.assertTrue("$label position $before -> $after", after in (before - 2)..(before + 4))
            waitFor(playing, 3000)
            key(KEYCODE_DPAD_CENTER)
            try {
                waitFor(hasText("✓  $label", ignoreCase = true), 5000)
            } catch (error: ComposeTimeoutException) {
                throw AssertionError("S03E$number expected $label after ${before}s -> ${after}s\n" +
                    ui.onRoot().printToString(maxDepth = 2), error)
            }
            ui.waitUntil(5000) { position() >= after + 2 }
            log("S03E$number $label: ${before}s -> ${after}s, playback advanced")
        }
        if (!exists(tvShows)) chooseTranslation(0, "TVShows")
        chooseTranslation(2, "NewStudio")
        chooseTranslation(1, "Профессиональный многоголосый")
        chooseTranslation(0, "TVShows")
    }

    @Test fun movieTranslationAndCaptions() {
        val id = InstrumentationRegistry.getArguments().getString("movieTracksId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Один дома", Kind.Movie).watchUrl)
        ui.setContent { Browser(Page("Один дома", url, true, player = PoiskKinoPlugin.player, resume = false), {}) }
        val inst = InstrumentationRegistry.getInstrumentation()
        fun key(code: Int) = inst.sendKeyDownUpSync(code)
        fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        fun waitFor(matcher: SemanticsMatcher, timeout: Long = 35000) =
            ui.waitUntil(timeout) { exists(matcher) }
        waitFor(hasContentDescription("Воспроизвести"))
        repeat(3) { key(KEYCODE_DPAD_RIGHT) }
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasText("Профессиональный дубляж", substring = true), 5000)
        waitFor(hasText("Первый канал", substring = true), 5000)
        key(KEYCODE_BACK)
        repeat(3) { key(KEYCODE_DPAD_LEFT) }
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasContentDescription("Пауза"))
        key(KEYCODE_DPAD_UP)
        repeat(3) { key(KEYCODE_DPAD_RIGHT) }
        val clock = SemanticsMatcher("elapsed time after seeking") { node ->
            node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty()
                .any { it.text.matches(Regex("00:(3[0-9]|4[0-9])")) }
        }
        val clockAdvanced = SemanticsMatcher("elapsed time advanced after seek") { node ->
            node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty()
                .any { it.text.matches(Regex("00:(3[3-9]|4[0-9])")) }
        }
        waitFor(clockAdvanced, 15000)
        key(KEYCODE_DPAD_DOWN)
        repeat(2) { key(KEYCODE_DPAD_RIGHT) }
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasText("В этом потоке нет субтитров"), 5000)
        key(KEYCODE_BACK)
        key(KEYCODE_DPAD_RIGHT)
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasText("Первый канал", substring = true), 5000)
        repeat(12) { key(KEYCODE_DPAD_UP) }
        repeat(4) { key(KEYCODE_DPAD_DOWN) }
        key(KEYCODE_DPAD_CENTER)
        val switching = hasText("Переключаем перевод…")
        waitFor(switching, 3000)
        ui.waitUntil(23000) { !exists(switching) }
        ui.onNodeWithText("Не удалось восстановить позицию после смены перевода").assertDoesNotExist()
        waitFor(clock, 3000)
        waitFor(hasContentDescription("Пауза"), 3000)
        key(KEYCODE_DPAD_CENTER)
        waitFor(hasText("✓  Первый канал", substring = true), 5000)
    }

    @Test fun remote() {
        val id = InstrumentationRegistry.getArguments().getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Series).watchUrl)
        ui.setContent { Browser(Page("Проверка панели", url, true, player = PoiskKinoPlugin.player, series = true, resume = false), {}) }
        fun key(code: Int) = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        fun waitFor(label: String) {
            ui.waitUntil(35000) { ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
        }
        waitFor("Воспроизвести")
        key(KEYCODE_DPAD_CENTER)
        waitFor("Пауза")
        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription("Перемотка").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithContentDescription("Пауза").assertDoesNotExist()
        key(KEYCODE_DPAD_RIGHT)
        Thread.sleep(600)
        ui.onNodeWithContentDescription("Пауза").assertDoesNotExist()
        key(KEYCODE_DPAD_UP)
        key(KEYCODE_DPAD_UP)
        fun marker() = ui.onNode(SemanticsMatcher("elapsed time") { node ->
            node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty()
                .any { it.text.matches(Regex("[0-9]+:[0-9]{2}(:[0-9]{2})?")) }
        }).fetchSemanticsNode().boundsInRoot.center.x
        val before = marker()
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = android.os.SystemClock.uptimeMillis()
        fun sendArrow(action: Int, repeat: Int) {
            inst.sendKeySync(android.view.KeyEvent(down, android.os.SystemClock.uptimeMillis(),
                action, KEYCODE_DPAD_RIGHT, repeat))
        }
        try {
            for (i in 0..29) {
                sendArrow(ACTION_DOWN, i)
                Thread.sleep(55)
            }
            org.junit.Assert.assertTrue("Marker did not move during hold", marker() > before)
        } finally {
            sendArrow(ACTION_UP, 0)
        }
        Thread.sleep(4600)
        ui.onNodeWithContentDescription("Пауза").assertExists()
        key(KEYCODE_DPAD_DOWN)
        key(KEYCODE_DPAD_CENTER)
        waitFor("Воспроизвести")
        repeat(3) { key(KEYCODE_DPAD_RIGHT) }
        for (name in listOf("Субтитры", "Озвучка", "Качество")) {
            key(KEYCODE_DPAD_CENTER)
            ui.waitUntil(3000) { ui.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Нет доступных вариантов").assertDoesNotExist()
            key(KEYCODE_BACK)
            key(KEYCODE_DPAD_RIGHT)
        }
        ui.onNodeWithContentDescription("Воспроизвести").assertExists()
    }
}
