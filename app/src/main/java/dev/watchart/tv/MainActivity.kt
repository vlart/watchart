package dev.watchart.tv

import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import android.os.Bundle
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.core.content.edit
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

internal val installedPlugin: MediaPlugin = dev.watchart.poiskkino.PoiskKinoPlugin

data class PlayerOptions(
    val hints: Boolean = true,
    val skipIntro: Boolean = false,
    val skipEnding: Boolean = false,
    val resume: Boolean = true,
    val customPanel: Boolean = true,
    val saveHistory: Boolean = true,
    val pluginEnabled: Boolean = true
)

@androidx.annotation.OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
private fun warmUpWebView() {
    val worker = Dispatchers.IO.asExecutor()
    val config = WebViewStartUpConfig.Builder { task ->
        worker.execute {
            try {
                task.run()
            } catch (_: RuntimeException) {
                // WebView may be unavailable. BrowserSession handles that on demand.
                android.util.Log.w("WatchArtStartup", "warmup_unavailable")
            }
        }
    }.build()
    WebViewCompat.startUpWebView(config) { android.util.Log.i("WatchArtStartup", "warmup_done") }
}

class MainActivity : ComponentActivity() {
    private val library by viewModels<Library>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val resolver = MediaIdResolver(applicationContext)
        library.localId = resolver::lookup
        library.localTmdbId = resolver::tmdbId
        if (packageName == "dev.watchart.tv.pluginlab") {
            library.newTrace = { StartupTrace { android.util.Log.i("WatchArtStartup", it) } }
        }
        val prefs = getSharedPreferences("catalog", MODE_PRIVATE)
        val app = applicationContext
        val preferences = getSharedPreferences("interface", MODE_PRIVATE)
        val pluginKey = "plugin.${installedPlugin.id}.enabled"
        val matches = getSharedPreferences("matches.${installedPlugin.id}", MODE_PRIVATE)
        library.matches = SourceMatches({ matches.getString(it, null) }) { key, value ->
            matches.edit { putString(key, value) }
        }
        library.enablePlugin(preferences.getBoolean(pluginKey, true))
        if (packageName == "dev.watchart.tv.pluginlab" && library.pluginEnabled && intent.action != Intent.ACTION_VIEW) {
            warmUpWebView()
        }
        fun syncPreview(items: List<Watched>) {
            if (Build.VERSION.SDK_INT >= 26) HomePreview.enqueue(app, if (library.pluginEnabled) items else emptyList())
        }
        library.history.attach(getSharedPreferences("history", MODE_PRIVATE), ::syncPreview)
        val catalog = installedPlugin.catalog { prefs.getString("key", null).orEmpty() }
        if (Build.VERSION.SDK_INT >= 26 && savedInstanceState == null && intent.action == Intent.ACTION_VIEW) {
            library.history.continuing.firstOrNull { it.film.id?.let(HomePreview::link) == intent.data }?.let {
                library.resumePreview(it.film, true)
            }
        }
        setContent {
            var token by remember { mutableStateOf(prefs.getString("tmdb", "").orEmpty()) }
            val tmdb = remember(token) { token.takeIf { it.isNotEmpty() }?.let(::Tmdb) }
            Watchart(library, catalog, prefs.contains("key"),
                media = tmdb, saveTmdb = { value ->
                    if (value != token) library.resetCatalog()
                    prefs.edit { putString("tmdb", value.ifEmpty { null }) }
                    token = value
                },
                initialOptions = PlayerOptions(
                    customPanel = preferences.getBoolean("customPanel", true),
                    hints = preferences.getBoolean("hints", true),
                    skipIntro = preferences.getBoolean("skipIntro", false),
                    skipEnding = preferences.getBoolean("skipEnding", false),
                    resume = preferences.getBoolean("resume", true),
                    pluginEnabled = library.pluginEnabled,
                    saveHistory = library.history.enabled
                ),
                saveOptions = { options ->
                    if (preferences.getBoolean(pluginKey, true) != options.pluginEnabled) {
                        syncPreview(library.history.continuing)
                    }
                    preferences.edit {
                        putBoolean(pluginKey, options.pluginEnabled)
                        putBoolean("customPanel", options.customPanel)
                        putBoolean("hints", options.hints)
                        putBoolean("skipIntro", options.skipIntro)
                        putBoolean("skipEnding", options.skipEnding)
                        putBoolean("resume", options.resume)
                    }
                }) { key ->
                prefs.edit { putString("key", key.ifEmpty { null }) }
            }
        }
    }
}

@Composable
fun Watchart(model: Library, catalog: Catalog, configured: Boolean,
    media: MediaCatalog? = null, saveTmdb: (String) -> Unit = {},
    initialOptions: PlayerOptions = PlayerOptions(), saveOptions: (PlayerOptions) -> Unit = {}, save: (String) -> Unit) {
    LaunchedEffect(media) { media?.let(model::loadTrending) }
    val delivery = labDelivery()
    LaunchedEffect(delivery) {
        if (delivery != null && delivery.access.connected) {
            try {
                RatingsDelivery.locked { delivery.sync(automatic = true) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                android.util.Log.w("WatchArtRatings", "Update deferred")
            }
        }
    }
    var options by remember { mutableStateOf(initialOptions) }
    var hasKey by remember { mutableStateOf(configured) }
    var pending by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val search = {
        keyboard?.hide()
        if (media != null) model.search(media)
        else if (!model.pluginEnabled) model.settings = true
        else if (!hasKey && model.query.isNotBlank()) {
            pending = true
            model.settings = true
        } else model.search(catalog)
    }
    BackHandler(model.historyOpen || model.settings || model.card != null || model.results != Results.Home || model.query.isNotEmpty()) {
        pending = false
        model.back()
    }
    MaterialTheme(typography = androidx.tv.material3.Typography(
        bodyLarge = androidx.compose.ui.text.TextStyle(fontFamily = Manrope, fontWeight = FontWeight.Normal)
    )) {
        Box(Modifier.fillMaxSize().background(Night)) {
            val page = model.page
            val card = model.card
            when {
                page != null -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val origins = remember(page.player) {
                        page.player?.let { PlayerOrigins(context.getSharedPreferences(it.originCache, 0), it.initialOrigin) }
                    }
                    Browser(page, model::back, options, model, origins)
                }
                model.settings -> Settings(hasKey, media != null, pending, options, model.history, onCancel = { pending = false; model.back() }) { newKey, newToken, updated ->
                    keyboard?.hide()
                    options = updated
                    model.enablePlugin(updated.pluginEnabled, preserveCatalog = media != null)
                    model.history.enable(updated.saveHistory)
                    saveOptions(updated)
                    if (newKey != null) {
                        save(newKey)
                        hasKey = newKey.isNotEmpty()
                    }
                    if (newToken != null) {
                        saveTmdb(newToken)
                    }
                    model.settings = false
                    if (newToken == null && pending && updated.pluginEnabled && hasKey) model.search(catalog)
                    if (newKey == "" && media == null) model.back()
                    pending = false
                }
                card != null && model.seasonsOpen -> EpisodeScreen(card.film, model, catalog.takeIf { hasKey }, media)
                card != null -> AnimatedVisibility(
                    visibleState = remember { androidx.compose.animation.core.MutableTransitionState(false).apply {
                        targetState = true
                    } },
                    enter = fadeIn(tween(190)) + slideInHorizontally(tween(190)) { it / 45 }
                ) { Details(card, model, options.resume, options.hints, hasKey, catalog) }
                model.historyOpen -> HistoryScreen(model, options.hints, media)
                else -> Discover(model, catalog, hasKey, options.hints, search, media)
            }
        }
    }
}

@Composable
private fun Settings(hasKey: Boolean, hasTmdb: Boolean, pending: Boolean, initialOptions: PlayerOptions, history: History, onCancel: () -> Unit, onSave: (String?, String?, PlayerOptions) -> Unit) {
    var options by remember { mutableStateOf(initialOptions) }
    val keyHint = installedPlugin.keyBot.takeIf { it.isNotEmpty() }
        ?.let { " Получите его в Telegram у $it и введите здесь." }.orEmpty()
    val site = installedPlugin.catalogSite.takeIf { it.isNotEmpty() }
        ?.let { " (${java.net.URI(it).host})" }.orEmpty()
    val tmdbField = remember { FocusRequester() }
    var token by remember { mutableStateOf("") }
    val plugin = remember { FocusRequester() }
    val saveButton = remember { FocusRequester() }
    val switches = remember { List(6) { FocusRequester() } }
    val field = remember { FocusRequester() }
    var key by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val submit = {
        val trimmed = if (options.pluginEnabled) key.trim() else ""
        invalid = token.trim().any { it.code !in 33..126 } || trimmed.any { it.code !in 33..126 }
        if (!invalid) onSave(trimmed.ifEmpty { null }, token.trim().ifEmpty { null }, options)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(800.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Настройки", color = White, fontSize = 30.sp, fontWeight = FontWeight.Normal)
            SettingsGroup("Медиакаталог TMDB")
            Text(if (hasTmdb) "Ключ TMDB сохранён. Поиск и карточки работают независимо от плагинов."
                else "Для поиска и подборок TMDB добавьте API Read Access Token или API Key.",
                color = Muted, fontSize = 16.sp)
            Entry(token, "Ключ TMDB", Modifier.fillMaxWidth().focusRequester(tmdbField)
                .focusProperties { down = plugin }, true, { token = it }, submit)
            if (invalid) Text("Введите ключ без пробелов", color = Mint, fontSize = 16.sp)
            SettingsGroup("Плагины")
            SettingsSwitch(installedPlugin.name,
                if (options.pluginEnabled) "Источник просмотра и поиск без TMDB"
                else "Просмотр отключён. Каталог TMDB работает отдельно.",
                options.pluginEnabled, plugin, tmdbField, if (options.pluginEnabled) field else switches[0]) {
                options = options.copy(pluginEnabled = it)
            }
            if (options.pluginEnabled) {
                Text(if (hasKey) "Ключ уже сохранён. Для замены введи новый ключ."
                     else "Для подключения нужен ключ ${installedPlugin.name}.$keyHint",
                    color = Muted, fontSize = 18.sp, lineHeight = 25.sp)
                Entry(key, "Ключ API", Modifier.fillMaxWidth().focusRequester(field).focusProperties { up = plugin },
                    true, { key = it }, submit)
            }
            Text("WatchArt сверяет карточки TMDB с локальной базой Wikidata. Если совпадения нет, " +
                "используется ПоискКино. Некоторые фильмы и сериалы могут быть недоступны в плеере.",
                color = Muted, fontSize = 15.sp, lineHeight = 20.sp)
            val canSkip = android.os.Build.VERSION.SDK_INT >= 26
            SettingsGroup("Интерфейс")
            SettingsSwitch("Показывать подсказки", "Подсказки на главном экране, в истории и плеере", options.hints,
                switches[0], if (options.pluginEnabled) field else plugin, if (canSkip) switches[1] else switches[3]) {
                options = options.copy(hints = it)
            }
            SettingsGroup("Плеер")
            if (canSkip) {
                SettingsSwitch("Автопропуск заставки", "Пропускать вступление, когда появится кнопка",
                    options.skipIntro, switches[1], switches[0], switches[2]) {
                    options = options.copy(skipIntro = it)
                }
                SettingsSwitch("Автопропуск концовки", "Пропускать титры или переходить к следующей серии",
                    options.skipEnding, switches[2], switches[1], switches[3]) {
                    options = options.copy(skipEnding = it)
                }
            }
            SettingsSwitch("Продолжать с места остановки", "Использовать сохранение плеера при выборе «Смотреть»",
                options.resume, switches[3], if (canSkip) switches[2] else switches[0], switches[5]) {
                options = options.copy(resume = it)
            }
            SettingsSwitch("Панель Watchart", "Выключите, чтобы вернуть стандартное управление",
                options.customPanel, switches[5], switches[3], switches[4]) {
                options = options.copy(customPanel = it)
            }
            SettingsGroup("История")
            SettingsSwitch("Сохранять историю", "При отключении запись приостановится, а карточки исчезнут с главных экранов",
                options.saveHistory, switches[4], switches[5], saveButton) {
                options = options.copy(saveHistory = it)
            }
            var confirm by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("Сохранить", Modifier.focusRequester(saveButton), primary = true, onClick = submit)
                Action("Отмена", onClick = onCancel)
                if (history.items.isNotEmpty()) {
                    Action(if (confirm) "Точно очистить?" else "Очистить историю",
                        Modifier.onFocusChanged { if (!it.hasFocus) confirm = false }) {
                        if (confirm) { saveButton.requestFocus(); history.clear(); confirm = false }
                        else confirm = true
                    }
                }
                if (options.pluginEnabled && hasKey) Action("Удалить ключ") { onSave("", null, options) }
            }
            if (hasTmdb) Action("Удалить ключ TMDB") { onSave(null, "", options) }
            labDelivery()?.let { GitHubSettings(it) }
            Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
                color = Muted, fontSize = 14.sp)
            if (options.pluginEnabled) Text("Данные о фильмах и сериалах предоставлены ${installedPlugin.name}$site.",
                color = Muted, fontSize = 14.sp)
        }
    }
    LaunchedEffect(Unit) {
        when {
            !pending && !hasKey && !hasTmdb -> tmdbField.requestFocus()
            initialOptions.pluginEnabled -> field.requestFocus()
            else -> plugin.requestFocus()
        }
    }
}

@Composable
private fun SettingsGroup(label: String) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label.uppercase(), color = Mint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f).height(.5.dp).background(White.copy(.12f)))
    }
}

@Composable
private fun SettingsSwitch(title: String, description: String, checked: Boolean,
    focus: FocusRequester, above: FocusRequester, below: FocusRequester, onChange: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val position by animateDpAsState(if (checked) 22.dp else 3.dp, tween(150), label = "switch")
    val track by animateColorAsState(if (checked) Mint else Muted.copy(.5f), tween(150), label = "track")
    Row(Modifier.fillMaxWidth().focusRequester(focus).focusProperties { up = above; down = below }.onFocusChanged { focused = it.isFocused }
        .background(White.copy(if (focused) .14f else 0f), Shape)
        .toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(horizontal = 18.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = White, fontSize = 18.sp, fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal)
            Text(description, color = Muted, fontSize = 15.sp, fontWeight = FontWeight.Light)
        }
        Box(Modifier.size(46.dp, 27.dp).background(track, CircleShape)) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(position.roundToPx(), 3.dp.roundToPx()) }.size(21.dp).background(Night, CircleShape))
        }
    }
}
