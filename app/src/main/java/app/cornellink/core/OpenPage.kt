package app.cornellink.core

import kotlin.math.ceil

/**
 * Keeps an open page ahead of the pen. Writing near the end of the notes or cue
 * column pushes the summary (and anything written in it) down; writing near the
 * end of the summary lengthens the summary.
 */
object OpenPage {
    /** Rules added each time, on top of what the ink itself needs. */
    private const val EXTRA_RULES = 6

    /** [note] with enough room around the strokes in [ids], which were just added or moved. */
    fun makeRoom(note: Note, ids: Set<Long>): Note {
        val t = note.template
        if (!t.open) return note
        val r = t.ruleSpacing
        val touched = note.strokes.filter { it.id in ids && it.points.isNotEmpty() }
        val (inSummary, inBody) = touched.partition { belongsToSummary(it, note) }

        val bodyEnd = inBody.maxOfOrNull { it.bounds.bottom } ?: -Float.MAX_VALUE
        val summaryEnd = inSummary.maxOfOrNull { it.bounds.bottom } ?: -Float.MAX_VALUE
        val notes = rulesFor(bodyEnd - (t.summaryTop - 2 * r), r)
        val summary = rulesFor(summaryEnd - (t.height - r), r)
        if (notes == 0f && summary == 0f) return note
        return pushSummary(note, notes, summary)
    }

    /** Lengthens the notes area until the page is at least [minHeight] long. */
    fun fill(note: Note, minHeight: Float): Note {
        val t = note.template
        val missing = minHeight - t.height
        if (!t.open || missing <= 1f) return note
        return pushSummary(note, ceil(missing / t.ruleSpacing) * t.ruleSpacing, 0f)
    }

    private fun rulesFor(over: Float, r: Float) = if (over <= 0f) 0f else (ceil(over / r) + EXTRA_RULES) * r

    private fun pushSummary(note: Note, notes: Float, summary: Float): Note = note.copy(
        template = note.template.grown(notes, summary),
        strokes = if (notes == 0f) note.strokes
        else note.strokes.map { if (belongsToSummary(it, note)) it.translated(0f, notes) else it },
    )

    /** In the summary, or a small mark (an accent, the dot of an i) just above it that sits over summary ink. */
    private fun belongsToSummary(s: InkStroke, note: Note): Boolean {
        val t = note.template
        if (t.regionOf(s) == Region.SUMMARY) return true
        val r = t.ruleSpacing
        val b = s.bounds
        if (b.height > 0.4f * r || b.width > 0.6f * r || b.top < t.summaryTop - 0.6f * r) return false
        val below = Rect(b.left - 0.2f * r, b.top, b.right + 0.2f * r, b.bottom + 0.8f * r)
        return note.strokes.any { it.id != s.id && it.bounds.intersects(below) && t.regionOf(it) == Region.SUMMARY }
    }
}
