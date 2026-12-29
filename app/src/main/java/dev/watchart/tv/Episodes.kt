package dev.watchart.tv

import android.os.SystemClock
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import java.io.IOException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

private const val HOLD_MS = 1000L
private const val FILL_DELAY_MS = 150L

internal fun holdFraction(elapsedMs: Long) =
    ((elapsedMs - FILL_DELAY_MS).toFloat() / (HOLD_MS - FILL_DELAY_MS)).coerceIn(0f, 1f)

private val confirmKeys = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

@Composable
internal fun RemoveDialog(item: Watched, onCancel: () -> Unit, episode: EpisodeId? = null,
    fromContinue: Boolean = false, onRemove: () -> Unit) {
    val cancel = remember { FocusRequester() }
    var freshPress by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onCancel) {
        Column(Modifier.onPreviewKeyEvent { event ->
            // The dialog may receive repeats and the release of the press that opened it.
            if (event.key !in confirmKeys) return@onPreviewKeyEvent false
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) freshPress = true
            val consume = !freshPress
            if (event.type == KeyEventType.KeyUp) freshPress = false
            consume
        }.width(465.dp).clip(Shape).background(Night).padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (fromContinue) "Убрать из «Продолжить просмотр»?" else "Удалить из истории?", color = White, fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Text(item.film.title, color = Mint, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val message = when {
                fromContinue -> "История и позиция просмотра сохранятся."
                episode != null -> {
                    val season = if (episode.season > 0) "Сезон ${episode.season}  ·  " else ""
                    "${season}Серия ${episode.number}"
                }
                item.film.kind == Kind.Series -> "Удалятся все отметки серий и позиция просмотра сериала."
                else -> "Удалится сохранённая позиция просмотра."
            }
            Text(message, color = Muted, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Action("Отмена", Modifier.focusRequester(cancel), onClick = onCancel)
                Action(if (fromContinue) "Убрать" else "Удалить", onClick = onRemove)
            }
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}

@Composable
private fun StatusRing(progress: Progress?, done: Boolean, ink: Color) {
    if (!done && progress == null) return
    val label = if (done) "Просмотрено" else "Просмотрено ${(requireNotNull(progress).fraction * 100).toInt()}%"
    Canvas(Modifier.size(20.dp).semantics { contentDescription = label }) {
        val line = 1.65.dp.toPx()
        val r = size.minDimension / 2 - line
        if (done) {
            val mid = center + Offset(-.2f*r,.5f*r)
            drawLine(ink,center + Offset(-.8f*r,-.05f*r),mid,line)
            drawLine(ink,mid,center + Offset(.8f*r,-.65f*r),line)
        } else {
            drawCircle(ink, r, style = Stroke(line * .7f))
            drawArc(ink, -90f, 180f, true, topLeft = Offset(line,line),
                size = androidx.compose.ui.geometry.Size(2*r,2*r))
        }
    }
}

@Composable
internal fun Modifier.holdToRemove(open: () -> Unit, remove: (() -> Unit)?): Modifier {
    if (remove == null) return clickable(onClick = open)
    var pressedAt by remember { mutableStateOf<Long?>(null) }
    var fraction by remember { mutableFloatStateOf(0f) }
    val onHold by rememberUpdatedState(remove)
    pressedAt?.let { start ->
        LaunchedEffect(start) {
            // Use real time even when system animations are disabled on the TV.
            kotlinx.coroutines.delay((start + FILL_DELAY_MS - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            while (pressedAt == start) {
                withFrameNanos { }
                if (pressedAt != start) break
                fraction = holdFraction(SystemClock.uptimeMillis() - start)
                if (fraction >= 1f) {
                    pressedAt = null
                    onHold()
                    break
                }
            }
        }
    }
    return onFocusChanged { if (!it.isFocused) pressedAt = null }
        .drawWithContent {
            drawContent()
            if (pressedAt != null && fraction > 0f) {
                val width = size.width * fraction
                drawRect(Mint.copy(.35f), size = size.copy(width = width))
                val height = 4.dp.toPx()
                drawRect(Night.copy(.65f), Offset(0f, size.height - height), size.copy(width = width, height = height))
            }
        }
        .onPreviewKeyEvent { event ->
            if (event.key !in confirmKeys) return@onPreviewKeyEvent false
            val native = event.nativeKeyEvent
            if (event.type == KeyEventType.KeyDown) {
                if (native.repeatCount == 0 && pressedAt == null) {
                    fraction = 0f
                    pressedAt = native.downTime
                }
            } else if (event.type == KeyEventType.KeyUp) {
                val start = pressedAt
                pressedAt = null
                if (start != null && !native.isCanceled) {
                    val duration = native.eventTime - start
                    if (duration >= HOLD_MS) remove() else if (duration < 500L) open()
                }
            }
            true
        }
        .combinedClickable(onClick = open, onLongClick = remove)
}

@Composable
private fun ProgressRow(title: String, subtitle: String, progress: Progress?, done: Boolean,
    modifier: Modifier, entry: HistoryEntry? = null, remove: (() -> Unit)? = null, open: () -> Unit) {
    var active by remember { mutableStateOf(false) }
    val fill by animateColorAsState(when {
        active -> White
        entry != null -> Panel.copy(.8f)
        else -> Color.Transparent
    }, tween(170), label = "row focus")
    Row(modifier.fillMaxWidth().height(if (entry == null) 51.dp else 76.dp)
        .onFocusChanged { active = it.isFocused }
        .clip(Shape).background(fill)
        .holdToRemove(open, remove)
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val ink = if (active) Night else White
        val secondary = if (active) Night.copy(.8f) else Muted
        if (entry != null) {
            val film = entry.title.film
            val poster = film.thumb ?: film.poster
            if (poster != null) AsyncImage(poster, null,
                Modifier.size(42.dp, 63.dp).clip(RoundedCornerShape(5.dp)), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = ink, fontSize = 17.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry != null) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                entry.title.film.year?.let { Text(it.toString(), color = secondary, fontWeight = FontWeight.Light, fontSize = 14.sp) }
                Text(subtitle, fontSize = 14.sp, fontWeight = FontWeight.Light, color = secondary)
                if (entry.time > 0) Text(remember(entry.time) {
                    SimpleDateFormat("dd.MM.yy  HH:mm", Locale.ROOT).format(Date(entry.time))
                }, fontSize = 14.sp, fontWeight = FontWeight.Light, color = secondary)
            }
        }
        if (done && entry != null) Text("Просмотрено", color = ink, fontSize = 15.sp)
        else if (progress != null) Text(if (done) progress.length else "${progress.clock} / ${progress.length}",
            color = secondary, fontWeight = FontWeight.Light, fontSize = 14.sp)
        StatusRing(progress, done, if (active) Night else Mint)
    }
}

@Composable
internal fun HistoryScreen(model: Library, hints: Boolean, media: MediaCatalog?) {
    val rows = remember(model.history.items) { historyEntries(model.history.items) }
    var deleting by remember { mutableStateOf<HistoryEntry?>(null) }
    deleting?.let { entry ->
        RemoveDialog(entry.title, { deleting = null }, entry.episodeId) {
            val index = rows.indexOfFirst { it.key == entry.key }.coerceAtLeast(0)
            model.history.removeEntry(entry)
            val rest = historyEntries(model.history.items)
            model.historyKey = (rest.getOrNull(index) ?: rest.lastOrNull())?.key
            deleting = null
        }
    }
    val back = remember { FocusRequester() }
    val start = rows.indexOfFirst { it.key == model.historyKey }.coerceAtLeast(0)
    var artwork by remember { mutableStateOf<String?>(null) }
    Backdrop(artwork, dim = true)
    var restore by remember(rows) { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("История просмотров", color = White, fontSize = 28.sp, fontWeight = FontWeight.Normal)
            Spacer(Modifier.weight(1f))
            if (hints && rows.isNotEmpty()) Text("Удерживайте OK 1 секунду, чтобы удалить", Modifier.padding(end = 20.dp),
                color = Muted, fontSize = 15.sp)
            Action("Назад", Modifier.focusRequester(back), onClick = model::back)
        }
        if (!model.history.enabled) Text("Сохранение истории выключено", color = Mint, fontSize = 15.sp)
        if (rows.isEmpty()) {
            LaunchedEffect(Unit) { back.requestFocus() }
            Text("Здесь появятся фильмы и серии, которые вы смотрели", Modifier.padding(top = 30.dp),
                color = Muted, fontSize = 19.sp)
        } else key(rows.size) {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
            LazyColumn(state = list, contentPadding = PaddingValues(vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(rows.size, key = { rows[it].key }) { i ->
                    val entry = rows[i]
                    val film = entry.title.film
                    val focus = remember { FocusRequester() }
                    ProgressRow(film.title,
                        entry.position?.label?.ifBlank { film.kind.label } ?: film.kind.label,
                        entry.position, entry.done, Modifier.focusRequester(focus)
                            .onFocusChanged { if (it.isFocused) artwork = film.artwork }
                            .focusProperties { if (i == 0) up = back },
                        entry = entry, remove = { model.historyKey = entry.key; deleting = entry }) {
                        model.historyKey = entry.key
                        model.selectHistory(film, entry.position?.episodeId, media)
                    }
                    if (restore && i == start) LaunchedEffect(Unit) { focus.requestFocus(); restore = false }
                }
            }
        }
    }
}

@Composable
internal fun EpisodeScreen(film: Film, model: Library, catalog: Catalog?, media: MediaCatalog?) {
    val id = film.id
    val item = model.history.items.find { it.film.id == id }
    val episodes = item?.episodes.orEmpty()
    val initial = model.selectedEpisode ?: item?.progress?.episodeId
    var season by remember(id) { mutableIntStateOf(initial?.season ?: -1) }
    val sizes = film.seasons.ifEmpty { item?.film?.seasons.orEmpty() }
    val loading = model.card?.loading == true || model.refreshingHistory
    val error = model.card?.error
    val back = remember { FocusRequester() }
    val tabs = remember { FocusRequester() }
    var restore by remember { mutableStateOf(true) }
    val seasons = (sizes.keys + episodes.keys.map { it.season }).sorted()
    val selected = season.takeIf { it in seasons } ?: seasons.firstOrNull()
    val known = episodes.keys.filter { it.season == selected }.map { it.number }
    val count = sizes[selected] ?: 0
    val numbers = remember(selected,count,known) { (1..count).toList() + known.filter { it > count }.sorted() }
    val seriesId = film.tmdbId
    val previews = remember(media, seriesId) { mutableStateMapOf<Int, Map<Int, EpisodePreview>>() }
    LaunchedEffect(media, seriesId, selected) {
        if (media == null || seriesId == null || selected == null || selected <= 0 || selected in previews) return@LaunchedEffect
        delay(180) // Skip tabs passed while holding the remote.
        try {
            previews[selected] = media.previews(seriesId, selected)
        } catch (_: IOException) {
            // Keep the saved episode list playable and retry on the next visit.
        }
    }
    if (film.backdrop != null) AsyncImage(film.backdrop, null, Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop, alpha = .25f)
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night.copy(.15f), Night)))
        .padding(horizontal = 42.dp, vertical = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(film.title, Modifier.weight(1f), color = White, fontSize = 27.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Action("Назад", Modifier.focusRequester(back), onClick = model::back)
        }
        if (seriesId == null || media == null) film.description?.let {
            Text(it, color = Muted, fontWeight = FontWeight.Light, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected == null) {
            LaunchedEffect(Unit) { back.requestFocus() }
            Text(if (loading) "Загружаем сезоны…" else error ?: "Каталог не предоставил список серий",
                Modifier.padding(top = 24.dp), color = Muted, fontSize = 18.sp)
            return@Column
        }
        val tabState = rememberLazyListState(initialFirstVisibleItemIndex = (seasons.indexOf(selected)-2).coerceAtLeast(0))
        LazyRow(state = tabState, horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 14.dp, horizontal = 5.dp)) {
            items(seasons.size, key = { seasons[it] }) { i ->
                val n = seasons[i]
                val current = n == selected
                var active by remember { mutableStateOf(false) }
                Box(Modifier.width(112.dp).height(41.dp)
                    .then(if (current) Modifier.focusRequester(tabs) else Modifier)
                    .focusProperties { up = back }
                    .onFocusChanged { active = it.isFocused; if (active) season = n }
                    .clip(CircleShape).background(if(active) White else White.copy(if(current) .26f else .1f))
                    .clickable { season = n }, contentAlignment = Alignment.Center) {
                    Text(if (n == 0) "Без сезона" else "Сезон $n", color = if(active) Night else White,
                        fontWeight = if (active || current) FontWeight.Medium else FontWeight.Normal, fontSize = 16.sp)
                }
                if (current && restore) LaunchedEffect(Unit) { tabs.requestFocus(); restore = false }
            }
        }
        if (error != null) Text(error, color = Mint, fontSize = 15.sp)
        key(selected, numbers.size) {
            val first = if (initial?.season == selected) numbers.indexOf(initial.number).coerceAtLeast(0) else 0
            val list = rememberLazyListState(initialFirstVisibleItemIndex = first)
            var focused by remember { mutableIntStateOf(numbers.getOrNull(first) ?: 1) }
            val done = if (item?.marked == true) numbers.size else episodes.count { it.key.season == selected && it.value.watched }
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (count == 0) "Только сохранённые серии" else "Просмотрено $done из ${numbers.size}   ·   OK — смотреть серию",
                        color = Muted, fontSize = 15.sp)
                    LazyColumn(state = list, contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(numbers.size, key = { numbers[it] }) { i ->
                            val key = EpisodeId(selected, numbers[i])
                            val state = episodes[key]
                            ProgressRow("Серия ${key.number}", "", state?.progress, item?.marked == true || state?.watched == true,
                                Modifier.onFocusChanged { if (it.isFocused) focused = key.number }
                                    .focusProperties { if (i == 0) up = tabs }) {
                                model.withSource(catalog) { model.playEpisode(key) }
                            }
                        }
                    }
                }
                if (seriesId != null && media != null && selected > 0) {
                    EpisodeCard(focused, previews[selected]?.get(focused), film.backdrop, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun EpisodeCard(number: Int, preview: EpisodePreview?, backdrop: String?, modifier: Modifier) {
    Column(modifier) {
        var failed by remember(preview?.still) { mutableStateOf(false) }
        val image = if (failed) backdrop else preview?.still ?: backdrop
        Box(Modifier.fillMaxWidth().weight(1f).clip(Shape).background(Panel)) {
            if (image != null) AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { failed = true })
            if (preview?.title != null && preview.title != "Серия $number") Text("Серия $number", Modifier.align(Alignment.BottomStart).padding(12.dp)
                .background(Night.copy(.85f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                color = White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(preview?.title ?: "Серия $number", Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = White, fontSize = 21.sp, fontWeight = FontWeight.Medium)
            preview?.minutes?.let { Text("$it мин", color = Muted, fontSize = 15.sp) }
            preview?.rating?.let { Text(String.format(Locale.US, "★ %.1f", it), color = Mint, fontSize = 15.sp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(preview?.overview.orEmpty(), minLines = 5, maxLines = 5, lineHeight = 21.sp,
            overflow = TextOverflow.Ellipsis, color = Muted, fontSize = 16.sp)
    }
}
