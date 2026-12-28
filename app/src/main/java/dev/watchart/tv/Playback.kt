package dev.watchart.tv

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.webkit.WebView
import androidx.core.net.toUri
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import org.json.JSONObject

// One observer per browser session. Only the configured viewer and its direct
// player frame participate. Neither receives access to Android storage.
internal class Playback(
    private val page: Page,
    private val previous: Progress?,
    private val viewer: String = page.player?.viewer.orEmpty(),
    private val player: String = page.player?.initialOrigin.orEmpty(),
    val panel: NativePanel? = null,
    private val suggest: ((String) -> Unit)? = null,
    private val save: (Progress, Boolean) -> Unit
) {
    private var enabled = false
    private var watching = true
    private var controls: JavaScriptReplyProxy? = null
    private var requested: String? = null
    private var accepted = false
    var sendingEnter = false
        private set
    var ready = false
        private set
    private var offer = false
    private var nextAvailable = false
    private var targetAt = 0L
    private var observed: Progress? = null
    private var confirmed = page.targetEpisode == null
    private var matchedAt: Long? = null
    private var started = false
    private var seriesMatches = false
    private var playing = false
    private var startRequested = false
    private var frame: PlayerFrame? = null

    fun attach(web: WebView) {
        val bridge = page.player ?: return
        if (!page.autoFullscreen || !page.url.startsWith("https://") ||
            viewer.isEmpty() ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val viewers = setOf(viewer, bridge.alternateViewer).filterTo(mutableSetOf()) { it.isNotEmpty() }
        fun asset(name: String) = web.context.assets.open("${bridge.assetDirectory}/$name")
            .bufferedReader().use { it.readText() }
        if (suggest != null) {
            WebViewCompat.addWebMessageListener(web, "WatchartDiscovery", viewers) { view, message, source, main, _ ->
                if (watching && main && !ready && !started && origin(view.url) in viewers &&
                    origin(view.url) == origin(source.toString()) &&
                    message.type == WebMessageCompat.TYPE_STRING) {
                    playerOrigin(message.data.orEmpty())?.takeIf { it != player && it !in viewers }?.let(suggest)
                }
            }
            val probe = asset("player-discovery.js")
            WebViewCompat.addDocumentStartJavaScript(web, probe, setOf("*"))
        }
        if (player.isEmpty()) return
        val origins = setOf(player)
        var script = asset("playback.js")
        if (panel != null) {
            val code = asset("panel.js")
            script = script.replace("/*panel*/null", "($code)(send, text, ${page.series})")
        }
        WebViewCompat.addWebMessageListener(web, "WatchartPlayback", origins) { view, message, source, main, reply ->
            if (!watching || main || origin(view.url) !in viewers || origin(source.toString()) != player) return@addWebMessageListener
            if (message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
            val raw = message.data?.takeIf { it.length <= 16384 } ?: return@addWebMessageListener
            val data = runCatching { JSONObject(raw) }.getOrNull() ?: return@addWebMessageListener
            if (data.has("panel")) {
                if (controls === reply && arming) {
                    panel?.receive(data)
                    if (data.optBoolean("translationStart") && view.hasWindowFocus()) frame?.panelToggle()
                }
            } else if (data.has("pausedAtStart")) {
                val current = frame ?: return@addWebMessageListener
                if (startRequested && controls === reply && canStart(current)) {
                    startRequested = false
                    current.panelToggle()
                }
            } else if (data.has("confirmedEpisode")) {
                if (matchesTarget(data.optInt("confirmedSeason"), data.optInt("confirmedEpisode"))) confirmed = true
            } else if (data.has("focused")) {
                if (!accepted && requested != null && data.optString("focused") == requested &&
                    controls === reply && view.hasFocus() && view.hasWindowFocus() && view.isShown) {
                    accepted = true
                    sendingEnter = true
                    try {
                        val now = SystemClock.uptimeMillis()
                        val key = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER,
                            0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
                        view.dispatchKeyEvent(key)
                        view.dispatchKeyEvent(KeyEvent.changeAction(key, KeyEvent.ACTION_UP))
                    } finally { sendingEnter = false }
                }
            } else {
                controls = reply
                receive(data)
            }
        }
        val selection = if (page.targetEpisode != null) "[${page.targetSeason ?: 0},${page.targetEpisode}]" else "null"
        WebViewCompat.addDocumentStartJavaScript(web, script.replace("/*target*/null", selection), origins)
        enabled = true
    }

    private fun origin(url: String?): String? {
        val uri = (url ?: return null).toUri()
        return uri.scheme + "://" + uri.authority
    }

    private fun matchesTarget(season: Int, episode: Int) =
        episode == page.targetEpisode && (page.targetSeason == 0 || season == page.targetSeason)

    private fun receive(data: JSONObject) {
        if (data.optBoolean("switchingTranslation")) return
        if (panel?.active == true) panel.progress(data)
        ready = data.optBoolean("controls")
        offer = data.optBoolean("resume")
        nextAvailable = data.optBoolean("next")
        targetAt = SystemClock.uptimeMillis()
        seriesMatches = previous?.episode != null && previous.season != null &&
            data.optInt("episode") == previous.episode && data.optInt("season") == previous.season
        if (!confirmed) {
            // Confirm from repeated player readings even if the one-shot acknowledgement was missed.
            if (!matchesTarget(data.optInt("season"), data.optInt("episode"))) {
                matchedAt = null
                return
            }
            val since = matchedAt ?: targetAt
            matchedAt = since
            if (targetAt - since < 2200 && !data.optBoolean("playing")) return
            confirmed = true
        }
        val wasPlaying = playing
        playing = data.optBoolean("playing")
        if (playing != wasPlaying) frame?.playbackChanged(playing)
        if (playing || accepted && !offer && data.optDouble("time") >= 1.0) started = true
        if (!started || (offer && page.targetEpisode == null)) return
        val progress = Progress.read(data) ?: return
        if (page.series && progress.episode == null) return
        if (observed != progress || wasPlaying != playing) {
            observed = progress
            save(progress, !playing || progress.ended)
        }
    }

    private var arming = false

    fun focusPlayer() {
        controls?.postMessage("focusPlayer")
    }

    private fun untouched(current: PlayerFrame) =
        !current.userInput && (panel?.interaction ?: 0) == 0

    private fun canStart(current: PlayerFrame) =
        watching && frame === current && current.hasWindowFocus() && current.isShown &&
            ready && confirmed && !playing && untouched(current) &&
            !(offer && page.resume && page.targetEpisode == null)

    suspend fun startIfPaused(current: PlayerFrame) {
        if (!enabled) return
        // Never blindly toggle Space: the site may already be playing or buffering.
        repeat(32) {
            delay(250)
            if (playing || !untouched(current)) return
            if (it >= 4 && canStart(current)) {
                startRequested = true
                try {
                    controls?.postMessage("checkPaused")
                    delay(750)
                } finally {
                    startRequested = false
                }
                return
            }
        }
    }

    suspend fun armPanel() {
        if (!enabled || panel == null) return
        arming = true
        panel.send = { controls?.postMessage("panel:$it") }
        repeat(80) {
            if (panel.active) return
            if (ready) panel.send("arm")
            delay(100)
        }
        if (!panel.active) restoreControls()
    }

    fun restoreControls() {
        arming = false
        panel?.send?.invoke("off")
        panel?.active = false
    }

    fun bind(player: PlayerFrame?) {
        frame = player
        if (playing) player?.playbackChanged(true)
    }

    fun flush() = observed?.let { save(it, true) }

    fun close() {
        watching = false
        frame = null
        flush()
    }

    suspend fun chooseEpisode(): Boolean {
        if (page.targetEpisode == null) return true
        if (!enabled) return false
        val end = SystemClock.uptimeMillis() + 22000
        while (watching && SystemClock.uptimeMillis() < end) {
            if (confirmed) return true
            delay(280)
        }
        return false
    }

    suspend fun prepare(web: WebView) {
        if (!enabled || !page.resume || accepted ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val deadline = SystemClock.uptimeMillis() + 4200
        val next = page.series && previous?.complete == true
        try {
            while (SystemClock.uptimeMillis() < deadline && !started && !accepted) {
                val now = SystemClock.uptimeMillis()
                if (ready && !offer && (!next || !seriesMatches) && now > deadline - 3500) return
                val action = when {
                    offer -> "resume"
                    next && seriesMatches && nextAvailable -> "next"
                    else -> null
                }
                if (action != null && now - targetAt < 550 && web.hasWindowFocus() && web.isShown) {
                    web.requestFocus()
                    requested = action
                    controls?.postMessage(action)
                    delay(240)
                } else delay(90)
            }
            if (accepted) delay(450)
        } finally {
            requested = null
        }
    }
}
