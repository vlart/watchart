package dev.watchart.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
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

class MainActivity : ComponentActivity() {
    private val library by viewModels<Library>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("catalog", MODE_PRIVATE)
        val catalog = PoiskKino { prefs.getString("key", null).orEmpty() }
        val preferences = getSharedPreferences("interface", MODE_PRIVATE)
        setContent {
            Watchart(library, catalog, prefs.contains("key"),
                initialHints = preferences.getBoolean("hints", true),
                saveHints = { preferences.edit { putBoolean("hints", it) } }) { key ->
                prefs.edit { putString("key", key.ifEmpty { null }) }
            }
        }
    }
}

@Composable
fun Watchart(model: Library, catalog: Catalog, configured: Boolean,
    initialHints: Boolean = true, saveHints: (Boolean) -> Unit = {}, save: (String) -> Unit) {
    var hints by remember { mutableStateOf(initialHints) }
    var hasKey by remember { mutableStateOf(configured) }
    var pending by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val search = {
        keyboard?.hide()
        if (!hasKey && model.query.isNotBlank()) {
            pending = true
            model.settings = true
        } else model.search(catalog)
    }
    BackHandler(model.settings || model.card != null || model.results != Results.Home || model.query.isNotEmpty()) {
        pending = false
        model.back()
    }
    MaterialTheme {
        Box(Modifier.fillMaxSize().background(Night)) {
            val page = model.page
            val card = model.card
            when {
                page != null -> Browser(page, model::back, hints)
                model.settings -> Settings(hasKey, hints, onCancel = { pending = false; model.back() }) { newKey, show ->
                    keyboard?.hide()
                    hints = show
                    saveHints(show)
                    if (newKey != null) {
                        save(newKey)
                        hasKey = newKey.isNotEmpty()
                    }
                    model.settings = false
                    if (pending && hasKey) model.search(catalog)
                    if (newKey == "") model.back()
                    pending = false
                }
                card != null -> AnimatedVisibility(
                    visibleState = remember { androidx.compose.animation.core.MutableTransitionState(false).apply {
                        targetState = true
                    } },
                    enter = fadeIn(tween(190)) + slideInHorizontally(tween(190)) { it / 45 }
                ) { Details(card, model) }
                else -> Discover(model, catalog, hasKey, search)
            }
        }
    }
}

@Composable
private fun Settings(hasKey: Boolean, initialHints: Boolean, onCancel: () -> Unit, onSave: (String?, Boolean) -> Unit) {
    var hints by remember { mutableStateOf(initialHints) }
    val keyHint = BuildConfig.KEY_BOT.takeIf { it.isNotEmpty() }
        ?.let { " Получите его в Telegram у $it и введите здесь." }.orEmpty()
    val site = BuildConfig.CATALOG_SITE.takeIf { it.isNotEmpty() }
        ?.let { " (${java.net.URI(it).host})" }.orEmpty()
    val saveButton = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    var key by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val submit = {
        val trimmed = key.trim()
        invalid = trimmed.any { it.code !in 33..126 }
        if (!invalid) onSave(trimmed.ifEmpty { null }, hints)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(585.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(17.dp)) {
            Text("Настройки", color = White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(if (hasKey) "Ключ сохранён на этом телевизоре. Чтобы заменить его, введите новый."
                 else "Для поиска нужен ключ ПоискКино.$keyHint",
                color = Muted, fontSize = 18.sp, lineHeight = 25.sp)
            Entry(key, "Ключ API", Modifier.fillMaxWidth().focusRequester(field), true, { key = it }, submit)
            if (invalid) Text("Введите ключ без пробелов", color = Mint, fontSize = 16.sp)
            HintSwitch(hints, saveButton) { hints = it }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Action("Сохранить", Modifier.focusRequester(saveButton), primary = true, onClick = submit)
                Action("Отмена", onClick = onCancel)
                if (hasKey) Action("Удалить ключ") { onSave("", hints) }
            }
            Text("Данные о фильмах и сериалах предоставлены ПоискКино$site.",
                color = Muted, fontSize = 14.sp)
        }
    }
    LaunchedEffect(Unit) { field.requestFocus() }
}

@Composable
private fun HintSwitch(enabled: Boolean, saveButton: FocusRequester, onChange: (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val position by animateDpAsState(if (enabled) 22.dp else 3.dp, tween(150), label = "switch")
    val track by animateColorAsState(if (enabled) Mint else Muted.copy(.5f), tween(150), label = "track")
    Row(Modifier.fillMaxWidth().focusProperties { down = saveButton }.onFocusChanged { focused = it.isFocused }
        .clip(Shape).background(Panel)
        .border(if (focused) 3.dp else 1.dp, if (focused) Mint else White.copy(.12f), Shape)
        .toggleable(enabled, role = Role.Switch, onValueChange = onChange)
        .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Показывать подсказки", color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Подсказки по управлению плеером с пульта", color = Muted, fontSize = 15.sp)
        }
        Box(Modifier.size(46.dp, 27.dp).background(track, CircleShape)) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(position.roundToPx(), 3.dp.roundToPx()) }.size(21.dp).background(Night, CircleShape))
        }
    }
}
