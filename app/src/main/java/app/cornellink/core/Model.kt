package app.cornellink.core

import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin data model. Nothing in the `core` package depends on Android,
 * so the whole conversion pipeline can be unit-tested on the JVM.
 *
 * Coordinates are page units: an A4 page is 2100 x 2970 (1 unit = 0.1 mm).
 */

data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun union(o: Rect) = Rect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
    fun inflate(d: Float) = Rect(left - d, top - d, right + d, bottom + d)
    fun intersects(o: Rect) = left <= o.right && o.left <= right && top <= o.bottom && o.top <= bottom
    fun verticalOverlap(o: Rect): Float = max(0f, min(bottom, o.bottom) - max(top, o.top))
    fun horizontalOverlap(o: Rect): Float = max(0f, min(right, o.right) - max(left, o.left))
    fun offset(dx: Float, dy: Float) = Rect(left + dx, top + dy, right + dx, bottom + dy)

    companion object {
        val EMPTY = Rect(0f, 0f, 0f, 0f)
        fun of(points: List<InkPoint>): Rect {
            if (points.isEmpty()) return EMPTY
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
            var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
            for (p in points) {
                if (p.x < l) l = p.x; if (p.x > r) r = p.x
                if (p.y < t) t = p.y; if (p.y > b) b = p.y
            }
            return Rect(l, t, r, b)
        }
        fun unionOf(rects: List<Rect>): Rect = rects.reduceOrNull { a, b -> a.union(b) } ?: EMPTY
    }
}

enum class Tool { PEN, HIGHLIGHTER }

data class InkPoint(val x: Float, val y: Float, val t: Long, val pressure: Float = 1f)

data class InkStroke(
    val id: Long,
    val page: Int,
    val points: List<InkPoint>,
    /** ARGB colour. */
    val color: Int,
    /** Base width in page units. */
    val width: Float,
    val tool: Tool = Tool.PEN,
    /** Marked by the user (lasso → "keep as drawing") to be exported as SVG, not text. */
    val isDrawing: Boolean = false,
) {
    val bounds: Rect = Rect.of(points)

    fun translated(dx: Float, dy: Float) =
        copy(points = points.map { it.copy(x = it.x + dx, y = it.y + dy) })
}

enum class Region { HEADER, CUE, NOTES, SUMMARY }

/** A4 portrait Cornell page. Fractions match the spec: header 8 %, cue 30 %, summary 18 %. */
data class PageTemplate(
    val width: Float = 2100f,
    val height: Float = 2970f,
    val headerFraction: Float = 0.08f,
    val cueFraction: Float = 0.30f,
    val summaryFraction: Float = 0.18f,
    /** Distance between ruled lines (8 mm). Also the unit for all layout thresholds. */
    val ruleSpacing: Float = 80f,
    val ruled: Boolean = true,
) {
    val headerBottom: Float get() = height * headerFraction
    val summaryTop: Float get() = height * (1f - summaryFraction)
    val cueRight: Float get() = width * cueFraction

    fun rectOf(region: Region): Rect = when (region) {
        Region.HEADER -> Rect(0f, 0f, width, headerBottom)
        Region.CUE -> Rect(0f, headerBottom, cueRight, summaryTop)
        Region.NOTES -> Rect(cueRight, headerBottom, width, summaryTop)
        Region.SUMMARY -> Rect(0f, summaryTop, width, height)
    }

    fun regionAt(x: Float, y: Float): Region = when {
        y < headerBottom -> Region.HEADER
        y >= summaryTop -> Region.SUMMARY
        x < cueRight -> Region.CUE
        else -> Region.NOTES
    }

    /** A stroke belongs to the region where most of its points fall. */
    fun regionOf(stroke: InkStroke): Region {
        if (stroke.points.isEmpty()) return Region.NOTES
        val counts = IntArray(Region.values().size)
        for (p in stroke.points) counts[regionAt(p.x, p.y).ordinal]++
        var best = 0
        for (i in counts.indices) if (counts[i] > counts[best]) best = i
        return Region.values()[best]
    }
}

data class HeaderFields(
    val title: String = "",
    val course: String = "",
    val tags: List<String> = emptyList(),
    /** ISO date (yyyy-MM-dd). Blank = use the note's creation date. */
    val date: String = "",
)

data class Candidate(val text: String, val score: Float? = null)

data class Note(
    val id: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    /** BCP-47 tag for the handwriting model: es, en, fr. */
    val language: String = "es",
    val pageCount: Int = 1,
    val strokes: List<InkStroke> = emptyList(),
    val header: HeaderFields = HeaderFields(),
    /** Line key → text typed or picked in review. Survives every re-run. */
    val corrections: Map<String, String> = emptyMap(),
    /** Notes-block key → cue-block key ("" = no cue). Overrides automatic linking. */
    val cueOverrides: Map<String, String> = emptyMap(),
    /** Line key → recogniser candidates. Lines whose key is cached are not re-recognised. */
    val recognition: Map<String, List<Candidate>> = emptyMap(),
    val template: PageTemplate = PageTemplate(),
)
