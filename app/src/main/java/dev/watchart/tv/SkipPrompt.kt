package dev.watchart.tv

import android.graphics.*
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class SkipKind(val title: String) {
    Intro("Пропустить заставку"),
    Credits("Пропустить титры"),
    Next("Следующая серия");

    fun enabled(options: PlayerOptions) = if (this == Intro) options.skipIntro else options.skipEnding
}

internal data class SkipPrompt(val kind: SkipKind, val box: RectF) {
    fun matches(other: SkipPrompt?): Boolean = other != null && other.kind == kind &&
        abs(box.left - other.box.left) < box.height() / 10 &&
        abs(box.centerY() - other.box.centerY()) < box.height() / 10
}

// Only recognize known labels in the player's prompt area. Width alone cannot
// distinguish the intro, credits and unrelated buttons with the same styling.
internal object SkipLabels {
    private const val COLS = 72
    private const val ROWS = 18

    private class Word(val aspect: Float, val mask: BooleanArray) {
        fun matches(reference: Word): Boolean {
            if (abs(aspect - reference.aspect) > reference.aspect * .2f) return false
            var overlap = 0
            var total = 0
            for (i in mask.indices) {
                if (mask[i]) total++
                if (reference.mask[i]) total++
                if (mask[i] && reference.mask[i]) overlap++
            }
            return total > 0 && 2 * overlap >= .78f * total
        }
    }

    private fun word(width: Int, height: Int, ink: (Int, Int) -> Boolean): Word? {
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (!ink(x, y)) continue
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
        }
        val w = right - left + 1
        val h = bottom - top + 1
        if (w <= 0 || h <= 0) return null
        val mask = BooleanArray(COLS * ROWS) { i ->
            ink(left + ((i % COLS + .5f) * w / COLS).toInt(),
                top + ((i / COLS + .5f) * h / ROWS).toInt())
        }
        return Word(w.toFloat() / h, mask)
    }

    // Render a small vocabulary once with the TV's own typeface.
    private val labels by lazy {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = 25f
            color = Color.WHITE
        }
        listOf("Пропустить", "заставку", "концовку", "титры", "Далее", "серия", "Следующая").associateWith { text ->
            val bitmap = createBitmap(paint.measureText(text).roundToInt() + 10, 42)
            Canvas(bitmap).drawText(text, 4f, 30f, paint)
            val label = word(bitmap.width, bitmap.height) { x, y -> Color.alpha(bitmap[x, y]) >= 128 }
            bitmap.recycle()
            requireNotNull(label)
        }
    }

    fun recognize(pixels: IntArray, stride: Int, left: Int, right: Int, density: Float): SkipKind? {
        val height = pixels.size / stride
        val size = right - left
        fun ink(x: Int, y: Int): Boolean {
            val c = pixels[y * stride + left + x]
            return Color.red(c) > 150 && Color.green(c) > 150 && Color.blue(c) > 150
        }
        val lines = height / 4 until height * 3 / 4
        val columns = BooleanArray(size) { x -> lines.any { ink(x, it) } }
        val start = columns.indexOfFirst { it }
        val end = columns.indexOfLast { it }
        if (start !in size / 30..size / 6 || size - end !in size / 30..size / 6) return null

        val parts = mutableListOf<IntRange>()
        var first = start
        var last = start
        for (x in start..end) {
            if (!columns[x]) continue
            if (x - last - 1 >= 2.5f * density) {
                parts += first..last
                first = x
            }
            last = x
        }
        parts += first..last
        if (parts.size !in 2..5) return null
        fun read(range: IntRange) = word(range.last - range.first + 1, lines.count()) { x, y ->
            ink(range.first + x, lines.first + y)
        }
        val prefix = read(parts.first()) ?: return null
        val suffix = read(parts.last()) ?: return null
        if (parts.size >= 3) {
            // Narrow digits can leave word-sized gaps inside an episode number.
            // Measure the full span between the two recognized words.
            val numberWidth = (parts[parts.lastIndex - 1].last - parts[1].first + 1) / density
            return if (numberWidth in 2f..24f && prefix.matches(labels.getValue("Далее")) &&
                suffix.matches(labels.getValue("серия"))) SkipKind.Next else null
        }
        if (prefix.matches(labels.getValue("Следующая")) && suffix.matches(labels.getValue("серия")))
            return SkipKind.Next
        if (!prefix.matches(labels.getValue("Пропустить"))) return null
        return when {
            suffix.matches(labels.getValue("заставку")) -> SkipKind.Intro
            suffix.matches(labels.getValue("концовку")) || suffix.matches(labels.getValue("титры")) -> SkipKind.Credits
            else -> null
        }
    }
}
