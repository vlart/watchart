package dev.watchart.tv

import android.widget.TextClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlinx.coroutines.launch

private val suggestions = listOf(
    "Дюна" to R.drawable.sands, "Твин Пикс" to R.drawable.pines,
    "Отель «Гранд Будапешт»" to R.drawable.hotel, "Бегущий по лезвию" to R.drawable.city,
    "Интерстеллар" to R.drawable.orbit
)

@Composable
fun Discover(model: Library, catalog: Catalog, hasKey: Boolean, search: () -> Unit) {
    val field = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val results = model.results
    val home = results == Results.Home
    val films = (results as? Results.Matches)?.films.orEmpty()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    Image(painterResource(R.drawable.horizon), null, Modifier.fillMaxWidth().aspectRatio(3.2f),
        contentScale = ContentScale.FillBounds, alpha = if (home) 1f else .44f)
    Column(Modifier.fillMaxSize().padding(top = 21.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.mark), null, Modifier.size(40.dp))
            Spacer(Modifier.width(8.dp))
            Text("Watchart", color = White, fontWeight = FontWeight.Bold, fontSize = 23.sp,
                letterSpacing = (-.75).sp)
            Spacer(Modifier.weight(1f))
            AndroidView(factory = { ctx -> TextClock(ctx).apply {
                format24Hour = "HH:mm"
                format12Hour = "HH:mm"
                textSize = 17f
                setTextColor(android.graphics.Color.WHITE)
                isFocusable = false
            } })
            Spacer(Modifier.width(17.dp))
            Action("Настройки", Modifier.size(40.dp).focusRequester(settings),
                Icons.Default.Settings, iconOnly = true) { model.settings = true }
        }
        Spacer(Modifier.height(if (home) 26.dp else 16.dp))
        if (home) {
            Text("Что посмотрим?", Modifier.padding(start = 44.dp), color = White,
                fontSize = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1.2).sp)
            Spacer(Modifier.height(17.dp))
        }
        Row(Modifier.padding(horizontal = 44.dp).width(if (home) 583.dp else 740.dp)
            .focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Entry(model.query, "Название фильма или сериала", Modifier.weight(1f)
                .focusRequester(field).focusProperties { up = settings },
                onChange = { model.query = it }, onDone = search)
            Voice { model.query = it; search() }
            Action("Найти", primary = true, onClick = search)
        }
        Spacer(Modifier.height(if (home) 34.dp else 22.dp))
        when {
            home || films.isNotEmpty() -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 44.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (home) "Идеи для поиска" else "Результаты поиска",
                        fontWeight = FontWeight.SemiBold, fontSize = 21.sp, color = White)
                    Spacer(Modifier.weight(1f))
                    if (!home) Text("${model.index + 1}  /  ${films.size}", color = Muted, fontSize = 15.sp)
                }
                val start = remember(results) { model.index }
                val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
                var restore by remember(results) { mutableStateOf(!home) }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val width = (maxWidth - 152.dp) / 5
                    val height = minOf(width * 1.5f, maxHeight - if (home) 80.dp else 104.dp).coerceAtLeast(1.dp)
                    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(horizontal = 44.dp, vertical = 15.dp)) {
                        items(if (home) suggestions.size else films.size) { index ->
                            val film = films.getOrNull(index)
                            val title = film?.title ?: suggestions[index].first
                            val focus = remember { FocusRequester() }
                            var focused by remember { mutableStateOf(false) }
                            val scale by animateFloatAsState(if (focused) 1.055f else 1f, tween(165), label = "art")
                            Column(Modifier.width(width).focusRequester(focus)
                                .onFocusChanged {
                                    focused = it.isFocused
                                    if (focused) {
                                        keyboard?.hide()
                                        model.index = index
                                    }
                                }
                                .focusProperties { up = field }
                                .clickable(interactionSource = null, indication = null) {
                                    if (film == null) {
                                        model.query = title
                                        search()
                                    } else model.select(film, catalog)
                                }) {
                                Box(Modifier.fillMaxWidth().height(height)
                                    .graphicsLayer { scaleX = scale; scaleY = scale }
                                    .clip(Shape).background(Panel)
                                    .border(if (focused) 3.dp else 1.dp,
                                        if (focused) Mint else White.copy(.13f), Shape)) {
                                    if (film == null) Image(painterResource(suggestions[index].second),
                                        null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    else Poster(film.thumb, film.rating, film.id)
                                }
                                Spacer(Modifier.height(11.dp))
                                Text(title, color = if (focused) Mint else White, fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, lineHeight = 19.sp,
                                    overflow = TextOverflow.Ellipsis)
                                if (film != null) Text(listOfNotNull(film.year, film.kind.label).joinToString("  ·  "),
                                    color = Muted, fontSize = 14.sp, maxLines = 1)
                            }
                            if (restore && index == start) LaunchedEffect(Unit) {
                                focus.requestFocus()
                                restore = false
                            }
                        }
                    }
                }
                if (home && !hasKey) Text("При первом поиске понадобится ключ API",
                    Modifier.padding(start = 44.dp, bottom = 17.dp), color = Muted, fontSize = 14.sp)
            }
            else -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(when (results) {
                    Results.Loading -> "Ищем в каталоге…"
                    is Results.Error -> results.message
                    else -> "Ничего не найдено"
                }, color = White, fontSize = 22.sp)
                Spacer(Modifier.height(14.dp))
                if (results is Results.Matches) Text("Попробуйте другое название или проверьте написание",
                    color = Muted, fontSize = 17.sp)
                if (results is Results.Error && model.query.isNotBlank()) Action("Повторить", onClick = search)
            }
        }
    }
    LaunchedEffect(results) { if (films.isEmpty() && results != Results.Loading) field.requestFocus() }
}

@Composable
private fun Poster(url: String?, rating: Double?, id: Long?) {
    Box(Modifier.fillMaxSize().clip(Shape)) {
        val art = suggestions[((id ?: 0L) % suggestions.size).toInt().coerceAtLeast(0)].second
        Image(painterResource(art), null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = .32f)
        Icon(Icons.Default.PlayArrow, null, Modifier.align(Alignment.Center).size(49.dp), tint = White.copy(.6f))
        if (url != null) AsyncImage(
            ImageRequest.Builder(LocalContext.current).data(url).crossfade(200).build(),
            null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
        if (rating != null) Row(Modifier.padding(9.dp).background(Night.copy(.88f), RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Star, null, Modifier.size(16.dp), tint = Mint)
            Text(" " + String.format(Locale.US, "%.1f", rating), color = White,
                fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun Details(card: Card, model: Library) {
    val film = card.film
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Night)) {
        val backdrop = film.backdrop
        if (backdrop != null) AsyncImage(backdrop, null, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, alpha = .28f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Night.copy(.28f), Night.copy(.94f)))))
        Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 34.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(42.dp)) {
            Box(Modifier.width(265.dp).aspectRatio(2f / 3f).border(1.dp, White.copy(.15f), Shape)) {
                Poster(film.poster, film.rating, film.id)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                val scroll = rememberScrollState()
                val scope = rememberCoroutineScope()
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(listOfNotNull(film.kind.label, film.year).joinToString("   ·   "), color = Mint,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(film.title, color = White, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp)
                    if (film.genres.isNotEmpty()) Text(film.genres.joinToString("   ·   "), color = Muted, fontSize = 16.sp)
                    Text(film.description ?: "Описание пока недоступно", color = White, fontSize = 18.sp, lineHeight = 26.sp)
                }
                if (scroll.maxValue > 0) Text("↑ ↓  Прокрутка", color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(16.dp))
                val notice = if (card.loading) "Загружаем карточку…" else film.problem ?: card.error
                if (notice != null) Text(notice, Modifier.padding(bottom = 10.dp), color = Mint, fontSize = 16.sp)
                Column(Modifier.onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val up = it.key == Key.DirectionUp && scroll.canScrollBackward
                    val down = it.key == Key.DirectionDown && scroll.canScrollForward
                    if (up || down) scope.launch { scroll.animateScrollTo(scroll.value + if (up) -150 else 150) }
                    up || down
                }, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (film.trailer != null) {
                        Action("Трейлер", icon = Icons.Default.PlayArrow, onClick = model::trailer)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (film.problem == null) Action("Смотреть", Modifier.focusRequester(focus),
                            Icons.Default.PlayArrow, primary = true, onClick = model::watch)
                        Action("Назад", if (film.problem != null) Modifier.focusRequester(focus) else Modifier,
                            Icons.AutoMirrored.Filled.ArrowBack, onClick = model::back)
                    }
                }
            }
        }
    }
    LaunchedEffect(film.problem) { focus.requestFocus() }
}
