package dev.watchart.tv

import android.widget.TextClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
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
import androidx.compose.foundation.shape.CircleShape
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
fun Discover(model: Library, catalog: Catalog, hasKey: Boolean, hints: Boolean, search: () -> Unit) {
    val field = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val historyButton = remember { FocusRequester() }
    val results = model.results
    val home = results == Results.Home
    val recent = home && model.history.continuing.isNotEmpty()
    val films = (results as? Results.Matches)?.films.orEmpty()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var artwork by remember(results) { mutableStateOf<Any?>(null) }
    Backdrop(artwork)
    Column(Modifier.fillMaxSize().padding(top = 21.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.mark), null, Modifier.size(40.dp))
            Spacer(Modifier.width(8.dp))
            Text("Watchart", color = White, fontWeight = FontWeight.Medium, fontSize = 23.sp,
                letterSpacing = (-.75).sp)
            Spacer(Modifier.weight(1f))
            AndroidView(factory = { ctx -> TextClock(ctx).apply {
                format24Hour = "HH:mm"
                format12Hour = "HH:mm"
                textSize = 16f
                typeface = androidx.core.content.res.ResourcesCompat.getFont(ctx, R.font.manrope_regular)
                setTextColor(android.graphics.Color.WHITE)
                isFocusable = false
            } })
            Spacer(Modifier.width(17.dp))
            if (home) {
                Action("История", Modifier.height(40.dp).focusRequester(historyButton)
                    .focusProperties { down = field; right = settings }, lineIcon(R.drawable.ic_history)) {
                    model.historyKey = null
                    model.historyOpen = true
                }
                Spacer(Modifier.width(14.dp))
            }
            Action("Настройки", Modifier.size(40.dp).focusRequester(settings),
                lineIcon(R.drawable.ic_settings), iconOnly = true) { model.settings = true }
        }
        Spacer(Modifier.height(if (home && !recent) 26.dp else 16.dp))
        if (home && !recent) {
            Text("Что посмотрим?", Modifier.padding(start = 44.dp), color = White,
                fontSize = 38.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.2).sp)
            Spacer(Modifier.height(17.dp))
        }
        Row(Modifier.padding(horizontal = 44.dp).width(if (home) 583.dp else 740.dp)
            .onFocusChanged { if (it.hasFocus) artwork = null }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Entry(model.query, "Название фильма или сериала", Modifier.weight(1f)
                .focusRequester(field).focusProperties { up = if (home) historyButton else settings },
                onChange = { model.query = it }, onDone = search)
            Voice { model.query = it; search() }
            Action("Найти", primary = true, onClick = search)
        }
        Spacer(Modifier.height(if (recent) 15.dp else if (home) 34.dp else 22.dp))
        if (recent) RecentRow(model, catalog, field, hints) { artwork = it.artwork }
        when {
            home || films.isNotEmpty() -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 44.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (home) "Идеи для поиска" else "Результаты поиска",
                        fontWeight = FontWeight.Normal, fontSize = 21.sp, color = White)
                    Spacer(Modifier.weight(1f))
                    if (!home) Text("${model.index + 1}  /  ${films.size}", color = Muted, fontSize = 15.sp)
                }
                val start = remember(results) { model.index }
                val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
                var restore by remember(results) { mutableStateOf(!home) }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val width = (maxWidth - 152.dp) / 5
                    val height = minOf(width * 1.5f, maxHeight - if (recent) 63.dp else if (home) 80.dp else 104.dp).coerceAtLeast(1.dp)
                    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(horizontal = 44.dp, vertical = 15.dp)) {
                        items(if (home) suggestions.size else films.size) { index ->
                            val film = films.getOrNull(index)
                            val title = film?.title ?: suggestions[index].first
                            val focus = remember { FocusRequester() }
                            var focused by remember { mutableStateOf(false) }
                            val scale by animateFloatAsState(if (focused) 1.035f else 1f, tween(165), label = "art")
                            Column(Modifier.width(width).focusRequester(focus)
                                .onFocusChanged {
                                    focused = it.isFocused
                                    if (focused) {
                                        keyboard?.hide()
                                        model.index = index
                                        artwork = if (film == null) suggestions[index].second else film.artwork
                                    }
                                }
                                .focusProperties { if (!recent) up = field }
                                .clickable(interactionSource = null, indication = null) {
                                    if (film == null) {
                                        model.query = title
                                        search()
                                    } else model.select(film, catalog)
                                }) {
                                Box(Modifier.fillMaxWidth().height(height)
                                    .graphicsLayer { scaleX = scale; scaleY = scale }
                                    .clip(Shape).background(Panel)
                                    .then(if (focused) Modifier.border(1.5.dp, White, Shape) else Modifier)) {
                                    if (film == null) Image(painterResource(suggestions[index].second),
                                        null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    else Poster(film.thumb, film.rating, film.id)
                                }
                                Spacer(Modifier.height(11.dp))
                                Text(title, color = White, fontSize = 16.sp,
                                    fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal, maxLines = 2, lineHeight = 19.sp,
                                    overflow = TextOverflow.Ellipsis)
                                if (film != null) Text(listOfNotNull(film.year, film.kind.label).joinToString("  ·  "),
                                    color = Muted, fontWeight = FontWeight.Light, fontSize = 14.sp, maxLines = 1)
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
    LaunchedEffect(results) {
        if (home && model.returnToHistoryButton) {
            model.returnToHistoryButton = false
            historyButton.requestFocus()
        } else if (films.isEmpty() && results != Results.Loading &&
            !(recent && model.history.continuing.any { it.film.id == model.recentId })) field.requestFocus()
    }
}

@Composable
private fun RecentRow(model: Library, catalog: Catalog, field: FocusRequester, hints: Boolean, preview: (Film) -> Unit) {
    val items = model.history.continuing
    val start = items.indexOfFirst { it.film.id == model.recentId }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start.coerceAtLeast(0))
    var restore by remember { mutableStateOf(start >= 0 && !model.returnToHistoryButton) }
    var removing by remember { mutableStateOf<Watched?>(null) }
    removing?.let { item ->
        RemoveDialog(item, { removing = null }, fromContinue = true) {
            val index = items.indexOf(item)
            model.history.hideFromContinue(requireNotNull(item.film.id))
            removing = null
            val remaining = model.history.continuing
            model.recentId = (remaining.getOrNull(index) ?: remaining.lastOrNull())?.film?.id
            if (remaining.isEmpty()) field.requestFocus() else restore = true
        }
    }
    var rowFocused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Продолжить просмотр", Modifier.weight(1f), fontSize = 21.sp,
            color = White, fontWeight = FontWeight.Normal)
        if (hints && rowFocused) Text("Удерживайте OK 1 секунду, чтобы убрать", color = Muted, fontSize = 15.sp)
    }
    LazyRow(modifier = Modifier.onFocusChanged { rowFocused = it.hasFocus }.focusGroup(),
        state = list, contentPadding = PaddingValues(horizontal = 44.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(items.size, key = { items[it].film.id!! }) { i ->
            val focus = remember { FocusRequester() }
            HistoryCard(items[i], focus, field, preview, { removing = items[i] }) {
                model.recentId = items[i].film.id
                model.select(items[i].film, catalog)
            }
            if (restore && i == start) LaunchedEffect(Unit) { focus.requestFocus(); restore = false }
        }
    }
}

@Composable
private fun HistoryCard(item: Watched, focus: FocusRequester, above: FocusRequester?,
    preview: (Film) -> Unit, remove: () -> Unit, select: () -> Unit) {
    val film = item.film
    val progress = item.progress ?: return
    var active by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (active) 1.04f else 1f, tween(155), label = "recent")
    Box(Modifier.width(206.dp).height(104.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .focusRequester(focus).focusProperties { if (above != null) up = above }.onFocusChanged {
            active = it.isFocused
            if (active) preview(film)
        }
        .clip(Shape).background(Panel)
        .then(if (active) Modifier.border(1.5.dp, White, Shape) else Modifier)
        .holdToRemove(select, remove)) {
        if (film.backdrop != null) AsyncImage(film.backdrop, null, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, alpha = .34f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Night.copy(.25f), Night.copy(.94f)))))
        Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(52.dp).fillMaxHeight().clip(RoundedCornerShape(9.dp))) {
                Poster(film.thumb ?: film.poster, null, film.id)
            }
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(film.title, color = White, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Text(progress.label.ifBlank { film.kind.label }, fontSize = 13.sp, color = Muted, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text(item.status,
                    color = if (progress.complete) Mint else White, fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                ProgressLine(progress)
            }
        }
    }
}

@Composable
private fun ProgressLine(progress: Progress) {
    Box(Modifier.fillMaxWidth().height(2.5.dp).clip(Shape).background(White.copy(.22f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.fraction).clip(Shape).background(Mint))
    }
}

@Composable
private fun Poster(url: String?, rating: Double?, id: Long?) {
    Box(Modifier.fillMaxSize().clip(Shape)) {
        val art = suggestions[((id ?: 0L) % suggestions.size).toInt().coerceAtLeast(0)].second
        Image(painterResource(art), null,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = .32f)
        Icon(Icons.Default.PlayArrow, null, Modifier.align(Alignment.Center).size(35.dp), tint = White.copy(.6f))
        if (url != null) AsyncImage(
            ImageRequest.Builder(LocalContext.current).data(url).crossfade(200).build(),
            null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
        if (rating != null) Row(Modifier.padding(9.dp).background(Night.copy(.7f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Star, null, Modifier.size(13.dp), tint = Mint)
            Text(" " + String.format(Locale.US, "%.1f", rating), color = White,
                fontSize = 13.sp, fontWeight = FontWeight.Normal)
        }
    }
}

@Composable
fun Details(card: Card, model: Library, resume: Boolean, hints: Boolean) {
    val film = card.film
    val seasons = remember { FocusRequester() }
    val item = model.history.items.find { it.film.id == film.id }
    val saved = item?.progress
    val marked = item?.marked == true
    var deleting by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Night)) {
        if (deleting && item != null) RemoveDialog(item, { deleting = false }, fromContinue = true) {
            deleting = false
            focus.requestFocus()
            film.id?.let(model.history::hideFromContinue)
        }
        if (film.backdrop != null) AsyncImage(film.backdrop, null, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop)
        else if (film.poster != null) AsyncImage(film.poster, null,
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(2f / 3f), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Night, .54f to Night.copy(.78f), 1f to Night.copy(.2f)))
            .background(Brush.verticalGradient(.45f to Night.copy(.08f), .88f to Night.copy(.88f), 1f to Night)))
        Column(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 34.dp),
            verticalArrangement = Arrangement.Bottom) {
            val description = film.description ?: "Описание пока недоступно"
            var overflow by remember(description) { mutableStateOf(false) }
            var focused by remember(description) { mutableStateOf(false) }
            var expanded by remember(description) { mutableStateOf(false) }
            val scroll = remember(description, expanded) { ScrollState(0) }
            val scope = rememberCoroutineScope()
            androidx.activity.compose.BackHandler(expanded) { expanded = false }
            Column(Modifier.fillMaxWidth(.65f).weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (film.genres.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        film.genres.take(3).forEach { genre ->
                            Text(genre, Modifier.background(White.copy(.14f), CircleShape)
                                .padding(horizontal = 13.dp, vertical = 5.dp), color = White,
                                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text(film.title, color = White, fontSize = 36.sp, fontWeight = FontWeight.Medium, lineHeight = 43.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(listOfNotNull(film.kind.label, film.year).joinToString("   ·   "), color = White,
                        fontSize = 16.sp, fontWeight = FontWeight.Light)
                    for ((source, score) in listOf("КП" to film.rating, "IMDb" to film.imdbRating)) {
                        if (score == null) continue
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Star, null, Modifier.size(16.dp), tint = Mint)
                        Text(String.format(Locale.US, "%s %.1f", source, score), color = White, fontSize = 16.sp)
                    }
                }
                Box(Modifier.weight(1f, fill = false).fillMaxWidth()
                    .focusProperties { down = focus }
                    .onFocusChanged {
                        focused = it.isFocused
                        if (!focused) expanded = false
                    }
                    .onPreviewKeyEvent { event ->
                        if (!expanded || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val direction = when {
                            event.key == Key.DirectionUp && scroll.canScrollBackward -> -1
                            event.key == Key.DirectionDown && scroll.canScrollForward -> 1
                            else -> return@onPreviewKeyEvent false
                        }
                        scope.launch { scroll.animateScrollTo(scroll.value + direction * scroll.viewportSize / 2, tween(140)) }
                        true
                    }
                    .then(if (focused) Modifier.background(White.copy(.09f), Shape).border(1.dp, Mint, Shape) else Modifier)
                    .then(if (overflow) Modifier.clickable { expanded = !expanded } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(description, if (expanded) Modifier.verticalScroll(scroll) else Modifier,
                        color = White, fontSize = 16.sp, fontWeight = FontWeight.Light, lineHeight = 24.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow || it.isLineEllipsized(it.lineCount - 1) })
                }
            }
            Spacer(Modifier.height(16.dp))
            if (saved != null) {
                Text(listOf(saved.label, saved.audio, saved.clock + " / " + saved.length)
                    .filter { it.isNotBlank() }.joinToString("   ·   "), color = Muted, fontWeight = FontWeight.Light, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(.62f)) { ProgressLine(saved) }
                Spacer(Modifier.height(14.dp))
            }
            val notice = if (card.loading) "Загружаем карточку…" else film.problem ?: card.error
            if (notice != null) Text(notice, Modifier.padding(bottom = 10.dp), color = Mint, fontSize = 16.sp)
            var eyeFocused by remember { mutableStateOf(false) }
            val eyeLabel = when {
                marked -> "Снять отметку «Просмотрено»"
                film.kind == Kind.Series -> "Отметить весь сериал как просмотренный"
                else -> "Отметить фильм как просмотренный"
            }
            val label = when {
                hints && focused && !expanded -> "OK  ·  Читать полностью"
                hints && focused && scroll.maxValue > 0 -> "↑ ↓  Прокрутка     OK  ·  Свернуть"
                hints && focused -> "OK  ·  Свернуть"
                eyeFocused -> eyeLabel
                marked -> "Просмотрено"
                else -> ""
            }
            Text(label,
                Modifier.height(26.dp), color = Mint, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (film.problem == null) {
                    val primary = if (!resume || saved == null) "Смотреть"
                        else if (saved.complete && film.kind == Kind.Series) "Далее"
                        else if (saved.complete) "Смотреть" else "Продолжить"
                    Action(primary, Modifier.focusRequester(focus), Icons.Default.PlayArrow, primary = true) {
                        model.watch(resume)
                    }
                    if (film.kind == Kind.Series && !card.loading)
                        Action("Сезоны", Modifier.focusRequester(seasons)) { model.seasonsOpen = true }
                    if (saved != null && !(saved.complete && film.kind == Kind.Movie))
                        Action(if (resume) "С начала" else "Продолжить") { model.watch(!resume) }
                }
                if (film.trailer != null) Action("Трейлер", icon = lineIcon(R.drawable.ic_trailer), onClick = model::trailer)
                if (film.problem == null && model.history.enabled && !card.loading) {
                    Action(eyeLabel, Modifier.size(44.dp).onFocusChanged { eyeFocused = it.isFocused },
                        lineIcon(R.drawable.ic_watched), primary = marked, iconOnly = true) {
                        model.history.toggleWatched(film)
                    }
                }
                if (model.history.enabled && item?.showInContinue == true) Action("Убрать из «Продолжить просмотр»", Modifier.size(44.dp),
                    lineIcon(R.drawable.ic_delete), iconOnly = true) { deleting = true }
                Action("Назад", if (film.problem != null) Modifier.focusRequester(focus) else Modifier,
                    lineIcon(R.drawable.ic_back), onClick = model::back)
            }
        }
    }
    LaunchedEffect(film.problem) {
        if (model.returnToSeasons && film.kind == Kind.Series && !card.loading && film.problem == null) {
            model.returnToSeasons = false
            seasons.requestFocus()
        } else focus.requestFocus()
    }
}
