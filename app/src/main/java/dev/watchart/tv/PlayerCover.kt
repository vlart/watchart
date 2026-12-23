package dev.watchart.tv

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage

@Composable
internal fun PlayerCover(
    page: Page, error: String?, showHints: Boolean, custom: Boolean, retry: () -> Unit, showPage: () -> Unit, close: () -> Unit
) {
    Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
        AsyncImage(page.artwork ?: R.drawable.horizon, null, Modifier.fillMaxSize().blur(16.dp),
            contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(Night.copy(.64f), Night.copy(.84f), Night))))
        Column(Modifier.fillMaxWidth(.85f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.mark), null, Modifier.size(50.dp))
                Spacer(Modifier.width(10.dp))
                Text("Watchart", color = White, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(26.dp))
            Text(page.title, color = White, fontWeight = FontWeight.Medium, fontSize = 32.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))
            if (error == null) {
                Text(if (page.targetEpisode == null) "Подготавливаем плеер…" else "Сезон ${page.targetSeason}  ·  Серия ${page.targetEpisode}", color = Muted, fontSize = 18.sp)
                Spacer(Modifier.height(24.dp))
                val transition = rememberInfiniteTransition(label = "loading")
                val position by transition.animateFloat(-1f, 1f,
                    infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "glide")
                Box(Modifier.width(194.dp).height(4.dp).clip(CircleShape).background(White.copy(.14f))) {
                    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(((1 + position) * 70.dp.toPx()).toInt(), 0) }
                        .size(54.dp, 4.dp).background(Mint, CircleShape))
                }
            } else {
                Text(error, color = Muted, fontSize = 18.sp)
                Spacer(Modifier.height(26.dp))
                val first = remember { FocusRequester() }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Action("Повторить", Modifier.focusRequester(first), primary = true, onClick = retry)
                    Action("Показать страницу", onClick = showPage)
                    Action("Назад", onClick = close)
                }
                LaunchedEffect(Unit) { first.requestFocus() }
            }
        }
    }
    if (showHints && error == null) Box(Modifier.fillMaxSize().padding(bottom = 34.dp), contentAlignment = Alignment.BottomCenter) {
        Text(if (custom) "↑ ↓   Управление      ← →   10 секунд      OK   Пуск / пауза" else "↑   Меню      ↓   Управление      →   Пропуск      OK   Пуск / пауза      Назад   К описанию", color = Muted, fontSize = 15.sp)
    }
}
