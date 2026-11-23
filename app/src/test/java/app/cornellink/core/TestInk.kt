package app.cornellink.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic handwriting for tests. r = ruled-line spacing (80 units = 8 mm). */
class TestInk(val page: Int = 0) {
    private var nextId = 1L
    private var t = 0L
    val r = 80f
    val strokes = mutableListOf<InkStroke>()

    private fun stroke(pts: List<Pair<Float, Float>>, tool: Tool = Tool.PEN, drawing: Boolean = false): InkStroke {
        val s = InkStroke(
            id = nextId++, page = page,
            points = pts.map { (x, y) -> InkPoint(x, y, t++ * 10) },
            color = 0xff202020.toInt(), width = 4f, tool = tool, isDrawing = drawing,
        )
        strokes += s
        return s
    }

    /** A word: one zig-zag stroke per letter, x-height 0.45 r, baseline at [baseline]. */
    fun word(x: Float, baseline: Float, letters: Int = 4): Float {
        var cx = x
        repeat(letters) {
            val w = 0.35f * r
            stroke(listOf(cx to baseline, cx + w * 0.3f to baseline - 0.45f * r, cx + w * 0.6f to baseline, cx + w to baseline - 0.45f * r))
            cx += w + 0.05f * r
        }
        return cx
    }

    /** Several words separated by spaces; returns the right edge. */
    fun text(x: Float, baseline: Float, words: Int = 3): Float {
        var cx = x
        repeat(words) { cx = word(cx, baseline) + 0.4f * r }
        return cx
    }

    fun checkbox(x: Float, baseline: Float, ticked: Boolean = false) {
        val s = 0.5f * r; val top = baseline - s
        stroke(listOf(x to top, x + s to top, x + s to top + s, x to top + s, x to top + 2f))
        if (ticked) stroke(listOf(x + 0.1f * s to top + 0.5f * s, x + 0.4f * s to top + 0.8f * s, x + 0.9f * s to top + 0.2f * s))
    }

    fun circle(x: Float, baseline: Float) {
        val rad = 0.25f * r; val cx = x + rad; val cy = baseline - rad
        stroke((0..24).map { i -> val a = 2 * PI * i / 24; (cx + rad * cos(a)).toFloat() to (cy + rad * sin(a)).toFloat() })
    }

    fun dot(x: Float, baseline: Float) = stroke(listOf(x to baseline - 0.25f * r, x + 6f to baseline - 0.25f * r + 4f))

    fun underline(x: Float, baseline: Float, width: Float) = stroke(listOf(x to baseline + 0.15f * r, x + width to baseline + 0.17f * r))

    fun highlight(x: Float, baseline: Float, width: Float) =
        stroke(listOf(x to baseline - 0.2f * r, x + width to baseline - 0.2f * r), tool = Tool.HIGHLIGHTER)

    fun sketch(x: Float, top: Float, size: Float = 4f * 80f) =
        stroke(listOf(x to top, x + size to top + size, x to top + size, x to top))
}
