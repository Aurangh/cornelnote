package app.cornellink.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

enum class LineKind { TEXT, BULLET, NUMBERED, TASK, HEADING, DRAWING }

/**
 * One handwritten line. [textStrokes] go to the recogniser; [markerStrokes]
 * (a drawn checkbox, a bullet dot, an underline) are structure, not text.
 */
data class Line(
    val key: String,
    val page: Int,
    val region: Region,
    val textStrokes: List<InkStroke>,
    val markerStrokes: List<InkStroke> = emptyList(),
    val bounds: Rect,
    val kind: LineKind = LineKind.TEXT,
    val taskDone: Boolean = false,
    val indent: Int = 0,
    val highlighted: Boolean = false,
) {
    val allStrokes: List<InkStroke> get() = textStrokes + markerStrokes
}

data class Block(val key: String, val page: Int, val region: Region, val lines: List<Line>) {
    val bounds: Rect = Rect.unionOf(lines.map { it.bounds })
}

data class Layout(val blocks: List<Block>) {
    val lines: List<Line> get() = blocks.flatMap { it.lines }
    /** Lines that need the recogniser, in reading order. */
    fun textLines(): List<Line> = lines.filter { it.kind != LineKind.DRAWING && it.textStrokes.isNotEmpty() }
}

/**
 * Steps 2–4 of the pipeline: assign regions, group strokes into lines and
 * blocks, and classify lines from their leading marker. Deterministic: the
 * same strokes always give the same layout and the same keys.
 */
class LayoutAnalyzer(private val template: PageTemplate = PageTemplate()) {
    private val r = template.ruleSpacing

    fun analyze(strokes: List<InkStroke>): Layout {
        val blocks = mutableListOf<Block>()
        val byPage = strokes.filter { it.points.isNotEmpty() }.groupBy { it.page }.toSortedMap()
        for ((page, pageStrokes) in byPage) {
            val highlights = pageStrokes.filter { it.tool == Tool.HIGHLIGHTER }
            val pens = pageStrokes.filter { it.tool == Tool.PEN }
            val byRegion = pens.groupBy { template.regionOf(it) }
            for (region in Region.values()) {
                val regionStrokes = byRegion[region] ?: continue
                val lines = analyzeRegion(page, region, regionStrokes, highlights)
                blocks += groupBlocks(page, region, lines)
            }
        }
        return Layout(blocks)
    }

    // ---------------------------------------------------------------- regions

    private fun analyzeRegion(page: Int, region: Region, strokes: List<InkStroke>, highlights: List<InkStroke>): List<Line> {
        // Drawings: strokes the user marked, plus anything taller than 2.5 ruled lines.
        val seeds = strokes.filter { it.isDrawing || it.bounds.height > 2.5f * r }
        val drawingClusters = cluster(seeds, 0.6f * r).toMutableList()
        var text = strokes - seeds.toSet()
        // Small strokes sitting inside a drawing (labels, arrows) belong to it.
        if (drawingClusters.isNotEmpty()) {
            val absorbed = mutableSetOf<InkStroke>()
            for (i in drawingClusters.indices) {
                val box = Rect.unionOf(drawingClusters[i].map { it.bounds })
                val inside = text.filter { box.contains(it.bounds.centerX, it.bounds.centerY) }
                if (inside.isNotEmpty()) {
                    drawingClusters[i] = drawingClusters[i] + inside
                    absorbed += inside
                }
            }
            text = text - absorbed
        }

        val lines = mutableListOf<Line>()
        for (cluster in drawingClusters) {
            lines += Line(
                key = "d" + Hash.ofIds(cluster.map { it.id }),
                page = page, region = region,
                textStrokes = emptyList(), markerStrokes = cluster,
                bounds = Rect.unionOf(cluster.map { it.bounds }),
                kind = LineKind.DRAWING,
            )
        }
        for (group in mergeUnderlines(groupLines(text))) {
            lines += classify(page, region, group, highlights)
        }
        return lines
    }

    /** Single-link clustering on inflated bounding boxes. */
    private fun cluster(strokes: List<InkStroke>, gap: Float): List<List<InkStroke>> {
        val groups = strokes.map { mutableListOf(it) }.toMutableList()
        var merged = true
        while (merged) {
            merged = false
            loop@ for (i in groups.indices) for (j in i + 1 until groups.size) {
                val a = Rect.unionOf(groups[i].map { it.bounds }).inflate(gap)
                val b = Rect.unionOf(groups[j].map { it.bounds })
                if (a.intersects(b)) {
                    groups[i].addAll(groups[j]); groups.removeAt(j); merged = true; break@loop
                }
            }
        }
        return groups
    }

    // ------------------------------------------------------------------ lines

    /** Strokes whose vertical centres sit within half a ruled line of the running mean form one line. */
    private fun groupLines(strokes: List<InkStroke>): List<List<InkStroke>> {
        val result = mutableListOf<MutableList<InkStroke>>()
        var sum = 0f
        for (s in strokes.sortedBy { it.bounds.centerY }) {
            val cur = result.lastOrNull()
            if (cur != null && s.bounds.centerY - sum / cur.size <= 0.5f * r) {
                cur += s; sum += s.bounds.centerY
            } else {
                result += mutableListOf(s); sum = s.bounds.centerY
            }
        }
        return result
    }

    private fun isFlatWide(s: InkStroke) = s.bounds.height < 0.2f * r && s.bounds.width > 1.5f * r

    /** A "line" made only of long flat strokes just under another line is that line's underline. */
    private fun mergeUnderlines(groups: List<List<InkStroke>>): List<List<InkStroke>> {
        val out = mutableListOf<MutableList<InkStroke>>()
        for (g in groups) {
            val prev = out.lastOrNull()
            if (prev != null && g.all(::isFlatWide)) {
                val prevBox = Rect.unionOf(prev.map { it.bounds })
                val box = Rect.unionOf(g.map { it.bounds })
                if (box.top - prevBox.bottom < 0.8f * r && box.horizontalOverlap(prevBox) > 0.5f * box.width) {
                    prev += g; continue
                }
            }
            out += g.toMutableList()
        }
        return out
    }

    private fun classify(page: Int, region: Region, group: List<InkStroke>, highlights: List<InkStroke>): Line {
        var text = group.sortedBy { it.bounds.left }
        val markers = mutableListOf<InkStroke>()
        var kind = LineKind.TEXT
        var done = false

        // Underline: flat, wide, below the text, at least half the text's width.
        val nonFlat = text.filterNot(::isFlatWide)
        if (nonFlat.isNotEmpty()) {
            val body = Rect.unionOf(nonFlat.map { it.bounds })
            val underlines = text.filter { isFlatWide(it) && it.bounds.width >= 0.5f * body.width && it.bounds.centerY > body.centerY }
            if (underlines.isNotEmpty()) {
                markers += underlines; text = text - underlines.toSet(); kind = LineKind.HEADING
            }
        }

        if (text.size >= 1) {
            val first = text[0]
            val b = first.bounds
            val inside = text.drop(1).filter { b.contains(it.bounds.centerX, it.bounds.centerY) }
            val rest = text.drop(1) - inside.toSet()
            val gapAfter = rest.minOfOrNull { it.bounds.left }?.minus(b.right) ?: Float.MAX_VALUE
            when {
                isCheckbox(first) && gapAfter > -0.05f * r -> {
                    kind = LineKind.TASK; done = inside.isNotEmpty()
                    markers += first; markers += inside; text = rest
                }
                rest.isNotEmpty() && isDot(first) && gapAfter >= 0.15f * r -> {
                    kind = LineKind.BULLET; markers += first; text = rest
                }
                rest.isNotEmpty() && isDash(first) && gapAfter >= 0.2f * r &&
                    abs(b.centerY - Rect.unionOf(rest.map { it.bounds }).centerY) < 0.35f * r -> {
                    kind = LineKind.BULLET; markers += first; text = rest
                }
            }
        }

        val all = text + markers
        val bounds = Rect.unionOf(all.map { it.bounds })
        return Line(
            key = "l" + Hash.ofIds(all.map { it.id }),
            page = page, region = region,
            textStrokes = text, markerStrokes = markers,
            bounds = bounds, kind = kind, taskDone = done,
            highlighted = isHighlighted(bounds, highlights),
        )
    }

    private fun isDot(s: InkStroke) = s.bounds.width <= 0.2f * r && s.bounds.height <= 0.2f * r

    private fun isDash(s: InkStroke) =
        s.bounds.height < 0.15f * r && s.bounds.width in (0.15f * r)..(0.8f * r)

    /** A closed, roughly square stroke the size of a letter. Squares fill ~90 % of their box; an "O" fills ~78 %. */
    private fun isCheckbox(s: InkStroke): Boolean {
        val b = s.bounds
        if (b.width !in (0.25f * r)..(1.2f * r) || b.height !in (0.25f * r)..(1.2f * r)) return false
        val aspect = b.width / b.height
        if (aspect !in 0.6f..1.67f) return false
        val p0 = s.points.first(); val p1 = s.points.last()
        if (hypot(p1.x - p0.x, p1.y - p0.y) > 0.35f * max(b.width, b.height)) return false
        return polygonArea(s.points) / (b.width * b.height) >= 0.84f
    }

    private fun polygonArea(pts: List<InkPoint>): Float {
        var a = 0f
        for (i in pts.indices) {
            val p = pts[i]; val q = pts[(i + 1) % pts.size]
            a += p.x * q.y - q.x * p.y
        }
        return abs(a) / 2f
    }

    private fun isHighlighted(line: Rect, highlights: List<InkStroke>): Boolean {
        if (line.width <= 0f) return false
        val covered = highlights
            // A highlighter pass counts when its centre line runs through the line's body.
            .filter { it.bounds.centerY in line.top..line.bottom }
            .sumOf { it.bounds.horizontalOverlap(line).toDouble() }
        return covered >= 0.5 * line.width
    }

    // ----------------------------------------------------------------- blocks

    private fun groupBlocks(page: Int, region: Region, lines: List<Line>): List<Block> {
        val sorted = lines.sortedBy { it.bounds.top }
        val groups = mutableListOf<MutableList<Line>>()
        for (line in sorted) {
            val cur = groups.lastOrNull()
            val prev = cur?.lastOrNull()
            val newBlock = prev == null ||
                line.kind == LineKind.HEADING || prev.kind == LineKind.HEADING ||
                line.kind == LineKind.DRAWING || prev.kind == LineKind.DRAWING ||
                line.bounds.top - prev.bounds.bottom > 0.75f * r
            if (newBlock) groups += mutableListOf(line) else cur!! += line
        }
        return groups.map { g ->
            val minLeft = g.minOf { it.bounds.left }
            val withIndent = g.map { l ->
                l.copy(indent = ((l.bounds.left - minLeft) / (1.2f * r)).roundToInt().coerceIn(0, 6))
            }
            Block("b" + Hash.short(withIndent.joinToString(",") { it.key }), page, region, withIndent)
        }
    }
}
