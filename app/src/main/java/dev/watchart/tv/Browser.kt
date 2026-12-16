package dev.watchart.tv

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.net.toUri
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.webkit.*
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

fun openExternal(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    null
} catch (_: ActivityNotFoundException) {
    "На телевизоре нет браузера для этой ссылки"
} catch (_: SecurityException) {
    "Система запретила открытие браузера"
}

private class VideoHost(val exit: () -> Unit) : WebChromeClient() {
    var video by mutableStateOf<View?>(null)
        private set
    private var callback: CustomViewCallback? = null
    var progress by mutableIntStateOf(0)
    var enteredFullscreen = false
        private set

    override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (video != null) return callback.onCustomViewHidden()
        enteredFullscreen = true
        this.callback = callback
        video = view
    }

    override fun onHideCustomView() {
        if (video != null) exit()
    }

    fun release() {
        val current = callback
        callback = null
        video = null
        current?.onCustomViewHidden()
    }
}

private enum class PlayerMode(val hint: String) {
    Playback(""),
    Fields("← →  Выбор меню      OK  Открыть      ↑  К просмотру"),
    Options("↑ ↓  Выбор пункта      OK  Применить      ←  Отмена")
}

// The site keeps keyboard focus in the custom view. Never focus the hint or
// steal an Enter between opening a dropdown and confirming its highlighted row.
private class PlayerFrame(context: Context) : FrameLayout(context) {
    var onBack: () -> Unit = {}
    var series = false
    var field by mutableIntStateOf(0)
        private set
    // Centres of the three upper controls in the TCL player at native scale.
    val targetX get() = 55 + 100 * field
    private var opening = false
    private val focusFirstRow = Runnable {
        opening = false
        if (isAttachedToWindow && mode == PlayerMode.Options) press(KeyEvent.KEYCODE_TAB)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(focusFirstRow)
        super.onDetachedFromWindow()
    }

    var mode by mutableStateOf(PlayerMode.Playback)
        private set

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
            return true
        }
        val horizontal = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
        val confirm = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER
        val up = code == KeyEvent.KEYCODE_DPAD_UP
        val down = code == KeyEvent.KEYCODE_DPAD_DOWN
        if (!confirm && !horizontal && !up && !down) return super.dispatchKeyEvent(event)
        // Send complete pairs. A held OK must never open and confirm in one press.
        if (event.action != KeyEvent.ACTION_DOWN || opening) return true
        if (event.repeatCount > 0 && !(mode == PlayerMode.Options && (up || down))) return true
        when (mode) {
            PlayerMode.Playback -> when {
                confirm -> press(KeyEvent.KEYCODE_SPACE)
                down -> press(code)
                else -> {
                    mode = PlayerMode.Fields
                    if (!series) {
                        if (up) press(code) else moveField(code)
                    }
                }
            }
            PlayerMode.Fields -> when {
                horizontal -> moveField(code)
                up -> mode = PlayerMode.Playback
                else -> {
                    mode = PlayerMode.Options
                    if (series) openField() else press(KeyEvent.KEYCODE_ENTER)
                }
            }
            PlayerMode.Options -> when {
                confirm -> {
                    mode = PlayerMode.Playback
                    press(KeyEvent.KEYCODE_ENTER)
                }
                code == KeyEvent.KEYCODE_DPAD_LEFT -> {
                    mode = PlayerMode.Fields
                    press(KeyEvent.KEYCODE_ESCAPE)
                }
                up || down -> press(code)
            }
        }
        return true
    }

    private fun moveField(code: Int) {
        if (series) {
            val step = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
            field = (field + step).coerceIn(0, 2)
        } else {
            press(KeyEvent.KEYCODE_TAB, if (code == KeyEvent.KEYCODE_DPAD_LEFT) KeyEvent.META_SHIFT_ON else 0)
        }
    }

    private fun openField() {
        // Focus can otherwise start at the bottom transport bar. Tap only on
        // explicit confirmation, at the centre of the visible mint marker.
        val scale = resources.displayMetrics.density
        val now = SystemClock.uptimeMillis()
        opening = true
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, targetX * scale, 27.5f * scale, 0)
            touch.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try {
                dispatchTouchEvent(touch)
            } finally {
                touch.recycle()
            }
        }
        // Wait for the page to expand the list before focusing its first row.
        postDelayed(focusFirstRow, 200)
    }

    private fun press(code: Int, meta: Int = 0) {
        val now = SystemClock.uptimeMillis()
        val key = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD)
        super.dispatchKeyEvent(key)
        super.dispatchKeyEvent(KeyEvent.changeAction(key, KeyEvent.ACTION_UP))
    }
}

private fun WebView.focusPage(): Boolean {
    isFocusableInTouchMode = true
    isFocusable = true
    return requestFocus()
}

// Give the focused player its normal keyboard shortcut. Only the site can
// request a custom fullscreen view. Never change the document or start playback.
private fun WebView.playerFullscreen() {
    if (!isAttachedToWindow || !hasWindowFocus() || !focusPage() || onCheckIsTextEditor()) return
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F, 0, 0,
        android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD)
    dispatchKeyEvent(down)
    dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
}

@Composable
fun Browser(page: Page, close: () -> Unit, open: (Context, String) -> String? = ::openExternal) {
    var attempt by remember(page) { mutableIntStateOf(0) }
    key(page, attempt) { BrowserSession(page, close, open) { attempt++ } }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserSession(page: Page, close: () -> Unit, open: (Context, String) -> String?, retry: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val leave = remember {
        var closed = false
        fun() {
            if (!closed) {
                closed = true
                close()
            }
        }
    }
    val host = remember { VideoHost(leave) }
    val external = remember { FocusRequester() }
    val expand = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    var manual by remember { mutableStateOf(!page.autoFullscreen) }
    var timedOut by remember { mutableStateOf(false) }
    var loaded by remember(page) { mutableStateOf(false) }
    var browserError by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf(false) }
    val composeView = LocalView.current
    fun focusToolbar(browser: WebView?) {
        // Chromium can retain native keyboard focus after a scroll even when
        // the Compose button has already received logical focus.
        browser?.isFocusable = false
        composeView.requestFocus()
        if (browser == null || failure) external.requestFocus() else expand.requestFocus()
    }
    val web = remember {
        try {
            object : WebView(context) {
                // Chromium can consume these keys before an OnKeyListener sees them.
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val code = event.keyCode
                    return when {
                        host.video != null -> super.dispatchKeyEvent(event)
                        !manual && code != KeyEvent.KEYCODE_F && code != KeyEvent.KEYCODE_BACK -> true
                        code == KeyEvent.KEYCODE_MENU ||
                            (code == KeyEvent.KEYCODE_DPAD_UP && !canScrollVertically(-1)) -> {
                            if (event.action == KeyEvent.ACTION_DOWN) focusToolbar(this)
                            true
                        }
                        code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                            code == KeyEvent.KEYCODE_DPAD_CENTER -> {
                            val mapped = if (code == KeyEvent.KEYCODE_DPAD_CENTER) KeyEvent.KEYCODE_ENTER
                                else KeyEvent.KEYCODE_TAB
                            val meta = if (code == KeyEvent.KEYCODE_DPAD_LEFT) KeyEvent.META_SHIFT_ON else 0
                            super.dispatchKeyEvent(KeyEvent(event.downTime, event.eventTime, event.action, mapped,
                                event.repeatCount, meta, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                                android.view.InputDevice.SOURCE_KEYBOARD))
                            true
                        }
                        else -> super.dispatchKeyEvent(event)
                    }
                }
            }.apply {
                // Chromium treats WRAP_CONTENT as a zero-height CSS viewport for
                // percentage sizing, even if Compose fills the AndroidView.
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                // Render at native TV resolution. The density-adjusted default
                // would halve the available CSS height on a 1080p TV.
                setInitialScale(100)
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isFocusable = true
                isFocusableInTouchMode = true
                webChromeClient = host
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                        loaded = false
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (view.url == url) loaded = true
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        request.url.scheme !in listOf("https", "http")

                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String) =
                        url.toUri().scheme !in listOf("https", "http")

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) failure = true
                    }
                    // HTTP responses including 404 are left to the site.
                }
                loadUrl(page.url)
            }
        } catch (_: RuntimeException) { null }
    }
    val video = host.video
    val error = when {
        web == null -> "Встроенный браузер недоступен"
        failure -> "Не удалось загрузить страницу"
        timedOut -> "Плеер не перешёл в полноэкранный режим"
        else -> null
    }
    LaunchedEffect(manual, video, error) {
        if (manual || video != null || error != null) return@LaunchedEffect
        delay(15000)
        timedOut = true
    }
    LaunchedEffect(loaded, manual, video, error) {
        if (!loaded || manual || error != null || web == null || video != null) return@LaunchedEffect
        // Player scripts can become ready later than the surrounding document.
        for (wait in listOf(1500L, 3500L)) {
            delay(wait)
            if (host.enteredFullscreen) break
            web.playerFullscreen()
        }
    }
    BackHandler { leave() }
    DisposableEffect(web, owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> web?.onResume()
                Lifecycle.Event.ON_PAUSE -> web?.onPause()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            host.release()
            web?.stopLoading()
            web?.destroy()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        when {
            event.keyCode == KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) leave()
                true
            }
            video != null -> false
            !manual -> error == null
            event.keyCode == KeyEvent.KEYCODE_MENU -> {
                if (event.action == KeyEvent.ACTION_DOWN) focusToolbar(web)
                true
            }
            !failure && web != null && !web.hasFocus() && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) web.focusPage()
                true
            }
            else -> false
        }
    }) {
        Column {
            if (manual) Row(Modifier.fillMaxWidth().background(Night).padding(horizontal = 22.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("Назад", Modifier.size(32.dp).focusRequester(back).focusProperties {
                    right = if (web != null && !failure) expand else external
                }, icon = Icons.AutoMirrored.Filled.ArrowBack,
                    iconOnly = true, onClick = leave)
                Text(page.title, Modifier.weight(1f), color = White, fontSize = 16.sp,
                    overflow = TextOverflow.Ellipsis, maxLines = 1)
                if (web != null && !failure) {
                    Action("На весь экран", Modifier.height(32.dp).focusRequester(expand).focusProperties {
                        left = back
                        right = external
                    }, primary = true) {
                        if (host.video == null) web.playerFullscreen()
                    }
                }
                Action("Внешний браузер", Modifier.height(32.dp).focusRequester(external).focusProperties {
                    left = if (web != null && !failure) expand else back
                }) {
                    browserError = open(context, page.url)
                }
            }
            if (browserError != null) Text(browserError!!, Modifier.padding(10.dp), color = Mint, fontSize = 17.sp)
            if (manual && host.progress < 100 && !failure && web != null) {
                Box(Modifier.fillMaxWidth(host.progress.coerceAtLeast(4) / 100f).height(3.dp).background(Mint))
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (web != null) AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
                if (manual && (failure || web == null)) Column(Modifier.fillMaxSize().background(Night),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(if (web == null) "Встроенный браузер недоступен" else "Не удалось загрузить страницу",
                        color = White, fontSize = 22.sp)
                    if (web != null) {
                        Spacer(Modifier.height(16.dp))
                        Action("Повторить") {
                            failure = false
                            web.loadUrl(page.url)
                            web.focusPage()
                        }
                    }
                }
            }
        }
        if (video != null) {
            val frame = remember(video) { PlayerFrame(context) }
            AndroidView(
                factory = {
                    frame.apply {
                        onBack = leave
                        series = page.series
                        setBackgroundColor(android.graphics.Color.BLACK)
                        addView(video, FrameLayout.LayoutParams(-1, -1))
                        video.requestFocus()
                    }
                },
                modifier = Modifier.fillMaxSize(), onRelease = { it.removeAllViews() }
            )
            if (page.series && frame.mode == PlayerMode.Fields) {
                Box(Modifier.offset(x = (frame.targetX - 47).dp, y = 7.dp)
                    .size(94.dp, 41.dp).border(3.dp, Mint, RoundedCornerShape(7.dp)))
            }
            if (frame.mode != PlayerMode.Playback) {
                Text(frame.mode.hint, color = White, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 74.dp)
                        .background(Night.copy(.94f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp))
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = !manual && video == null, enter = EnterTransition.None, exit = fadeOut(tween(180))
        ) {
            PlayerCover(page, error, retry, { manual = true }, leave)
        }
    }
    LaunchedEffect(failure, manual, video, error) {
        when {
            video != null -> video.requestFocus()
            manual && (web == null || failure) -> focusToolbar(web)
            !manual && error != null -> web?.isFocusable = false
            else -> web?.focusPage()
        }
    }
}
