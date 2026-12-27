package dev.watchart.tv

import dev.watchart.poiskkino.*

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as Ink
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.Text
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

/** Isolated fullscreen trial. The diagnostic bridge is restricted to instrumentation. */
class PanelProbeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private var reply: JavaScriptReplyProxy? = null
    private var snapshot by mutableStateOf(JSONObject())
    private var panel by mutableStateOf(false)
    private var fullscreen by mutableStateOf<View?>(null)
    private var callback: WebChromeClient.CustomViewCallback? = null
    private lateinit var web: WebView
    private lateinit var playback: Playback
    private var lastEvent = ""
    private var frame: PlayerFrame? = null

    private fun await(label: String, timeout: Long = 8000, check: () -> Boolean) {
        try { ui.waitUntil(timeout) { ui.runOnUiThread(check) } }
        catch (e: ComposeTimeoutException) { error("$label, last event $lastEvent, $snapshot") }
    }

    private fun command(action: String) {
        ui.runOnUiThread {
            lastEvent = ""
            checkNotNull(reply).postMessage(action)
        }
    }

    private fun log(stage: String) {
        inst.sendStatus(0, Bundle().apply { putString("stream", "$stage $snapshot\n") })
    }

    private fun mount(url: String, player: String, viewers: Set<String>, fixture: String? = null, early: Boolean = false) {
        val script = inst.context.assets.open("panel-probe.js").bufferedReader().use { it.readText() }
        val window = ui.activity.window
        ui.setContent {
            DisposableEffect(window) {
                val base = window.callback
                window.callback = object : android.view.Window.Callback by base {
                    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                        if (!panel) return base.dispatchKeyEvent(event)
                        val action = when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_CENTER -> return frame?.dispatchKeyEvent(event) ?: false
                            KeyEvent.KEYCODE_DPAD_RIGHT -> "seek"
                            KeyEvent.KEYCODE_DPAD_DOWN -> "restore"
                            KeyEvent.KEYCODE_DPAD_UP -> return true
                            else -> return base.dispatchKeyEvent(event)
                        }
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)
                            reply?.postMessage(action)
                        return true
                    }
                }
                onDispose { window.callback = base }
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                    WebView(context).apply {
                        web = this
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        setInitialScale(100)
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                                fullscreen = view
                                callback = cb
                            }
                            override fun onHideCustomView() { fullscreen = null }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                                if (fixture == null) return null
                                val html = if (r.isForMainFrame) """<iframe allowfullscreen src="$player/"></iframe>""" else fixture
                                return WebResourceResponse("text/html", "utf-8", html.byteInputStream())
                            }
                        }
                        playback = Playback(Page("Trial", url, true, player = PoiskKinoPlugin.player), null, viewers.first(), player) { _, _ -> }
                        playback.attach(this)
                        WebViewCompat.addWebMessageListener(this, "WatchartPanelProbe", setOf(player)) { view, msg, source, main, proxy ->
                            val top = Uri.parse(view.url ?: return@addWebMessageListener)
                            if (main || source.toString().trimEnd('/') != player ||
                                "${top.scheme}://${top.authority}" !in viewers) return@addWebMessageListener
                            val raw = msg.data?.takeIf { it.length < 1500 } ?: return@addWebMessageListener
                            val state = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
                            if (state.optString("event") in setOf("preview-result", "translation-result", "tracks-result")) {
                                lastEvent = state.optString("event")
                                inst.sendStatus(0, Bundle().apply { putString("stream", "$state\n") })
                                return@addWebMessageListener
                            }
                            reply = proxy
                            snapshot = state
                            panel = state.optBoolean("custom")
                            if (state.optString("event") != "tick") lastEvent = state.optString("event")
                        }
                        WebViewCompat.addDocumentStartJavaScript(this, script, setOf(player))
                        loadUrl(url)
                    }
                })
                fullscreen?.let { video ->
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                        android.widget.FrameLayout(ctx).apply {
                            setBackgroundColor(Color.BLACK)
                            frame = PlayerFrame(ctx).also {
                                it.window = window
                                playback.bind(it)
                                it.addView(video, -1, -1)
                                addView(it, -1, -1)
                            }
                            video.requestFocus()
                        }
                    })
                    if (panel) {
                        val time = snapshot.optDouble("time", 0.0)
                        val duration = snapshot.optDouble("length", 0.0)
                        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(Night.copy(.9f)).padding(30.dp)) {
                            Text("Watchart · Тест панели", color = Ink.White)
                            Box(Modifier.fillMaxWidth().height(4.dp).background(Panel)) {
                                if (duration > 0) Spacer(Modifier.fillMaxWidth((time / duration).toFloat().coerceIn(0f, 1f))
                                    .height(4.dp).background(Mint))
                            }
                            val action = if (snapshot.optBoolean("paused")) "Пуск" else "Пауза"
                            Text("${time.toInt()} / ${duration.toInt()} с      OK · $action      → +10 с      ↓ Штатная панель", color = Mint)
                        }
                    }
                }
            }
        }
        await("player", 20000) { snapshot.optBoolean("rail") && snapshot.optBoolean("media") }
        ui.runOnIdle { web.requestFocus() }
        Thread.sleep(600)
        if (early) {
            Thread.sleep(1800)
            log("before")
            command("arm")
            await("armed") { panel && snapshot.optInt("frames") >= 2 && snapshot.optInt("active") == 0 }
        }
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_F)
        await("fullscreen") { fullscreen != null && snapshot.optBoolean("full") }
        Thread.sleep(1400)
        log(if (early) "first fullscreen" else "stock")
    }

    private fun cleanup() = ui.runOnIdle {
        reply?.postMessage("finish")
        if (::playback.isInitialized) playback.close()
        callback?.onCustomViewHidden()
        if (::web.isInitialized) { web.stopLoading(); web.destroy() }
    }

    private fun enter(action: String = "panel") {
        command(action)
        await("show panel") { panel && snapshot.optInt("active") == 0 }
        ui.onNodeWithText("Watchart · Тест панели").assertIsDisplayed()
        log("overlay")
        assertTrue(snapshot.optBoolean("media"))
        assertEquals(snapshot.getInt("buttons"), snapshot.getInt("hidden"))
    }

    @Test fun missingControlsKeepStockAndReplacedVideoRestoresStock() {
        val viewer = "https://viewer.invalid"
        val player = "https://player.invalid"
        val fixture = """<!doctype html><div class="allplay">
            <video width="240" height="140"></video>
            <div class="allplay__controls">
                <input data-allplay="seek"><button data-allplay="play">Play</button>
            </div></div>
            <script>
            document.onkeydown = e => {
                if (e.key.toLowerCase() === "f") document.querySelector(".allplay").requestFullscreen()
            }
            window.onmessage = e => {
                if (e.origin !== "$viewer") return
                const rail = document.querySelector("input")
                if (e.data === "missing") rail.removeAttribute("data-allplay")
                if (e.data === "reset") rail.setAttribute("data-allplay","seek")
                if (e.data === "replace") document.querySelector("video").replaceWith(document.createElement("video"))
            }
            </script>"""
        fun change(event: String) = ui.runOnIdle {
            web.evaluateJavascript("document.querySelector('iframe').contentWindow.postMessage('$event','$player')", null)
        }
        try {
            mount(viewer + "/", player, setOf(viewer), fixture)
            change("missing")
            await("missing rail") { !snapshot.optBoolean("rail") }
            command("panel")
            await("unsupported") { lastEvent == "unsupported" && !panel && snapshot.optBoolean("playVisible") }
            change("reset")
            await("reset") { snapshot.optBoolean("rail") }
            enter()
            change("replace")
            await("replacement") { lastEvent == "unavailable" && !panel && snapshot.optBoolean("playVisible") }
        } finally { cleanup() }
    }

    @Test fun cleanEntry() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0 && BuildConfig.PLAYER_ORIGIN.isNotEmpty())
        val kind = if (args.getString("series") == "true") Kind.Series else Kind.Movie
        val url = requireNotNull(Film(id, "Trial", kind).watchUrl)
        try {
            mount(url, BuildConfig.PLAYER_ORIGIN, setOf(BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN), early = true)
            await("first frames") { snapshot.optInt("fullFrames") >= 5 }
            assertTrue(panel && snapshot.getBoolean("media"))
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("play", 16000) { panel && !snapshot.optBoolean("paused") && snapshot.optDouble("time") > .5 }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("pause") { panel && snapshot.optBoolean("paused") }
            Thread.sleep(1000)
            log("paused")
            assertTrue(panel && snapshot.getBoolean("media") && snapshot.getBoolean("full"))
            assertTrue(frame?.hint.isNullOrEmpty())
            assertEquals(0, snapshot.getInt("flashes"))
            command("finish")
            await("stock restored") { !panel && snapshot.optBoolean("seekVisible") }
        } finally { cleanup() }
    }

    @Test fun inspectMovieTracks() {
        val id = InstrumentationRegistry.getArguments().getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Movie).watchUrl)
        try {
            mount(url, BuildConfig.PLAYER_ORIGIN, setOf(BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN))
            command("inspect-tracks")
            await("tracks before playback") { lastEvent == "tracks-result" }
            command("mute")
            await("mute") { lastEvent == "mute" }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("initial playback", 25000) { !snapshot.optBoolean("paused") && snapshot.optDouble("time") > 1 }
            command("inspect-tracks")
            await("tracks after playback") { lastEvent == "tracks-result" }
        } finally { cleanup() }
    }

    @Test fun probeTranslation() {
        val id = InstrumentationRegistry.getArguments().getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val url = requireNotNull(Film(id, "Trial", Kind.Series).watchUrl)
        try {
            mount(url, BuildConfig.PLAYER_ORIGIN, setOf(BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN))
            command("mute")
            await("mute") { lastEvent == "mute" }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("initial playback", 20000) { !snapshot.optBoolean("paused") && snapshot.optDouble("time") > 1 }
            enter()
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("seek settled", 10000) { snapshot.optDouble("time") > 10 && !snapshot.optBoolean("seeking") }
            command("probe-translation")
            await("translation result", 16000) { lastEvent == "translation-result" }
        } finally { cleanup() }
    }

    @Test fun measurePreview() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0)
        val kind = if (args.getString("series") == "true") Kind.Series else Kind.Movie
        val url = requireNotNull(Film(id, "Trial", kind).watchUrl)
        try {
            mount(url, BuildConfig.PLAYER_ORIGIN, setOf(BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN))
            command("mute")
            await("mute") { lastEvent == "mute" }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("initial playback", 20000) { !snapshot.optBoolean("paused") && snapshot.optDouble("time") > 1 }
            command("measure-preview")
            await("preview measurement", 35000) { lastEvent == "preview-result" }
        } finally { cleanup() }
    }

    @Test fun livePanel() {
        val args = InstrumentationRegistry.getArguments()
        val id = args.getString("trialId")?.toLongOrNull()
        assumeTrue(id != null && id > 0 && BuildConfig.PLAYER_ORIGIN.isNotEmpty())
        val kind = if (args.getString("series") == "true") Kind.Series else Kind.Movie
        val url = requireNotNull(Film(id, "Trial", kind).watchUrl)
        try {
            mount(url, BuildConfig.PLAYER_ORIGIN, setOf(BuildConfig.VIEWER_ORIGIN, BuildConfig.ALTERNATE_VIEWER_ORIGIN))
            command("mute")
            await("mute") { lastEvent == "mute" }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("initial playback", 18000) { !snapshot.optBoolean("paused") && snapshot.optDouble("time") > .3 }
            enter()
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("first pause") { panel && snapshot.optBoolean("paused") }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("play", 14000) { !snapshot.optBoolean("paused") && snapshot.optDouble("time") > .3 }
            assertTrue(panel)
            log("playing")
            assertEquals(0, snapshot.getInt("active"))
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("pause") { panel && snapshot.optBoolean("paused") }
            val start = snapshot.getDouble("time")
            log("paused")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            await("seek") { panel && lastEvent == "seek" && !snapshot.optBoolean("seeking") && kotlin.math.abs(snapshot.optDouble("time") - start - 10) < 1 }
            log("seek")
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            await("restore") { !panel && lastEvent == "restored" && snapshot.optBoolean("full") }
            ui.onNodeWithText("Watchart · Тест панели").assertDoesNotExist()
            assertEquals(start + 10, snapshot.getDouble("time"), 1.0)
            assertTrue(snapshot.optBoolean("paused"))
            log("restored")
            enter("timeout")
            await("watchdog") { !panel && lastEvent == "expired" }
            log("expired")
            await("stock controls") {
                snapshot.optBoolean("seekVisible") && snapshot.optBoolean("playVisible")
            }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("stock play") { !panel && !snapshot.optBoolean("paused") }
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
            await("stock pause") { !panel && snapshot.optBoolean("paused") }
            log("stock input")
            command("finish")
            await("cleanup") { lastEvent == "finish" }
        } finally { cleanup() }
    }
}
