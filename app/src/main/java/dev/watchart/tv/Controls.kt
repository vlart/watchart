package dev.watchart.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

val Manrope = FontFamily(
    Font(R.font.manrope_light, FontWeight.Light),
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium)
)

@Composable
internal fun lineIcon(id: Int) = ImageVector.vectorResource(id)

val Night = Color(0xff080b11)
val White = Color(0xfff6f7fa)
val Muted = Color(0xffc0c6d0)
val Mint = Color(0xff73f5d2)
val Panel = Color(0xff191e26)
val Shape = RoundedCornerShape(13.dp)

@Composable
fun Action(
    label: String, modifier: Modifier = Modifier, icon: ImageVector? = null,
    primary: Boolean = false, iconOnly: Boolean = false, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val color by animateColorAsState(
        if (focused) White else White.copy(if (primary) .22f else .105f), tween(180), label = "fill"
    )
    val scale by animateFloatAsState(if (focused) 1.035f else 1f, tween(160), label = "focus")
    val ink by animateColorAsState(if (focused) Night else if (primary && iconOnly) Mint else White, tween(160), label = "ink")
    Row(
        modifier.height(44.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused }
            .clip(CircleShape).background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = if (iconOnly) 0.dp else 19.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, if (iconOnly) label else null, Modifier.size(19.dp), tint = ink)
            if (!iconOnly) Spacer(Modifier.width(8.dp))
        }
        if (!iconOnly) Text(label, color = ink, fontSize = 16.sp, fontWeight = if (focused) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
fun Entry(
    value: String, hint: String, modifier: Modifier, secret: Boolean = false,
    onChange: (String) -> Unit, onDone: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember { mutableStateOf(false) }
    val manager = LocalFocusManager.current
    BackHandler(editing) { keyboard?.hide(); editing = false }
    val ime = if (secret) ImeAction.Done else ImeAction.Search
    BasicTextField(
        value, { onChange(it.take(if (secret) 256 else 140)) },
        modifier.height(44.dp).onFocusChanged {
            focused = it.isFocused
            if (!focused) editing = false
        }
            .onPreviewKeyEvent {
                if (it.key in listOf(Key.DirectionCenter, Key.NumPadEnter, Key.Enter)) {
                    if (it.type == KeyEventType.KeyUp) {
                        editing = true
                        keyboard?.show()
                    }
                    true
                } else if (it.type == KeyEventType.KeyDown) {
                    val direction = when (it.key) {
                        Key.DirectionUp -> FocusDirection.Up
                        Key.DirectionDown -> FocusDirection.Down
                        Key.DirectionLeft -> FocusDirection.Left
                        Key.DirectionRight -> FocusDirection.Right
                        else -> null
                    }
                    direction != null && manager.moveFocus(direction)
                } else false
            }
            .clip(CircleShape).background(if (focused) White else White.copy(.12f)),
        textStyle = TextStyle(fontFamily = Manrope, color = if (focused) Night else White, fontSize = 17.sp),
        cursorBrush = SolidColor(if (focused) Night else Mint),
        singleLine = true, readOnly = !editing,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            imeAction = ime, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
            autoCorrectEnabled = false
        ),
        keyboardActions = KeyboardActions(onAny = { editing = false; keyboard?.hide(); onDone() })
    ) { field ->
        Row(Modifier.fillMaxSize().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!secret) {
                Icon(lineIcon(R.drawable.ic_search), null, Modifier.size(20.dp), if (focused) Night else Muted)
                Spacer(Modifier.width(11.dp))
            }
            Box {
                if (value.isEmpty()) Text(hint, color = if (focused) Color(0xff47566b) else Muted, fontSize = 17.sp)
                field()
            }
        }
    }
}
