package dev.watchart.tv

import android.view.KeyEvent
import android.view.Window
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun PanelView(p: NativePanel, title: String, options: PlayerOptions, frame: PlayerFrame, leave: () -> Unit) {
    // Capture remote keys before Chromium, even if it moves focus to a child view.
    val window = frame.window
    DisposableEffect(window, frame) {
        frame.custom = true
        val base = window?.callback
        val handler = if (base == null) null else object : Window.Callback by base {
            override fun dispatchKeyEvent(event: KeyEvent) =
                p.key(event, frame::panelToggle, leave) || base.dispatchKeyEvent(event)
        }
        if (handler != null) window?.callback = handler
        onDispose {
            if (window != null && window.callback === handler) window.callback = base
            frame.custom = false
        }
    }
    LaunchedEffect(p.seekRevision) {
        // Fall back to the actual clock if the stream rejects a seek.
        if (p.seekRevision > 0) {
            delay(4000)
            p.finishPreview()
        }
    }
    LaunchedEffect(p.visible, p.playing, p.focus, p.choices, p.interaction, p.switchingTranslation) {
        if (p.visible && p.playing && !p.switchingTranslation && p.focus != Control.Timeline && p.choices == null) {
            delay(4000)
            p.hide()
        }
    }
    val skip = p.skip
    LaunchedEffect(skip, p.playing, p.episode) {
        if (skip != null && skip.enabled(options) && p.playing) {
            delay(450)
            if (frame.hasWindowFocus() && frame.isShown) p.send("skip:${skip.name}")
        }
    }
    var showTranslationError by remember { mutableStateOf(false) }
    LaunchedEffect(p.translationFailed) {
        if (p.translationFailed > 0) {
            showTranslationError = true
            delay(4500)
            showTranslationError = false
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        if (p.switchingTranslation || showTranslationError) {
            Text(if (p.switchingTranslation) "Переключаем перевод…" else "Не удалось восстановить позицию после смены перевода",
                Modifier.align(Alignment.TopCenter).padding(top = 38.dp)
                    .background(Night, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp),
                color = White, fontFamily = Manrope, fontSize = 16.sp)
        }
        if (p.visible) {
            Box(Modifier.fillMaxWidth().height(230.dp).background(Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(.63f), Color.Black.copy(.94f)))))
            Column(Modifier.fillMaxWidth().padding(horizontal = 38.dp, vertical = 19.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 23.sp, color = White)
                    if (p.episode.isNotEmpty()) Text(p.episode, Modifier.padding(start = 16.dp),
                        color = White.copy(.8f), fontSize = 15.sp, fontFamily = Manrope)
                    if (options.hints && p.focus == Control.Timeline) {
                        Text("← −1 мин · +1 мин →", Modifier.padding(start = 12.dp),
                            color = Mint, fontFamily = Manrope, fontSize = 15.sp)
                    }
                }
                Timeline(p)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (item in Control.entries.take(5)) {
                            if (item in p.buttons) Glyph(item, p) else Spacer(Modifier.size(44.dp))
                        }
                    }
                    Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (item in listOf(Control.Captions, Control.Audio, Control.Quality)) Glyph(item, p)
                    }
                }
            }
        }
        if (skip != null && p.choices == null) {
            val focused = p.focus == Control.Skip
            Text(skip.title, Modifier.align(Alignment.BottomEnd).padding(end = 38.dp, bottom = if (p.visible) 164.dp else 38.dp)
                .background(if (focused) Mint else Night.copy(.83f), CircleShape).padding(horizontal = 20.dp, vertical = 10.dp),
                color = if (focused) Night else White, fontFamily = Manrope, fontSize = 16.sp)
        }
        p.choices?.let { items ->
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 38.dp, bottom = 78.dp)
                .width(312.dp).background(Night.copy(.96f), RoundedCornerShape(18.dp)).padding(9.dp)) {
                Text(p.focus.label, Modifier.padding(10.dp), fontFamily = Manrope, fontSize = 16.sp, color = Mint)
                val first = (p.cursor - 3).coerceIn(0, (items.size - 7).coerceAtLeast(0))
                if (items.isEmpty()) {
                    val message = when {
                        p.awaitingTracks && p.playing -> "Дорожки ещё загружаются"
                        p.awaitingTracks -> "Запустите видео, чтобы проверить дорожки"
                        p.focus == Control.Captions -> "В этом потоке нет субтитров"
                        p.focus == Control.Audio -> "В этом потоке нет других аудиодорожек"
                        else -> "Нет доступных вариантов"
                    }
                    Text(message, Modifier.padding(10.dp), color = White, fontSize = 15.sp)
                }
                for (i in first until minOf(items.size, first + 7)) {
                    val focused = p.cursor == i
                    Text((if (p.selected == i) "✓  " else "") + items[i], Modifier.fillMaxWidth()
                        .background(if (focused) White else Color.Transparent, RoundedCornerShape(11.dp)).padding(10.dp),
                        fontSize = 15.sp, color = if (focused) Night else White, fontFamily = Manrope,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private fun clock(seconds: Double): String {
    val t = seconds.toInt().coerceAtLeast(0)
    return (if (t >= 3600) "${t / 3600}:" else "") + String.format(Locale.ROOT, "%02d:%02d", t / 60 % 60, t % 60)
}

@Composable
private fun Timeline(p: NativePanel) {
    val focused = p.focus == Control.Timeline
    val position = p.time
    val fraction = if (p.duration > 0) (position / p.duration).toFloat().coerceIn(0f, 1f) else 0f
    Canvas(Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = "Перемотка" }) {
        val dot = Offset(size.width * fraction, center.y)
        val width = (if (focused) 5 else 3).dp.toPx()
        drawLine(White.copy(.35f), dot, Offset(size.width, center.y), width, StrokeCap.Round)
        drawLine(Mint, Offset(0f, center.y), dot, width, StrokeCap.Round)
        val r = (if (focused) 6 else 4).dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Mint.copy(.72f), Mint.copy(0f)), dot, r * 3), r * 3, dot)
        drawCircle(Mint, r, dot)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(24.dp)) {
        if (focused) {
            val width = 82.dp
            val x = (maxWidth * fraction - width / 2).coerceIn(0.dp, maxWidth - width)
            Box(Modifier.offset(x = x).width(width).fillMaxHeight().background(Mint, CircleShape),
                contentAlignment = Alignment.Center) {
                Text(clock(position), color = Night, fontFamily = Manrope, fontWeight = FontWeight.Medium, fontSize = 15.sp)
            }
        } else {
            Text(clock(position), Modifier.align(Alignment.CenterStart), color = White, fontFamily = Manrope, fontSize = 13.sp)
        }
        val remaining = if (focused && fraction > .83f) Alignment.CenterStart else Alignment.CenterEnd
        Text("−" + clock(p.duration - position), Modifier.align(remaining), color = White, fontFamily = Manrope, fontSize = 13.sp)
    }
}

@Composable
private fun Glyph(item: Control, p: NativePanel) {
    val playing = p.playing
    val focused = p.focus == item
    Box(Modifier.size(44.dp).background(White.copy(if (focused) .26f else 0f), CircleShape)
        .semantics { contentDescription = if (item == Control.Play && playing) "Пауза" else item.label },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(if (item == Control.Play) 24.dp else 21.dp)) {
            val u = size.width / 24
            val line = Stroke(1.7f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun path(vararg points: Int, fill: Boolean = false) {
                val shape = Path().apply {
                    moveTo(points[0]*u, points[1]*u)
                    for (i in 2 until points.size step 2) lineTo(points[i]*u, points[i+1]*u)
                    if (fill) close()
                }
                drawPath(shape, White, style = if (fill) Fill else line)
            }
            when (item) {
                Control.Play -> if (playing) {
                    for (x in listOf(6, 14)) drawRoundRect(White, Offset(x*u,4*u), Size(4*u,16*u), CornerRadius(u))
                } else path(6,3,21,12,6,21, fill = true)
                Control.Next, Control.Previous -> scale(if (item == Control.Next) 1f else -1f, 1f) {
                    path(5,5,16,12,5,19, fill = true)
                    path(18,5,18,19)
                }
                Control.Forward, Control.Rewind -> scale(if (item == Control.Forward) 1f else -1f, 1f) {
                    drawArc(White, -55f, 320f, false, Offset(3*u,4*u), Size(18*u,18*u), style = line)
                    path(10,1,14,4,10,7)
                }
                Control.Audio -> listOf(3,6,10,5,8,3).forEachIndexed { i,h -> path(2+i*4,12-h,2+i*4,12+h) }
                Control.Captions -> {
                    drawRoundRect(White, Offset(2*u,4*u), Size(20*u,16*u), CornerRadius(4*u), style = line)
                    path(6,11,9,11); path(12,11,18,11); path(6,15,13,15); path(16,15,18,15)
                }
                else -> Unit
            }
        }
        if (item == Control.Quality) Text("HD", color = White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (item == Control.Forward || item == Control.Rewind)
            Text("10", Modifier.offset(y = 1.dp), color = White, fontSize = 9.sp, lineHeight = 10.sp)
    }
}
