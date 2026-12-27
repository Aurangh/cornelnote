package app.cornellink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenPageTest {
    private val t = PageTemplate.openPage(2400f)
    private fun editor(template: PageTemplate = t) =
        NoteEditor(Note("n", 0L, language = "en", template = template), clock = { 5L })

    private fun NoteEditor.write(ink: TestInk, from: Int = 0) = ink.strokes.drop(from).forEach { addStroke(it) }

    @Test fun writingAtTheTopChangesNothing() {
        val ed = editor(); val ink = TestInk(); ink.text(900f, 320f); ed.write(ink)
        assertEquals(t, ed.note.template)
    }

    @Test fun notesPushTheSummaryDownWithItsInk() {
        val ed = editor(); val ink = TestInk()
        ink.text(100f, t.summaryTop + 100f); ed.write(ink)
        val before = ed.note.strokes.map { it.bounds.top }
        val rules = 80f; val n = ink.strokes.size
        ink.text(900f, t.summaryTop - 40f); ed.write(ink, n)
        val t2 = ed.note.template
        val dy = t2.summaryTop - t.summaryTop
        assertTrue(dy >= 6 * rules)
        assertEquals(0f, dy % rules, 0.1f)
        assertEquals(t.headerBottom, t2.headerBottom, 0.1f)
        assertEquals(t.height - t.summaryTop, t2.height - t2.summaryTop, 0.1f)
        assertEquals(before.map { it + dy }, ed.note.strokes.take(n).map { it.bounds.top })
        assertEquals(listOf(Region.NOTES, Region.SUMMARY), LayoutAnalyzer(t2).analyze(ed.note.strokes).blocks.map { it.region })
        // The page grew once, not once per letter.
        assertTrue(dy <= 9 * rules)
    }

    @Test fun lineKeysSurviveGrowth() {
        val ed = editor(); val ink = TestInk(); ink.text(100f, t.summaryTop + 100f); ed.write(ink)
        val key = LayoutAnalyzer(ed.note.template).analyze(ed.note.strokes).lines.single().key
        val n = ink.strokes.size; ink.text(900f, t.summaryTop - 40f); ed.write(ink, n)
        val keys = LayoutAnalyzer(ed.note.template).analyze(ed.note.strokes).lines.map { it.key }
        assertTrue(key in keys)
    }

    @Test fun summaryGrowsWhenItFillsUp() {
        val ed = editor(); val ink = TestInk(); ink.text(100f, t.height - 20f); ed.write(ink)
        assertEquals(t.summaryTop, ed.note.template.summaryTop, 0.1f)
        assertTrue(ed.note.template.height >= t.height + 480f)
    }

    @Test fun aDotAboveSummaryInkDoesNotOpenAGap() {
        val ed = editor(); val ink = TestInk()
        ink.word(100f, t.summaryTop + 40f)                 // letters start just under the line
        ink.dot(110f, t.summaryTop + 10f)                  // the dot of the i lands just above it
        ed.write(ink)
        assertEquals(t.summaryTop, ed.note.template.summaryTop, 0.1f)
        // It also travels with its word when the notes push the summary down.
        val n = ink.strokes.size; val dot = ink.strokes.last()
        ink.text(900f, t.summaryTop - 100f); ed.write(ink, n)
        val dy = ed.note.template.summaryTop - t.summaryTop
        assertTrue(dy > 0f)
        assertEquals(dot.bounds.top + dy, ed.note.strokes.first { it.id == dot.id }.bounds.top, 0.1f)
    }

    @Test fun undoRestoresThePage() {
        val ed = editor(); val ink = TestInk(); ink.dot(900f, t.summaryTop - 40f); ed.write(ink)
        val grown = ed.note.template
        ed.undo(); assertEquals(t, ed.note.template)
        ed.redo(); assertEquals(grown, ed.note.template)
    }

    @Test fun movingInkDownMakesRoom() {
        val ed = editor(); val ink = TestInk(); ink.text(900f, 320f); ed.write(ink)
        ed.moveStrokes(ink.strokes.map { it.id }.toSet(), 0f, t.summaryTop - 340f)
        assertTrue(ed.note.template.summaryTop > t.summaryTop)
    }

    @Test fun fillHeightLengthensOnceAndIsNotAnEdit() {
        val ed = editor()
        ed.fillHeight(1950f)
        assertTrue(ed.note.template.height in 1950f..2030f)
        assertEquals(0L, ed.note.updatedAt); assertTrue(!ed.canUndo)
        val n = ed.note; ed.fillHeight(1950f); assertSame(n, ed.note)
    }

    @Test fun a4NotesKeepTheirSize() {
        val ed = editor(PageTemplate()); val ink = TestInk(); ink.text(900f, 2400f); ink.text(100f, 2950f); ed.write(ink)
        ed.fillHeight(9000f)
        assertEquals(PageTemplate(), ed.note.template)
    }
}
