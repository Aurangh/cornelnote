package app.cornellink.core

import java.text.Normalizer
import kotlin.math.max

enum class CueLayout { CALLOUT, HEADINGS }

data class MarkdownOptions(
    val layout: CueLayout = CueLayout.CALLOUT,
    /** Wrap words the recogniser was unsure about in ==…== until reviewed. */
    val markUncertain: Boolean = true,
    /** Append ^p1b3-style block ids so a line can be traced back to the page. */
    val blockIds: Boolean = false,
    /** Folder (relative to the note) that holds the SVG figures. */
    val attachmentsFolder: String = "attachments",
)

data class RenderedNote(
    val fileName: String,
    val markdown: String,
    /** File name → SVG content. */
    val figures: Map<String, String>,
)

object Slug {
    fun of(date: String, title: String): String {
        val ascii = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val s = ascii.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).trim('-')
        return if (s.isEmpty()) date else "$date-$s"
    }
}

object MarkdownRenderer {

    fun render(doc: CornellDoc, opts: MarkdownOptions = MarkdownOptions()): RenderedNote {
        val slug = Slug.of(doc.header.date, doc.header.title)
        val figureFile = { id: String -> "$slug-$id.svg" }
        val blockIndex = HashMap<String, Int>()
        run {
            // Per-page numbering in reading order, used for ^p1b3 ids.
            val all = (doc.lead + doc.sections.flatMap { listOf(it.cue) + it.notes } + doc.summary)
                .sortedWith(compareBy({ it.page }, { it.region.ordinal }, { it.bounds.top }))
            val perPage = HashMap<Int, Int>()
            for (b in all) { val n = (perPage[b.page] ?: 0) + 1; perPage[b.page] = n; blockIndex[b.key] = n }
        }
        val ctx = Ctx(opts, figureFile, blockIndex)

        val body = StringBuilder()
        body.append("# ").append(oneLine(doc.header.title)).append("\n\n")

        for (b in doc.lead) body.append(renderBlock(b, ctx, quote = false)).append("\n\n")

        for (s in doc.sections) {
            val cueText = oneLine(s.cue.plainText).ifEmpty { "…" }
            when (opts.layout) {
                CueLayout.CALLOUT -> {
                    val sb = StringBuilder("> [!cue] ").append(cueText)
                    s.notes.forEachIndexed { i, n ->
                        if (i > 0) sb.append("\n>")
                        sb.append('\n').append(renderBlock(n, ctx, quote = true))
                    }
                    body.append(sb).append("\n\n")
                }
                CueLayout.HEADINGS -> {
                    body.append("### ").append(cueText).append("\n\n")
                    for (n in s.notes) body.append(renderBlock(n, ctx, quote = false)).append("\n\n")
                }
            }
        }

        body.append("## Summary\n\n")
        if (doc.summary.isEmpty()) body.append("\n")
        for (b in doc.summary) body.append(renderBlock(b, ctx, quote = false)).append("\n\n")

        val bodyText = body.toString().trimEnd() + "\n"
        val hash = Hash.short(bodyText)
        val md = frontmatter(doc, hash) + "\n" + bodyText

        val figures = doc.figures.associate { figureFile(it.id) to SvgRenderer.render(it.strokes) }
        return RenderedNote("$slug.md", md, figures)
    }

    private class Ctx(val opts: MarkdownOptions, val figureFile: (String) -> String, val blockIndex: Map<String, Int>)

    private fun frontmatter(doc: CornellDoc, hash: String): String {
        val h = doc.header
        val sb = StringBuilder("---\n")
        sb.append("title: ").append(yaml(h.title)).append('\n')
        sb.append("date: ").append(h.date).append('\n')
        if (h.course.isNotBlank()) sb.append("course: ").append(yaml(h.course)).append('\n')
        sb.append("tags: [").append(h.tags.joinToString(", ") { yaml(it) }).append("]\n")
        sb.append("lang: ").append(doc.language).append('\n')
        sb.append("pages: ").append(doc.pages).append('\n')
        sb.append("source: cornell-ink\n")
        sb.append("ci_hash: ").append(hash).append('\n')
        sb.append("---\n")
        return sb.toString()
    }

    private fun yaml(s: String): String {
        val plain = Regex("^[\\p{L}\\p{N}][\\p{L}\\p{N} _.,()'/-]*$")
        return if (plain.matches(s) && !s.endsWith(' ')) s else "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun renderBlock(b: DocBlock, ctx: Ctx, quote: Boolean): String {
        val out = mutableListOf<String>()
        var paragraph: StringBuilder? = null
        var lastItem: Int = -1 // index in out of the last list item, for continuation lines
        var lastItemLeft = 0f

        fun flush() { paragraph?.let { out += it.toString() }; paragraph = null }

        for (l in b.lines) {
            val text = styled(l, ctx.opts)
            when (l.kind) {
                LineKind.DRAWING -> {
                    flush(); lastItem = -1
                    out += "![[${ctx.figureFile(l.figureId!!)}]]"
                }
                LineKind.HEADING -> { flush(); lastItem = -1; out += "#### $text" }
                LineKind.BULLET, LineKind.NUMBERED, LineKind.TASK -> {
                    flush()
                    val pad = "    ".repeat(l.indent)
                    val marker = when (l.kind) {
                        LineKind.NUMBERED -> "${l.number ?: 1}."
                        LineKind.TASK -> if (l.taskDone) "- [x]" else "- [ ]"
                        else -> "-"
                    }
                    out += "$pad$marker $text".trimEnd(); lastItem = out.size - 1; lastItemLeft = l.left
                }
                LineKind.TEXT -> {
                    if (text.isEmpty()) continue
                    // Written further right than the item's marker → continuation of that item.
                    if (lastItem >= 0 && paragraph == null && l.left > lastItemLeft + CONTINUATION_INDENT) {
                        out[lastItem] = join(out[lastItem], text)
                    } else {
                        lastItem = -1
                        paragraph = paragraph?.let { StringBuilder(join(it.toString(), text)) } ?: StringBuilder(text)
                    }
                }
            }
        }
        flush()
        if (ctx.opts.blockIds && out.isNotEmpty()) {
            val i = out.size - 1
            out[i] = out[i] + " ^p${b.page + 1}b${ctx.blockIndex[b.key] ?: 0}"
        }
        // Lists keep one item per line; paragraphs and figures are separated by blank lines.
        val joined = StringBuilder()
        out.forEachIndexed { i, s ->
            if (i > 0) {
                val prevIsItem = isItem(out[i - 1]); val isItem = isItem(s)
                joined.append(if (prevIsItem && isItem) "\n" else "\n\n")
            }
            joined.append(s)
        }
        val text = joined.toString()
        return if (!quote) text else text.lines().joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }
    }

    /** A quarter of a ruled line, in page units. */
    private const val CONTINUATION_INDENT = 20f

    private fun isItem(s: String) = Regex("^\\s*(- |\\d+\\. )").containsMatchIn(s)

    /** Joins two handwritten lines; a trailing hyphen before a lowercase letter is a broken word. */
    private fun join(a: String, b: String): String {
        if (a.endsWith("-") && b.firstOrNull()?.isLowerCase() == true && a.length > 1 && a[a.length - 2].isLetter()) {
            return a.dropLast(1) + b
        }
        return "$a $b"
    }

    private fun styled(l: DocLine, opts: MarkdownOptions): String {
        val t = l.text.trim()
        if (t.isEmpty()) return t
        if (l.highlighted) return "==${t.replace("==", "")}=="
        if (!opts.markUncertain || l.uncertain.isEmpty()) return t
        return t.split(' ').filter { it.isNotEmpty() }
            .mapIndexed { i, w -> if (i in l.uncertain) "==$w==" else w }
            .joinToString(" ")
    }
}

object SvgRenderer {
    fun render(strokes: List<InkStroke>, margin: Float = 20f): String {
        val box = Rect.unionOf(strokes.map { it.bounds }).inflate(margin)
        val w = max(1f, box.width); val h = max(1f, box.height)
        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ${fmt(w)} ${fmt(h)}\" ")
        sb.append("width=\"${fmt(w / 10f)}mm\" height=\"${fmt(h / 10f)}mm\">\n")
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val d = StringBuilder()
            s.points.forEachIndexed { i, p ->
                d.append(if (i == 0) "M" else " L").append(fmt(p.x - box.left)).append(' ').append(fmt(p.y - box.top))
            }
            if (s.points.size == 1) d.append(" l0.1 0")
            val opacity = if (s.tool == Tool.HIGHLIGHTER) " stroke-opacity=\"0.35\"" else ""
            sb.append("  <path d=\"$d\" fill=\"none\" stroke=\"${hex(s.color)}\"$opacity ")
            sb.append("stroke-width=\"${fmt(s.width)}\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n")
        }
        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun fmt(f: Float): String {
        val r = Math.round(f * 10f) / 10f
        return if (r == r.toLong().toFloat()) r.toLong().toString() else r.toString()
    }

    fun hex(argb: Int) = "#" + String.format("%06x", argb and 0xffffff)
}

/** The re-export rule from the spec: never overwrite a file edited in Obsidian. */
object ExportRule {
    enum class Decision { WRITE, UNCHANGED, WRITE_COPY }

    fun decide(existing: String?, fresh: String): Decision {
        if (existing == null) return Decision.WRITE
        val (oldHash, oldBody) = split(existing) ?: return Decision.WRITE_COPY
        val (_, newBody) = split(fresh) ?: return Decision.WRITE
        if (oldBody == newBody) return Decision.UNCHANGED
        return if (oldHash != null && Hash.short(oldBody) == oldHash) Decision.WRITE else Decision.WRITE_COPY
    }

    /** Returns (ci_hash from frontmatter, body after frontmatter) or null if there is no frontmatter. */
    fun split(md: String): Pair<String?, String>? {
        val text = md.replace("\r\n", "\n")
        if (!text.startsWith("---\n")) return null
        val end = text.indexOf("\n---\n", 4)
        if (end < 0) return null
        val fm = text.substring(4, end)
        val hash = fm.lines().firstOrNull { it.startsWith("ci_hash:") }?.substringAfter(':')?.trim()
        var body = text.substring(end + 5)
        if (body.startsWith("\n")) body = body.substring(1)
        return hash to body
    }

    fun copyName(fileName: String) = fileName.removeSuffix(".md") + " (new).md"
}
