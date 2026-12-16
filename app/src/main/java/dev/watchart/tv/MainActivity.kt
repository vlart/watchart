package dev.watchart.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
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
        setContent {
            Watchart(library, catalog, prefs.contains("key")) { key ->
                prefs.edit { putString("key", key.ifEmpty { null }) }
            }
        }
    }
}

@Composable
fun Watchart(model: Library, catalog: Catalog, configured: Boolean, save: (String) -> Unit) {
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
                page != null -> Browser(page, model::back)
                model.settings -> Settings(hasKey, onCancel = { pending = false; model.back() }) {
                    keyboard?.hide()
                    save(it)
                    hasKey = it.isNotEmpty()
                    model.settings = false
                    if (pending && hasKey) model.search(catalog)
                    if (!hasKey) model.back()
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
private fun Settings(hasKey: Boolean, onCancel: () -> Unit, onSave: (String) -> Unit) {
    val keyHint = BuildConfig.KEY_BOT.takeIf { it.isNotEmpty() }
        ?.let { " Получите его в Telegram у $it и введите здесь." }.orEmpty()
    val site = BuildConfig.CATALOG_SITE.takeIf { it.isNotEmpty() }
        ?.let { " (${java.net.URI(it).host})" }.orEmpty()
    val field = remember { FocusRequester() }
    var key by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val submit = {
        val trimmed = key.trim()
        invalid = trimmed.isEmpty() || trimmed.any { it.code !in 33..126 }
        if (!invalid) onSave(trimmed)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(585.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(17.dp)) {
            Text("Настройки поиска", color = White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(if (hasKey) "Ключ сохранён на этом телевизоре. Чтобы заменить его, введите новый."
                 else "Для поиска нужен ключ ПоискКино.$keyHint",
                color = Muted, fontSize = 18.sp, lineHeight = 25.sp)
            Entry(key, "Ключ API", Modifier.fillMaxWidth().focusRequester(field), true, { key = it }, submit)
            if (invalid) Text("Введите ключ без пробелов", color = Mint, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Action("Сохранить", primary = true, onClick = submit)
                Action("Отмена", onClick = onCancel)
                if (hasKey) Action("Удалить ключ") { onSave("") }
            }
            Text("Данные о фильмах и сериалах предоставлены ПоискКино$site.",
                color = Muted, fontSize = 14.sp)
        }
    }
    LaunchedEffect(Unit) { field.requestFocus() }
}
