package dev.watchart.tv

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
            org.junit.Assert.assertEquals(listOf("forward", "skip:Intro", "next", "rewind"), sent)
            org.junit.Assert.assertFalse(p.visible)
            org.junit.Assert.assertFalse(Control.Next in NativePanel(false).buttons)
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
        ui.onNodeWithText("12:32").assertIsDisplayed()
        ui.runOnIdle {
            for (i in 1..29) arrow(KEYCODE_DPAD_RIGHT, i)
            progress(752)
        }
        ui.onNodeWithText("17:22").assertIsDisplayed()
        ui.onNodeWithText("−1:42:38").assertIsDisplayed()
        ui.runOnIdle {
            arrow(KEYCODE_DPAD_LEFT, 0)
            progress(1042)
        }
        ui.onNodeWithText("17:12").assertIsDisplayed()
        ui.runOnIdle { progress(1032); progress(1035) }
        ui.onNodeWithText("17:15").assertIsDisplayed()
        ui.runOnIdle { progress(7199); arrow(KEYCODE_DPAD_RIGHT, 0) }
        ui.onNodeWithText("2:00:00").assertIsDisplayed()
        ui.runOnIdle { progress(7200); progress(4); arrow(KEYCODE_DPAD_LEFT, 0) }
        ui.onNodeWithText("00:00").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(4100)
        ui.onNodeWithText("00:04").assertIsDisplayed()
    }

    @Test fun remote() {
        val id = InstrumentationRegistry.getArguments().getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Series).watchUrl)
        ui.setContent { Browser(Page("Проверка панели", url, true, series = true, resume = false), {}) }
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
