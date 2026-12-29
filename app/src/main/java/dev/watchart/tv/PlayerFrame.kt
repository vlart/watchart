package dev.watchart.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.*
import android.view.KeyEvent.*
import android.widget.FrameLayout
import androidx.compose.runtime.*

private enum class Mode(val hint: String) {
    Idle(""),
    Top("← →  Выбор меню      OK  Открыть      ↓  К управлению"),
    List("↑ ↓  Выбор пункта      OK  Применить      Назад  Отмена"),
    Bottom("← →  Выбор кнопки      OK  Выбрать      ↑  К меню"),
    Skip(""),
    Seek("← →  Перемотка      OK  Готово      ↑  К меню"),
    Settings("↑ ↓  Выбор пункта      OK  Выбрать      Назад  Закрыть")
}

private enum class Button { Play, Timeline, Previous, Next, Volume, Captions, Settings, Fullscreen }

internal class PlayerFrame @JvmOverloads constructor(context: Context, private val options: PlayerOptions = PlayerOptions()) : FrameLayout(context) {
    var onBack: () -> Unit = {}
    var userInput = false
        private set
    var custom = false
    fun panelToggle() = press(KEYCODE_SPACE)
    var series = false
    var window: Window? = null
    private val scale = resources.displayMetrics.density
    private var mode by mutableStateOf(Mode.Idle)
    val hint get() = if (mode == Mode.Skip) "←  Отмена      OK  ${prompt?.kind?.title.orEmpty()}" else mode.hint
    val settingsOpen get() = mode == Mode.Settings
    private var field = 0
    private var button = 0
    private var playing = false
    private var pending = false
    private var retriedTop = false
    private var revealed = false
    private var mounted = false
    private val queued = ArrayDeque<Int>()
    private var fields = emptyList<RectF>()
    private var bottom = emptyList<Pair<Button, RectF>>()
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xff73f5d2.toInt()
        strokeWidth = 3 * scale
        style = Paint.Style.STROKE
    }

    private val hide = Runnable {
        if (playing && mode != Mode.List && mode != Mode.Settings && !pending) {
            mode = Mode.Idle
            removeCallbacks(checkSkip)
            prompt = null
            scheduleAuto()
            revealed = false
            removeCallbacks(keepVisible)
            mouse(MotionEvent.ACTION_HOVER_EXIT)
            invalidate()
        }
    }

    private val keepVisible = object : Runnable {
        override fun run() {
            if (!mounted || mode == Mode.Idle) return
            if (mode != Mode.List && mode != Mode.Settings) {
                wake()
                if (mode == Mode.Top) syncTop()
            }
            postDelayed(this, 1200)
        }
    }

    private fun refresh() {
        scheduleAuto()
        scheduleSkipCheck()
        invalidate()
        removeCallbacks(hide)
        removeCallbacks(keepVisible)
        if (mode == Mode.Top || mode == Mode.Bottom || mode == Mode.Seek) postDelayed(keepVisible, 1200)
        if (playing && mode != Mode.List && mode != Mode.Settings) postDelayed(hide, 4000)
    }

    // Chromium sometimes moves Android focus out of its fullscreen view
    // after a menu closes. Restore it after the current focus change finishes.
    private val restoreInput = Runnable {
        if (mounted && hasWindowFocus() && !hasFocus()) {
            if (descendantFocusability == FOCUS_BLOCK_DESCENDANTS) requestFocus()
            else getChildAt(0)?.requestFocus()
        }
    }

    private val focusChanged = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
        if (!hasFocus()) post(restoreInput)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) post(restoreInput)
        scheduleAuto()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        mounted = true
        viewTreeObserver.addOnGlobalFocusChangeListener(focusChanged)
        post(restoreInput)
        postDelayed(initialFocus, 360)
        watchPlayFocus()
    }

    private val initialFocus = Runnable {
        if (!custom && mode == Mode.Idle && !playing) wake()
    }

    // A source change can steal focus after the network request completes.
    // Only advance past Play when its blue highlight is actually present.
    private var lastFocusMove = 0L
    private val checkPlay = Runnable { clearPlayFocus() }

    private fun watchPlayFocus() {
        removeCallbacks(checkPlay)
        for (delay in 360L..5400L step 360L) postDelayed(checkPlay, delay)
        postDelayed(checkPlay, 8000)
        postDelayed(checkPlay, 12000)
    }

    // Do not advance again while Chromium is fading out the previous focus.
    private fun canClearFocus() = !custom && mounted && !pending && SystemClock.uptimeMillis() - lastFocusMove > 500 &&
        (mode == Mode.Top || mode == Mode.Idle && !playing || mode == Mode.Bottom)

    private fun clearPlayFocus() {
        if (!canClearFocus()) return
        PlayerBars.read(this, false) { bars ->
            if (canClearFocus() && bars.playFocused) {
                lastFocusMove = SystemClock.uptimeMillis()
                press(KEYCODE_TAB)
            }
        }
    }

    // Changing a track can resize the menu. Keep the selected field by index.
    private fun syncTop() {
        if (!mounted || pending || mode != Mode.Top) return
        PlayerBars.read(this, true) { bars ->
            if (!mounted || pending || mode != Mode.Top) return@read
            if (bars.fields.size >= fields.size && bars.fields.isNotEmpty()) {
                fields = bars.fields
                invalidate()
            }
            if (!isFocused && bars.topFocus >= 0 && canClearFocus()) {
                lastFocusMove = SystemClock.uptimeMillis()
                repeat(bars.fields.size - bars.topFocus) { press(KEYCODE_TAB) }
            }
        }
    }

    private val clearNativeFocus = Runnable { syncTop() }

    // While the remote is selecting a menu, let Android own keyboard focus.
    // The web player may otherwise refocus Play asynchronously on a source change.
    private fun holdMenuFocus() {
        removeCallbacks(checkPlay)
        isFocusableInTouchMode = true
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        requestFocus()
    }

    private fun focusPlayer() {
        if (descendantFocusability != FOCUS_BLOCK_DESCENDANTS) return
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        getChildAt(0)?.requestFocus()
    }

    private fun restoreTop() {
        mode = Mode.Top
        wake()
        removeCallbacks(clearNativeFocus)
        holdMenuFocus()
        postDelayed(clearNativeFocus, 180)
    }

    override fun onDetachedFromWindow() {
        mounted = false
        stopAuto()
        skipRequest++
        removeCallbacks(checkSkip)
        viewTreeObserver.removeOnGlobalFocusChangeListener(focusChanged)
        removeCallbacks(restoreInput)
        removeCallbacks(initialFocus)
        removeCallbacks(clearNativeFocus)
        removeCallbacks(checkPlay)
        removeCallbacks(hide)
        removeCallbacks(keepVisible)
        removeCallbacks(readBars)
        removeCallbacks(checkSettings)
        removeCallbacks(firstOption)
        queued.clear()
        super.onDetachedFromWindow()
    }

    private fun selected() = when (mode) {
        Mode.Skip -> prompt?.box
        Mode.Top -> fields.getOrNull(field)
        Mode.Bottom, Mode.Seek -> bottom.getOrNull(button)?.second
        else -> null
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!revealed) return
        val box = selected() ?: return
        if (mode == Mode.Seek) outline.color = 0xffffffff.toInt() else outline.color = 0xff73f5d2.toInt()
        canvas.drawRoundRect(box, 6 * scale, 6 * scale, outline)
    }

    // A mouse move wakes web controls without a click, seek, or play/pause.
    private var mouseEntered = false
    private var jitter = 0f
    private fun wake() {
        if (!mouseEntered) mouse(MotionEvent.ACTION_HOVER_ENTER)
        jitter = if (jitter == 0f) 3f else 0f
        mouse(MotionEvent.ACTION_HOVER_MOVE)
    }

    private fun mouse(action: Int) {
        val now = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply { x = width * .62f + jitter; y = height * .39f }
        val event = MotionEvent.obtain(now, now, action, 1, arrayOf(pointer), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        try { dispatchGenericMotionEvent(event) } finally { event.recycle() }
        mouseEntered = action != MotionEvent.ACTION_HOVER_EXIT
    }

    private fun press(code: Int) {
        focusPlayer()
        val now = SystemClock.uptimeMillis()
        val key = KeyEvent(now, now, ACTION_DOWN, code, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        super.dispatchKeyEvent(key)
        super.dispatchKeyEvent(KeyEvent.changeAction(key, ACTION_UP))
    }

    private fun tap(box: RectF) {
        focusPlayer()
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, box.centerX(), box.centerY(), 0)
            touch.source = InputDevice.SOURCE_TOUCHSCREEN
            try { dispatchTouchEvent(touch) } finally { touch.recycle() }
        }
    }

    fun playbackChanged(active: Boolean) {
        if (playing == active) return
        playing = active
        if (active) removeCallbacks(checkPlay)
        refresh()
    }

    private fun togglePlayback() {
        mode = Mode.Idle
        revealed = false
        removeCallbacks(checkPlay)
        press(KEYCODE_SPACE)
        playing = !playing
        if (playing) mouse(MotionEvent.ACTION_HOVER_EXIT) else wake()
    }

    private var prompt by mutableStateOf<SkipPrompt?>(null)
    private var beforeSkip = Mode.Idle
    private var skipRequest = 0
    private var autoRequest = 0
    private var candidate: SkipPrompt? = null
    private var handled: SkipKind? = null
    private var misses = 0

    private fun autoAllowed() = !custom && (options.skipIntro || options.skipEnding) && mounted &&
        playing && mode == Mode.Idle && !pending && hasWindowFocus() && isShown &&
        windowVisibility == VISIBLE && android.os.Build.VERSION.SDK_INT >= 26

    private fun stopAuto() {
        autoRequest++
        removeCallbacks(autoCheck)
        candidate = null
    }

    private fun scheduleAuto() {
        stopAuto()
        if (autoAllowed()) postDelayed(autoCheck, 850)
    }

    // Probe only during uninterrupted playback. A stable prompt is clicked
    // once, then stays suppressed until it disappears or a new kind appears.
    private val autoCheck = object : Runnable {
        override fun run() {
            if (!autoAllowed()) return
            val request = autoRequest
            PlayerBars.skipPrompt(this@PlayerFrame) { current ->
                if (request != autoRequest || !autoAllowed()) return@skipPrompt
                if (current == null) {
                    if (++misses >= 2) handled = null
                } else {
                    misses = 0
                    if (current.kind != handled && current.kind.enabled(options) && current.matches(candidate)) {
                        handled = current.kind
                        tap(current.box)
                    }
                }
                candidate = current
                if (request == autoRequest && autoAllowed()) {
                    val confirm = current != null && current.kind != handled && current.kind.enabled(options)
                    postDelayed(this, if (confirm) 350 else 900)
                }
            }
        }
    }

    private fun findSkip() {
        val request = ++skipRequest
        pending = true
        PlayerBars.skipPrompt(this) { target ->
            if (!mounted || request != skipRequest) return@skipPrompt
            if (target != null) {
                // A manual selection, including cancellation, takes precedence.
                handled = target.kind
                misses = 0
                beforeSkip = mode
                prompt = target
                mode = Mode.Skip
                revealed = true
            } else if (mode == Mode.Idle) {
                press(KEYCODE_DPAD_RIGHT)
            }
            finishTransition()
        }
    }

    private fun leaveSkip() {
        mode = beforeSkip
        revealed = mode != Mode.Idle
        prompt = null
    }

    private val checkSkip = Runnable {
        val request = ++skipRequest
        PlayerBars.skipPrompt(this) { current ->
            if (!mounted || request != skipRequest || mode != Mode.Skip) return@skipPrompt
            if (current == null || !current.matches(prompt)) {
                leaveSkip()
                refresh()
            } else {
                scheduleSkipCheck()
            }
        }
    }

    private fun scheduleSkipCheck() {
        removeCallbacks(checkSkip)
        if (mode == Mode.Skip && !pending) postDelayed(checkSkip, 400)
    }

    private fun confirmSkip() {
        val request = ++skipRequest
        pending = true
        PlayerBars.skipPrompt(this) { current ->
            if (!mounted || request != skipRequest || mode != Mode.Skip) return@skipPrompt
            if (current != null && current.matches(prompt)) tap(current.box)
            mode = Mode.Idle
            revealed = false
            prompt = null
            finishTransition()
        }
    }

    private fun showBar(top: Boolean) {
        mode = if (top) Mode.Top else Mode.Bottom
        button = 0
        retriedTop = false
        revealed = false
        pending = true
        wake()
        postDelayed(readBars, 220)
    }

    private val readBars = object : Runnable {
        override fun run() {
            val top = mode == Mode.Top
            PlayerBars.read(this@PlayerFrame, top) { layout ->
                if (!mounted || !pending || mode != (if (top) Mode.Top else Mode.Bottom)) return@read
                if (top) {
                    // Some players are still fading in when the first frame arrives.
                    if (layout.fields.isEmpty() && !retriedTop) {
                        retriedTop = true
                        wake()
                        postDelayed(this, 240)
                        return@read
                    }
                    fields = layout.fields
                    field = field.coerceIn(0, fields.lastIndex.coerceAtLeast(0))
                    if (fields.isEmpty()) {
                        mode = Mode.Idle
                        queued.clear()
                    }
                } else {
                    bottom = controls(layout.captions)
                }
                revealed = mode != Mode.Idle
                finishTransition()
            }
        }
    }

    private fun controls(captions: Boolean): List<Pair<Button, RectF>> {
        val items = mutableListOf(Button.Play, Button.Timeline)
        if (series) items.addAll(listOf(Button.Previous, Button.Next))
        items.add(Button.Volume)
        if (captions) items.add(Button.Captions)
        items.add(Button.Settings)
        items.add(Button.Fullscreen)
        val y = height - 27f * scale
        return items.mapIndexed { i, item ->
            val x = if (i == 0) 26f * scale else width - (26f + 35f * (items.lastIndex - i)) * scale
            val box = if (item == Button.Timeline)
                RectF(46f * scale, y - 8 * scale, x - 76 * scale, y + 8 * scale)
            else RectF(x - 16 * scale, y - 17 * scale, x + 16 * scale, y + 17 * scale)
            item to box
        }
    }

    private val firstOption = Runnable {
        if (mode == Mode.List) {
            PlayerBars.hasSearch(this, fields[field]) { search ->
                if (!mounted || mode != Mode.List) return@hasSearch
                if (queued.firstOrNull() != KEYCODE_BACK) {
                    repeat(if (search) 2 else 1) { press(KEYCODE_TAB) }
                }
                finishTransition()
            }
        } else {
            if (mode == Mode.Settings) press(KEYCODE_TAB)
            finishTransition()
        }
    }

    private val checkSettings = Runnable {
        PlayerBars.settingsVisible(this) { open ->
            if (mounted && mode == Mode.Settings) {
                if (!open) mode = Mode.Bottom
                finishTransition()
            }
        }
    }

    private fun finishTransition() {
        pending = false
        refresh()
        while (queued.isNotEmpty() && !pending) {
            val next = queued.removeFirst()
            if (next == KEYCODE_BACK) back() else handle(next)
        }
    }

    fun back() {
        stopAuto()
        skipRequest++
        removeCallbacks(checkSkip)
        // OK may still be waiting for the row to become visible.
        if (pending && mode == Mode.Top && KEYCODE_DPAD_CENTER in queued) {
            queued.clear()
            return
        }
        queued.clear()
        if (mode != Mode.List && mode != Mode.Settings) return onBack()
        if (pending) {
            queued.addLast(KEYCODE_BACK)
            return
        }
        removeCallbacks(firstOption)
        removeCallbacks(checkSettings)
        pending = false
        if (mode == Mode.List) {
            // Escape can dismiss Chromium fullscreen. Toggle the same menu instead.
            tap(fields[field])
            restoreTop()
        } else {
            bottom.getOrNull(button)?.let { tap(it.second) }
            mode = Mode.Bottom
        }
        wake()
        refresh()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == ACTION_DOWN) userInput = true
        if (code == KEYCODE_BACK) {
            if (event.action == ACTION_UP && !event.isCanceled) back()
            return true
        }
        val ok = code == KEYCODE_DPAD_CENTER || code == KEYCODE_ENTER || code == KEYCODE_NUMPAD_ENTER
        if (!ok && code !in KEYCODE_DPAD_UP..KEYCODE_DPAD_RIGHT) {
            if (event.action == ACTION_DOWN && event.repeatCount == 0) {
                when (code) {
                    KEYCODE_MEDIA_PLAY -> playing = true
                    KEYCODE_MEDIA_PAUSE, KEYCODE_MEDIA_STOP -> playing = false
                    KEYCODE_MEDIA_PLAY_PAUSE -> playing = !playing
                }
                scheduleAuto()
            }
            focusPlayer()
            return super.dispatchKeyEvent(event)
        }
        if (event.action != ACTION_DOWN || (event.repeatCount > 0 && (ok || pending ||
                (mode != Mode.Seek && mode != Mode.List && mode != Mode.Settings)))) return true
        removeCallbacks(initialFocus)
        val key = if (ok) KEYCODE_DPAD_CENTER else code
        if (pending) {
            if (queued.size < 6) queued.addLast(key)
        } else handle(key)
        return true
    }

    private fun handle(code: Int) {
        when (mode) {
            Mode.Idle -> when (code) {
                KEYCODE_DPAD_CENTER -> togglePlayback()
                KEYCODE_DPAD_DOWN -> showBar(false)
                KEYCODE_DPAD_UP -> { field = 0; showBar(true) }
                KEYCODE_DPAD_RIGHT -> findSkip()
                else -> press(code)
            }
            Mode.Top -> when (code) {
                KEYCODE_DPAD_LEFT -> field = (field - 1).coerceAtLeast(0)
                KEYCODE_DPAD_RIGHT -> if (field == fields.lastIndex) findSkip() else field++
                KEYCODE_DPAD_DOWN -> showBar(false)
                KEYCODE_DPAD_UP -> mode = Mode.Idle
                KEYCODE_DPAD_CENTER -> {
                    pending = true
                    mode = Mode.List
                    tap(fields[field])
                    postDelayed(firstOption, 300)
                }
            }
            Mode.List -> when (code) {
                KEYCODE_DPAD_CENTER -> {
                    press(KEYCODE_ENTER)
                    restoreTop()
                }
                KEYCODE_DPAD_UP, KEYCODE_DPAD_DOWN -> press(code)
            }
            Mode.Bottom -> when (code) {
                KEYCODE_DPAD_UP -> showBar(true)
                KEYCODE_DPAD_DOWN -> mode = Mode.Idle
                KEYCODE_DPAD_LEFT -> if (button == 0) findSkip() else button--
                KEYCODE_DPAD_RIGHT -> if (button == bottom.lastIndex) findSkip() else button++
                KEYCODE_DPAD_CENTER -> when (bottom[button].first) {
                    Button.Play -> togglePlayback()
                    Button.Timeline -> mode = Mode.Seek
                    Button.Settings -> {
                        mode = Mode.Settings
                        pending = true
                        tap(bottom[button].second)
                        postDelayed(firstOption, 200)
                    }
                    else -> tap(bottom[button].second)
                }
            }
            Mode.Skip -> when (code) {
                KEYCODE_DPAD_CENTER -> confirmSkip()
                KEYCODE_DPAD_UP -> showBar(true)
                KEYCODE_DPAD_DOWN -> showBar(false)
                KEYCODE_DPAD_LEFT -> leaveSkip()
            }
            Mode.Seek -> when (code) {
                KEYCODE_DPAD_UP -> showBar(true)
                KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT -> press(code)
                else -> mode = Mode.Bottom
            }
            Mode.Settings -> {
                if (code == KEYCODE_DPAD_CENTER) {
                    press(KEYCODE_ENTER)
                    pending = true
                    postDelayed(checkSettings, 350)
                } else press(code)
            }
        }
        refresh()
    }
}
