package app.cornellink.core

import java.time.Instant
import java.time.ZoneId

/** A line after recognition: its final text plus the structure the layout found. */
data class DocLine(
    val key: String,
    val kind: LineKind,
    val text: String,
    val indent: Int = 0,
    val taskDone: Boolean = false,
    val highlighted: Boolean = false,
    /** Indices (in text.split(' ')) of words the recogniser was unsure about. */
    val uncertain: Set<Int> = emptySet(),
    /** Number written at the start of a numbered item. */
    val number: Int? = null,
    /** For DRAWING lines: the figure id, e.g. "fig1". */
    val figureId: String? = null,
    val corrected: Boolean = false,
    /** Left edge on the page, used to tell a list item's continuation from a new paragraph. */
    val left: Float = 0f,
)

data class DocBlock(val key: String, val page: Int, val region: Region, val bounds: Rect, val lines: List<DocLine>) {
    val plainText: String get() = lines.filter { it.kind != LineKind.DRAWING }.joinToString(" ") { it.text }.trim()
}

data class CueSection(val cue: DocBlock, val notes: List<DocBlock>)

data class Figure(val id: String, val page: Int, val strokes: List<InkStroke>)

data class ResolvedHeader(val title: String, val course: String, val tags: List<String>, val date: String)

/** The structured note, ready for any Markdown layout. */
data class CornellDoc(
    val header: ResolvedHeader,
    val language: String,
    val pages: Int,
    /** Notes written before the first cue, with no cue beside them. */
    val lead: List<DocBlock>,
    val sections: List<CueSection>,
    val summary: List<DocBlock>,
    val figures: List<Figure>,
)

object DocumentBuilder {

    private val bulletRx = Regex("^[-•*·–]\\s+")
    private val numberRx = Regex("^(\\d{1,3})[.)]\\s+")
    private val taskOpenRx = Regex("^(\\[\\s?]|[☐□])\\s*")
    private val taskDoneRx = Regex("^(\\[[xX✓✔]]|[☑☒✓✔])\\s*")

    fun build(note: Note, layout: Layout = LayoutAnalyzer(note.template).analyze(note.strokes)): CornellDoc {
        var fig = 0
        val figures = mutableListOf<Figure>()
        val docBlocks = layout.blocks.map { b ->
            val lines = b.lines.map { l ->
                if (l.kind == LineKind.DRAWING) {
                    fig += 1
                    figures += Figure("fig$fig", l.page, l.markerStrokes)
                    DocLine(l.key, LineKind.DRAWING, "", figureId = "fig$fig")
                } else resolveLine(l, note)
            }
            DocBlock(b.key, b.page, b.region, b.bounds, lines)
        }

        val headerBlocks = docBlocks.filter { it.region == Region.HEADER }
        val cues = docBlocks.filter { it.region == Region.CUE }
        val notes = docBlocks.filter { it.region == Region.NOTES }
        val summary = docBlocks.filter { it.region == Region.SUMMARY }

        val (lead, sections) = CueLinker.link(cues, notes, note.cueOverrides)
        return CornellDoc(
            header = resolveHeader(note, headerBlocks),
            language = note.language,
            pages = note.pageCount,
            lead = lead,
            sections = sections,
            summary = summary,
            figures = figures,
        )
    }

    fun resolveLine(l: Line, note: Note): DocLine {
        val correction = note.corrections[l.key]
        val candidates = note.recognition[l.key].orEmpty()
        var text = (correction ?: candidates.firstOrNull()?.text ?: "").trim()
        var kind = l.kind
        var done = l.taskDone
        var number: Int? = null

        // Markers written as characters (the recogniser read them as text).
        if (kind == LineKind.TEXT) {
            taskDoneRx.find(text)?.let { kind = LineKind.TASK; done = true; text = text.substring(it.range.last + 1) }
                ?: taskOpenRx.find(text)?.let { kind = LineKind.TASK; text = text.substring(it.range.last + 1) }
                ?: numberRx.find(text)?.let { kind = LineKind.NUMBERED; number = it.groupValues[1].toInt(); text = text.substring(it.range.last + 1) }
                ?: bulletRx.find(text)?.let { kind = LineKind.BULLET; text = text.substring(it.range.last + 1) }
        }

        val uncertain = if (correction == null && candidates.size >= 2 && kind == l.kind)
            Uncertainty.uncertainWords(candidates[0].text.trim(), candidates[1].text.trim()) else emptySet()

        return DocLine(
            key = l.key, kind = kind, text = text.trim(), indent = l.indent,
            taskDone = done, highlighted = l.highlighted, uncertain = uncertain,
            number = number, corrected = correction != null, left = l.bounds.left,
        )
    }

    private fun resolveHeader(note: Note, blocks: List<DocBlock>): ResolvedHeader {
        val handwritten = blocks.flatMap { it.lines }.map { it.text }.filter { it.isNotBlank() }
        val hashTags = handwritten.flatMap { Regex("#([\\p{L}\\p{N}_-]+)").findAll(it).map { m -> m.groupValues[1] }.toList() }
        val cleaned = handwritten.map { it.replace(Regex("#[\\p{L}\\p{N}_-]+"), "").trim() }.filter { it.isNotEmpty() }
        val title = note.header.title.ifBlank { cleaned.joinToString(" — ") }.ifBlank { "Untitled note" }
        val date = note.header.date.ifBlank {
            Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        }
        val tags = (listOf("cornell") + note.header.tags + hashTags)
            .map { it.trim().removePrefix("#").replace(' ', '-') }
            .filter { it.isNotEmpty() }
            .distinct()
        return ResolvedHeader(title.trim(), note.header.course.trim(), tags, date)
    }
}

/**
 * Step 6: a cue owns the notes blocks it overlaps vertically, as on a paper
 * Cornell page. A notes block level with no cue continues the nearest cue
 * above it (also across pages). Notes above the first cue are the lead.
 */
object CueLinker {
    fun link(cues: List<DocBlock>, notes: List<DocBlock>, overrides: Map<String, String>): Pair<List<DocBlock>, List<CueSection>> {
        val order = compareBy<DocBlock>({ it.page }, { it.bounds.top })
        val sortedCues = cues.sortedWith(order)
        val owner = LinkedHashMap<String, String?>() // notes key -> cue key
        for (n in notes.sortedWith(order)) {
            val o = overrides[n.key]
            if (o != null && (o.isEmpty() || sortedCues.any { it.key == o })) {
                owner[n.key] = o.ifEmpty { null }; continue
            }
            val samePage = sortedCues.filter { it.page == n.page }
            val overlapping = samePage.maxByOrNull { it.bounds.verticalOverlap(n.bounds) }
                ?.takeIf { it.bounds.verticalOverlap(n.bounds) > 0f }
            val cue = overlapping
                ?: sortedCues.lastOrNull { it.page < n.page || (it.page == n.page && it.bounds.top <= n.bounds.top) }
            owner[n.key] = cue?.key
        }
        val notesByKey = notes.associateBy { it.key }
        val lead = owner.filterValues { it == null }.keys.map { notesByKey.getValue(it) }
        val sections = sortedCues.map { c ->
            CueSection(c, owner.filterValues { it == c.key }.keys.map { notesByKey.getValue(it) })
        }
        return lead to sections
    }
}

/** Words where the two best recogniser candidates disagree, by word-level LCS alignment. */
object Uncertainty {
    fun uncertainWords(best: String, second: String): Set<Int> {
        val a = best.split(' ').filter { it.isNotEmpty() }
        val b = second.split(' ').filter { it.isNotEmpty() }
        if (a.isEmpty()) return emptySet()
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val matched = mutableSetOf<Int>()
        var i = 0; var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { matched += i; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        return a.indices.filterNot { it in matched }.toSet()
    }
}
