package dev.watchart.tv

import android.view.KeyEvent
import android.view.KeyEvent.*
import androidx.compose.runtime.*
import org.json.JSONObject

internal enum class Control(val label: String, val action: String = "") {
    Previous("Предыдущая серия", "prev"), Rewind("Назад на 10 секунд", "rewind"),
    Play("Воспроизвести"), Forward("Вперёд на 10 секунд", "forward"), Next("Следующая серия", "next"),
    Captions("Субтитры", "language"), Audio("Озвучка", "audio"), Quality("Качество", "quality"),
    Timeline("Перемотка"), Skip("Пропустить")
}

internal class NativePanel(private val series: Boolean) {
    var send: (String) -> Unit = {}
    var active by mutableStateOf(false)
    var visible by mutableStateOf(true)
    var playing by mutableStateOf(false)
    private var reportedTime by mutableDoubleStateOf(0.0)
    private var target by mutableStateOf<Double?>(null)
    val time get() = target ?: reportedTime
    var seekRevision by mutableIntStateOf(0)
        private set
    var duration by mutableDoubleStateOf(0.0)
    var episode by mutableStateOf("")
    var skip by mutableStateOf<SkipKind?>(null)
    var focus by mutableStateOf(Control.Play)
    var interaction by mutableIntStateOf(0)
    var switchingTranslation by mutableStateOf(false)
        private set
    var translationFailed by mutableIntStateOf(0)
        private set
    var awaitingTracks by mutableStateOf(false)
        private set
    var choices by mutableStateOf<List<String>?>(null)
    var selected by mutableIntStateOf(-1)
    var cursor by mutableIntStateOf(0)
    private var previous by mutableStateOf(false)
    private var next by mutableStateOf(false)
    private var pending = ""
    val buttons get() = Control.entries.filter {
        when (it) {
            Control.Previous -> previous
            Control.Next -> next
            Control.Timeline, Control.Skip -> false
            else -> true
        }
    }

    fun receive(data: JSONObject) {
        active = data.optBoolean("panel")
        if (active && data.has("switchingTranslation")) {
            switchingTranslation = data.optBoolean("switchingTranslation")
            visible = true
            focus = Control.Audio
            interaction++
        } else if (!active) {
            switchingTranslation = false
        }
        if (data.optBoolean("translationFailed")) translationFailed++
        if (pending.isEmpty() || data.optString("menu") != pending) return
        val array = data.optJSONArray("choices") ?: return
        awaitingTracks = data.optBoolean("awaitingTracks")
        choices = List(array.length()) { array.optString(it) }
        selected = data.optInt("selected", -1)
        cursor = selected.coerceIn(0, array.length().coerceAtLeast(1) - 1)
        pending = ""
    }

    // Repeat events arrive faster than the web player's progress updates.
    // Keep the preview local so it cannot be recorded as watched progress.
    private fun seek(direction: Int) {
        if (duration > 0) {
            target = (time + direction * 10.0).coerceIn(0.0, duration)
            seekRevision++
        }
        send(if (direction < 0) "rewind" else "forward")
    }

    fun finishPreview() {
        target = null
    }

    fun progress(data: JSONObject) {
        val length = data.optDouble("length", 0.0)
        val position = data.optDouble("time", 0.0)
        if (length > 0 || target == null) {
            reportedTime = position
            duration = length
        }
        target?.let {
            if (length > 0 && (kotlin.math.abs(position - it) < 2.0 || it > length)) finishPreview()
        }
        previous = series && data.optBoolean("prev")
        next = series && data.optBoolean("next")
        val number = data.optInt("episode")
        val newEpisode = if (series && number > 0) "Сезон ${data.optInt("season")}  ·  Серия $number" else ""
        if (newEpisode != episode && number > 0) finishPreview()
        episode = newEpisode
        skip = SkipKind.entries.find { it.name == data.optString("skip") }
        if (playing && !data.optBoolean("playing")) visible = true
        playing = data.optBoolean("playing")
        if ((focus == Control.Skip && skip == null) || (focus == Control.Previous && !previous) ||
            (focus == Control.Next && !next)) focus = Control.Play
    }

    fun hide() {
        visible = false
        pending = ""
        focus = Control.Play
    }

    fun back(leave: () -> Unit) {
        interaction++
        when {
            choices != null -> choices = null
            visible -> hide()
            else -> leave()
        }
    }

    fun key(event: KeyEvent, toggle: () -> Unit, leave: () -> Unit): Boolean {
        val code = event.keyCode
        if (code == KEYCODE_BACK) {
            if (event.action == ACTION_UP && !event.isCanceled) back(leave)
            return true
        }
        val ok = code == KEYCODE_DPAD_CENTER || code == KEYCODE_ENTER || code == KEYCODE_NUMPAD_ENTER
        val arrow = code in KEYCODE_DPAD_UP..KEYCODE_DPAD_RIGHT
        val media = code == KEYCODE_MEDIA_PLAY_PAUSE || code == KEYCODE_SPACE ||
            code == KEYCODE_MEDIA_PLAY || code == KEYCODE_MEDIA_PAUSE
        if (!ok && !arrow && !media) return false
        if (event.action != ACTION_DOWN || (!arrow && event.repeatCount > 0)) return true
        interaction++
        pending = ""
        val direction = if (code == KEYCODE_DPAD_LEFT) -1 else if (code == KEYCODE_DPAD_RIGHT) 1 else 0
        val menu = choices
        when {
            media -> if (!(playing && code == KEYCODE_MEDIA_PLAY || !playing && code == KEYCODE_MEDIA_PAUSE)) toggle()
            menu != null -> when {
                ok -> {
                    if (cursor in menu.indices) send("choose:$cursor")
                    choices = null
                }
                code == KEYCODE_DPAD_UP -> cursor = (cursor - 1).coerceAtLeast(0)
                code == KEYCODE_DPAD_DOWN && cursor < menu.lastIndex -> cursor++
            }
            direction != 0 && (!visible || focus == Control.Timeline) -> seek(direction)
            !visible -> if (ok) toggle() else {
                visible = true
                focus = if (skip != null && code == KEYCODE_DPAD_UP) Control.Skip else Control.Play
            }
            ok -> when (focus) {
                Control.Play, Control.Timeline -> toggle()
                Control.Rewind -> seek(-1)
                Control.Forward -> seek(1)
                Control.Skip -> skip?.let { send("skip:${it.name}") }
                Control.Audio, Control.Quality, Control.Captions -> {
                    pending = focus.action
                    send(pending)
                }
                else -> send(focus.action)
            }
            code == KEYCODE_DPAD_UP -> focus = when {
                focus == Control.Skip -> focus
                focus == Control.Timeline && skip != null -> Control.Skip
                else -> Control.Timeline
            }
            code == KEYCODE_DPAD_DOWN -> when (focus) {
                Control.Skip -> focus = Control.Timeline
                Control.Timeline -> focus = Control.Play
                else -> if (playing) hide()
            }
            direction != 0 && focus != Control.Skip -> {
                val row = buttons
                focus = row.getOrNull(row.indexOf(focus) + direction) ?: focus
            }
        }
        return true
    }
}
