package dev.watchart.tv

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.delay

internal val Film.artwork get() = backdrop ?: poster ?: thumb

@Composable
internal fun Backdrop(art: Any?, dim: Boolean = false) {
    val context = LocalContext.current
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(art) {
        delay(165)
        // Keep the previous frame visible while loading. Bound memory use on TV hardware.
        frame = art?.let {
            val request = ImageRequest.Builder(context).data(it).size(1280, 720).build()
            val result = context.imageLoader.execute(request)
            (result.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
        }
    }
    Crossfade(frame, Modifier.fillMaxSize(), animationSpec = tween(480), label = "artwork") { bitmap ->
        if (bitmap == null) {
            Image(painterResource(R.drawable.horizon), null, Modifier.fillMaxWidth().aspectRatio(3.2f),
                contentScale = ContentScale.FillBounds, alpha = if (dim) .42f else .85f)
        } else {
            Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize()
                .background(Brush.horizontalGradient(listOf(Night.copy(.62f), Color.Transparent, Night.copy(.18f))))
                .background(Brush.verticalGradient(
                    0f to Night.copy(if (dim) .62f else .72f),
                    .21f to Night.copy(if (dim) .65f else .76f),
                    .42f to Night.copy(if (dim) .64f else .36f),
                    1f to Night.copy(.95f))))
        }
    }
}
