package dev.watchart.tv

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.core.view.doOnPreDraw
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.webkit.*
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

private class VideoHost(val exit: () -> Unit, val trace: StartupTrace?) : WebChromeClient() {
    var video by mutableStateOf<View?>(null)
        private set
    private var callback: CustomViewCallback? = null
    var progress by mutableIntStateOf(0)
    var enteredFullscreen = false
        private set

    override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (video != null) return callback.onCustomViewHidden()
        trace?.mark("fullscreen_callback")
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

private fun WebView.focusPage(): Boolean {
    isFocusableInTouchMode = true
    isFocusable = true
    return requestFocus()
}

// Give the focused player its normal keyboard shortcut. Only the site can
// request a custom fullscreen view. Never change the document when requesting fullscreen.
private fun WebView.playerFullscreen() {
    if (!isAttachedToWindow || !hasWindowFocus() || !focusPage() || onCheckIsTextEditor()) return
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F, 0, 0,
        android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD)
    dispatchKeyEvent(down)
    dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
}

@Composable
internal fun Browser(page: Page, close: () -> Unit, options: PlayerOptions = PlayerOptions(),
    library: Library? = null, origins: PlayerOrigins? = null,
    open: (Context, String) -> String? = ::openExternal) {
    var attempt by remember(page) { mutableIntStateOf(0) }
    var trial by remember(page) { mutableStateOf<String?>(null) }
    key(page, attempt) {
        val player = trial ?: origins?.current ?: page.player?.initialOrigin.orEmpty()
        val playback = remember {
            val trace = page.startup?.attempt(attempt)
            trace?.mark("browser")
            val film = library?.card?.film
            val history = library?.history
            Playback(page, history?.items?.find { it.film.id == film?.id }?.progress,
                player = player, trace = trace,
                suggest = if (origins == null || trial != null) null else { address ->
                    // A document-start script requires a new WebView. Only retry once per launch.
                    if (trial == null && origins.allowed(address)) {
                        trace?.mark("domain_change")
                        trial = address
                        attempt++
                    }
                },
                panel = if (options.customPanel && page.autoFullscreen) NativePanel(page.series) else null) { progress, force ->
                if (film != null && history != null) history.record(film, progress, force)
            }
        }
        BrowserSession(page, close, options, playback, open, testing = trial != null, onResult = { connected ->
            if (trial == player) origins?.record(player, connected)
        }) {
            trial = null
            attempt++
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserSession(page: Page, close: () -> Unit, options: PlayerOptions, playback: Playback,
    open: (Context, String) -> String?, testing: Boolean, onResult: (Boolean) -> Unit, retry: () -> Unit) {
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
    val trace = playback.trace
    val host = remember { VideoHost(leave, trace) }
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
            trace?.mark("webview_create")
            object : WebView(context) {
                // Chromium can consume these keys before an OnKeyListener sees them.
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    val code = event.keyCode
                    return when {
                        host.video != null || playback.sendingEnter -> super.dispatchKeyEvent(event)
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
                trace?.mark("webview_created")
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
                        trace?.mark("page_started")
                        loaded = false
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (view.url == url) {
                            trace?.mark("page_finished")
                            loaded = true
                        }
                    }

                    private var upgraded = false

                    private fun upgrade(view: WebView, request: WebResourceRequest): Boolean {
                        if (upgraded || !request.isForMainFrame || request.method != "GET" ||
                            context.packageName != "dev.watchart.tv.pluginlab") return false
                        val secure = page.player?.secureViewer(request.url.toString()) ?: return false
                        upgraded = true
                        trace?.mark("viewer_https")
                        view.loadUrl(secure)
                        return true
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        upgrade(view, request) || request.url.scheme !in listOf("https", "http")

                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String) =
                        url.toUri().scheme !in listOf("https", "http")

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame && !upgrade(view, request)) {
                            trace?.mark("web_error_${error.errorCode}")
                            failure = true
                        }
                    }
                    // HTTP responses including 404 are left to the site.
                }
                playback.attach(this)
                trace?.mark("load_url")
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
    LaunchedEffect(video, error, manual) {
        if (error != null) trace?.mark(if (timedOut) "fullscreen_timeout" else "load_error")
        if (!testing || manual) return@LaunchedEffect
        if (error != null) onResult(false)
        else if (video != null) {
            if (playback.panel?.active == false) playback.armPanel()
            val connected = kotlinx.coroutines.withTimeoutOrNull(8000) {
                while (!playback.ready || playback.panel?.active == false) delay(100)
                true
            }
            onResult(connected == true)
        }
    }
    LaunchedEffect(manual, video, error) {
        if (manual || video != null || error != null) return@LaunchedEffect
        delay(if (page.targetEpisode == null && playback.panel == null) 15000L else 30000L)
        timedOut = true
    }
    // Fall back to the page timer for players that never report controls.
    var settled by remember(loaded) { mutableStateOf(false) }
    LaunchedEffect(loaded) {
        if (loaded) {
            delay(1500)
            settled = true
        }
    }
    val canPrepare = playback.canPrepareEarly || settled
    LaunchedEffect(canPrepare, manual, video, error) {
        if (!canPrepare || manual || error != null || web == null || video != null) return@LaunchedEffect
        trace?.mark(if (settled) "page_timer" else "player_ready")
        trace?.mark("prepare")
        if (page.targetEpisode != null) {
            // Presentation does not depend on the history bridge. Keep selection running
            // in the same document when Chromium attaches its fullscreen surface.
            kotlinx.coroutines.withTimeoutOrNull(5000) { playback.chooseEpisode() }
        } else if (!playback.verifyEpisode()) {
            trace?.mark("episode_mismatch")
            browserError = "Не удалось восстановить серию. Выберите её в разделе «Сезоны»."
            manual = true
            return@LaunchedEffect
        } else playback.prepare(web)
        trace?.mark("prepare_done")
        playback.armPanel()
        trace?.mark("panel_wait_done")
        var requests = 0
        // The iframe can finish loading long after the main document. The cover
        // timeout above cancels this effect, as does onShowCustomView.
        while (!host.enteredFullscreen && !timedOut) {
            if (playback.ready) {
                playback.focusPlayer()
                delay(150)
            }
            if (host.enteredFullscreen || timedOut) return@LaunchedEffect
            trace?.mark("fullscreen_try_${++requests}")
            web.playerFullscreen()
            delay(2200)
        }
    }
    val panel = playback.panel
    val frame = remember(video) {
        video?.let { PlayerFrame(context, options).apply {
            custom = panel?.active == true
            onBack = leave
            series = page.series
            window = (context as? android.app.Activity)?.window
        } }
    }
    DisposableEffect(frame) {
        playback.bind(frame)
        onDispose { playback.bind(null) }
    }
    LaunchedEffect(frame, manual) {
        if (frame != null && !manual) playback.startIfPaused(frame)
    }
    fun backPressed() {
        if (frame != null && panel?.active == true) panel.back(leave)
        else frame?.back() ?: leave()
    }
    BackHandler { backPressed() }
    DisposableEffect(web, owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> web?.onResume()
                Lifecycle.Event.ON_PAUSE -> { playback.flush(); web?.onPause() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            playback.close()
            host.release()
            web?.stopLoading()
            web?.destroy()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        when {
            event.keyCode == KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) backPressed()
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
                }, icon = lineIcon(R.drawable.ic_back),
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
        if (video != null && frame != null) {
            AndroidView(
                factory = {
                    frame.apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        addView(video, FrameLayout.LayoutParams(-1, -1))
                        if (trace != null) doOnPreDraw { trace.mark("fullscreen_draw") }
                        video.requestFocus()
                    }
                },
                modifier = Modifier.fillMaxSize(), onRelease = { it.removeAllViews() }
            )
            if (panel != null && panel.active) {
                PanelView(panel, page.title, options, frame, leave)
            } else if (options.hints && frame.hint.isNotEmpty()) {
                Text(frame.hint, color = White, fontSize = 16.sp,
                    modifier = Modifier.align(if (frame.settingsOpen) Alignment.BottomStart else Alignment.BottomCenter)
                        .padding(start = if (frame.settingsOpen) 24.dp else 0.dp, bottom = 74.dp)
                        .background(Night.copy(.94f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 22.dp, vertical = 12.dp))
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = !manual && video == null, enter = EnterTransition.None, exit = fadeOut(tween(180))
        ) {
            PlayerCover(page, error, options.hints, panel != null, retry, { playback.restoreControls(); manual = true }, leave)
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
