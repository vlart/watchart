package dev.watchart.tv

import androidx.core.graphics.createBitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.PixelCopy
import kotlin.math.abs
import kotlin.math.roundToInt

// Sample only the control row or the intro prompt in this window.
// Keep the measured bounds and discard the pixels after each check.
internal data class PlayerBars(val fields: List<RectF> = emptyList(), val captions: Boolean = false,
    val playFocused: Boolean = false, val topFocus: Int = -1) {
    companion object {
        fun read(frame: PlayerFrame, top: Boolean, result: (PlayerBars) -> Unit) {
            val d = frame.resources.displayMetrics.density
            val w = frame.width
            val y = (if (top) 15 * d else frame.height - 27 * d).roundToInt()
            fun fallback() = result(PlayerBars(List(if (frame.series) 3 else 1) {
                RectF((8 + 100 * it) * d, 7*d, (102 + 100 * it)*d, 48*d)
            }))
            sample(frame, y) { pixels ->
                if (pixels == null) fallback()
                else if (top) {
                    val fields = topRow(pixels, d, if (frame.series) 3 else 1)
                    result(PlayerBars(fields, topFocus = fields.indexOfFirst { focused(pixels, it.centerX()) }))
                } else {
                    // The optional CC control shortens the timeline by one button.
                    val railEnd = w - (if (frame.series) 285 else 213) * d
                    val x = (railEnd - 16*d).roundToInt().coerceIn(0, w-1)
                    val area = pixels.sliceArray((x-8).coerceAtLeast(0)..(x+8).coerceAtMost(w-1))
                    val rail = area.all { similar(it, area.first()) } && (area.first() and 255) > 35
                    val play = (13..16).all { focused(pixels, it * d) }
                    result(PlayerBars(captions = !rail, playFocused = play))
                }
            }
        }

        // Long lists put a search input before the first selectable item.
        fun hasSearch(frame: PlayerFrame, field: RectF, result: (Boolean) -> Unit) {
            val d = frame.resources.displayMetrics.density
            sample(frame, (51 * d).roundToInt()) { pixels ->
                if (pixels == null) return@sample result(false)
                val x = field.left.roundToInt()
                val white = (10..60 step 5).count { offset ->
                    val c = pixels.getOrNull(x + (offset * d).roundToInt())
                    c != null && similar(c, 0xffffff)
                }
                result(white >= 9)
            }
        }

        fun settingsVisible(frame: PlayerFrame, result: (Boolean) -> Unit) {
            val d = frame.resources.displayMetrics.density
            sample(frame, frame.height - (66*d).roundToInt()) { pixels ->
                // A strip just inside the right edge of the settings popup.
                val open = pixels == null || (46..52).any { offset ->
                    val c = pixels[(pixels.size - (offset*d).roundToInt()).coerceIn(pixels.indices)]
                    similar(c, 0x23282f) || similar(c, 0x00b2ff)
                }
                result(open)
            }
        }

        // The player's intro prompt remains above the bottom row even when the
        // transport controls are hidden. Match both edges and the two-word label.
        fun skipIntro(frame: PlayerFrame, result: (RectF?) -> Unit) {
            val d = frame.resources.displayMetrics.density
            val w = frame.width
            val h = frame.height
            val area = Rect(w - (182*d).roundToInt(), h - (96*d).roundToInt(), w, h - (58*d).roundToInt())
            sampleRegion(frame, area) { pixels ->
                if (pixels == null) return@sampleRegion result(null)
                val width = area.width()
                val height = area.height()
                fun dark(x: Int, y: Int) = similar(pixels[y * width + x], 0x23282f)
                fun edge(x: Int) = dark(x, height / 5) && dark(x, 4 * height / 5)
                val anchor = width - (24*d).roundToInt()
                var left = anchor
                var right = anchor
                while (left > 0 && edge(left - 1)) left--
                while (right < width && edge(right)) right++
                val size = right - left
                if (size !in (136*d).roundToInt()..(164*d).roundToInt() ||
                    width - right !in (6*d).roundToInt()..(14*d).roundToInt()) {
                    return@sampleRegion result(null)
                }
                val ink = BooleanArray(size) { x ->
                    (height / 3..2 * height / 3).any { y ->
                        val c = pixels[y * width + left + x]
                        (c and 255) > 155 && (c shr 8 and 255) > 155 && (c shr 16 and 255) > 155
                    }
                }
                val start = ink.indexOfFirst { it }
                val end = ink.indexOfLast { it }
                val gap = (size * 52 / 100..size * 62 / 100).any { !ink[it] && !ink[it + 1] }
                if (!gap || start !in size / 30..size / 8 || size - end !in size / 30..size / 8 ||
                    ink.count { it } < size / 2) return@sampleRegion result(null)

                result(RectF(area.left + left - 2*d, h - 96*d, area.left + right + 2*d, h - 58*d))
            }
        }

        private fun sample(frame: PlayerFrame, y: Int, result: (IntArray?) -> Unit) {
            sampleRegion(frame, Rect(0, y, frame.width, y + 1), result)
        }

        private fun sampleRegion(frame: PlayerFrame, region: Rect, result: (IntArray?) -> Unit) {
            val window = frame.window
            val w = region.width()
            val h = region.height()
            if (Build.VERSION.SDK_INT < 26 || window == null || !frame.isAttachedToWindow ||
                region.isEmpty || !Rect(0, 0, frame.width, frame.height).contains(region)) return result(null)
            val xy = IntArray(2)
            frame.getLocationInWindow(xy)
            val rect = Rect(region).apply { offset(xy[0], xy[1]) }
            val bitmap = createBitmap(w, h)
            try {
                PixelCopy.request(window, rect, bitmap, { status ->
                    val pixels = if (status == PixelCopy.SUCCESS) IntArray(w * h).also {
                        bitmap.getPixels(it, 0, w, 0, 0, w, h)
                    } else null
                    bitmap.recycle()
                    result(pixels)
                }, frame.handler)
            } catch (_: IllegalArgumentException) {
                bitmap.recycle()
                result(null)
            }
        }

        private fun focused(pixels: IntArray, x: Float): Boolean {
            val color = pixels[x.roundToInt().coerceIn(pixels.indices)]
            return (color shr 16 and 255) < 16 && (color shr 8 and 255) in 154..196 && (color and 255) >= 222
        }

        private fun similar(a: Int, b: Int) = abs((a and 255) - (b and 255)) < 8 &&
            abs((a shr 8 and 255) - (b shr 8 and 255)) < 8 &&
            abs((a shr 16 and 255) - (b shr 16 and 255)) < 8

        private fun topRow(line: IntArray, d: Float, count: Int): List<RectF> {
            val boxes = mutableListOf<RectF>()
            var x = 0
            while (x < line.size && boxes.size < count) {
                val color = line[x]
                val start = x++
                while (x < line.size && similar(line[x], color)) x++
                // The previous outline may cross a label that has just widened.
                if (x < line.size && similar(line[x], 0x73f5d2)) {
                    var end = x
                    while (end < line.size && similar(line[end], 0x73f5d2)) end++
                    if (end - x <= 4*d && end < line.size && similar(line[end], color)) {
                        x = end
                        while (x < line.size && similar(line[x], color)) x++
                    }
                }
                if (x - start < 65*d || x - start > 420*d) continue
                val last = boxes.lastOrNull()?.right ?: 0f
                if (start - last !in 1*d..22*d) continue
                boxes.add(RectF(start - 2*d, 7*d, x + 2*d, 48*d))
            }
            return boxes
        }
    }
}
