package app.cornellink.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineTest {
    private val template = PageTemplate()
    private val analyzer = LayoutAnalyzer(template)

    /** Fake recogniser: assigns texts to text lines in reading order. */
    private fun recognised(note: Note, vararg texts: String): Note {
        val lines = analyzer.analyze(note.strokes).textLines()
        assertEquals("text lines found: ${lines.map { it.region to it.bounds.top }}", texts.size, lines.size)
        return note.copy(recognition = lines.zip(texts).associate { (l, t) -> l.key to listOf(Candidate(t)) })
    }

    private fun note(ink: TestInk, pages: Int = 1) =
        Note(id = "n1", createdAt = 1_795_000_000_000, language = "en", pageCount = pages, strokes = ink.strokes.toList())

    @Test fun regionsFollowTheTemplate() {
        assertEquals(Region.HEADER, template.regionAt(1000f, 100f))
        assertEquals(Region.CUE, template.regionAt(100f, 1000f))
        assertEquals(Region.NOTES, template.regionAt(1000f, 1000f))
        assertEquals(Region.SUMMARY, template.regionAt(1000f, 2600f))
    }

    @Test fun linesAndBlocks() {
        val ink = TestInk()
        ink.text(700f, 400f); ink.text(700f, 480f)   // two lines, one rule apart → one block
        ink.text(700f, 640f)                           // after a skipped line → new block
        val layout = analyzer.analyze(ink.strokes)
        val notes = layout.blocks.filter { it.region == Region.NOTES }
        assertEquals(2, notes.size)
        assertEquals(2, notes[0].lines.size)
        assertEquals(1, notes[1].lines.size)
    }

    @Test fun keysAreDeterministic() {
        val ink = TestInk(); ink.text(700f, 400f); ink.text(100f, 400f)
        val a = analyzer.analyze(ink.strokes).lines.map { it.key }
        val b = analyzer.analyze(ink.strokes.reversed()).lines.map { it.key }
        assertEquals(a, b)
    }

    @Test fun markersAreDetected() {
        val ink = TestInk()
        ink.checkbox(700f, 400f); ink.text(760f, 400f)                 // open task
        ink.checkbox(700f, 480f, ticked = true); ink.text(760f, 480f)  // done task
        ink.dot(700f, 560f); ink.text(740f, 560f)                      // bullet
        val end = ink.text(700f, 800f, words = 2); ink.underline(700f, 800f, end - 700f) // heading
        ink.circle(700f, 1000f); ink.text(760f, 1000f)                 // an "O": plain text
        val lines = analyzer.analyze(ink.strokes).lines.sortedBy { it.bounds.top }
        assertEquals(listOf(LineKind.TASK, LineKind.TASK, LineKind.BULLET, LineKind.HEADING, LineKind.TEXT), lines.map { it.kind })
        assertFalse(lines[0].taskDone); assertTrue(lines[1].taskDone)
        assertTrue("checkbox is not sent to the recogniser", lines[0].textStrokes.size == 12)
    }

    @Test fun underlineOnItsOwnClusterJoinsTheLineAbove() {
        val ink = TestInk()
        val end = ink.text(700f, 400f, words = 2)
        ink.stroke2(700f, 400f + 0.45f * 80f, end)
        val lines = analyzer.analyze(ink.strokes).lines
        assertEquals(1, lines.size); assertEquals(LineKind.HEADING, lines[0].kind)
    }

    @Test fun tallStrokesBecomeFigures() {
        val ink = TestInk()
        ink.text(700f, 400f)
        ink.sketch(800f, 600f)
        ink.word(900f, 800f, 2) // a label inside the sketch
        val n = recognised(note(ink), "Some notes here")
        val doc = DocumentBuilder.build(n)
        assertEquals(1, doc.figures.size)
        assertEquals(3, doc.figures[0].strokes.size)
        val md = MarkdownRenderer.render(doc).markdown
        assertTrue(md, md.contains("![[2026-11-18-some-notes-here-fig1.svg]]") || md.contains("-fig1.svg]]"))
    }

    @Test fun highlighterMarksTheLine() {
        val ink = TestInk()
        val end = ink.text(700f, 400f); ink.highlight(690f, 400f, end - 680f)
        val line = analyzer.analyze(ink.strokes).lines.single()
        assertTrue(line.highlighted)
    }

    @Test fun cueLinking() {
        val ink = TestInk()
        ink.text(700f, 320f)                         // lead: above the first cue
        ink.text(40f, 500f, words = 2)               // cue A
        ink.text(700f, 500f); ink.text(700f, 580f)   // notes beside A
        ink.text(700f, 900f)                         // no cue beside it → continues A
        ink.text(40f, 1300f, words = 2)              // cue B
        ink.text(700f, 1300f)                        // notes beside B
        ink.text(100f, 2600f)                        // summary
        val n = recognised(
            note(ink),
            // reading order: cue lines first (region order CUE, NOTES, SUMMARY), then notes, then summary
            "Cue A", "Cue B",
            "Lead text", "Beside A one", "beside A two", "Continues A", "Beside B",
            "The summary.",
        )
        val doc = DocumentBuilder.build(n)
        assertEquals(listOf("Lead text"), doc.lead.map { it.plainText })
        assertEquals(listOf("Cue A", "Cue B"), doc.sections.map { it.cue.plainText })
        assertEquals(listOf("Beside A one beside A two", "Continues A"), doc.sections[0].notes.map { it.plainText })
        assertEquals(listOf("Beside B"), doc.sections[1].notes.map { it.plainText })

        // Override: move "Continues A" to cue B.
        val cont = doc.sections[0].notes[1].key
        val doc2 = DocumentBuilder.build(n.copy(cueOverrides = mapOf(cont to doc.sections[1].cue.key)))
        assertEquals(listOf("Beside B", "Continues A"), doc2.sections[1].notes.map { it.plainText }.sorted())
    }

    @Test fun cueCarriesAcrossPages() {
        val p0 = TestInk(0); p0.text(40f, 500f, 2); p0.text(700f, 500f)
        val p1 = TestInk(1); p1.text(700f, 400f)
        val strokes = p0.strokes + p1.strokes.map { it.copy(id = it.id + 1000) }
        val n0 = Note("n", 0L, language = "en", pageCount = 2, strokes = strokes)
        val lines = analyzer.analyze(strokes).textLines()
        val n = n0.copy(recognition = lines.zip(listOf("Cue", "Page one", "Page two")).associate { (l, t) -> l.key to listOf(Candidate(t)) })
        val doc = DocumentBuilder.build(n)
        assertTrue(doc.lead.isEmpty())
        assertEquals(2, doc.sections.single().notes.size)
    }

    @Test fun markdownCalloutLayout() {
        val ink = TestInk()
        ink.text(40f, 500f, 2)                                     // cue
        ink.text(700f, 500f)                                       // paragraph
        ink.dot(700f, 580f); ink.text(740f, 580f)                  // bullet
        ink.checkbox(700f, 660f); ink.text(760f, 660f)             // task
        ink.text(100f, 2600f)                                      // summary
        var n = recognised(note(ink), "What drives loss?", "Output drops when hot", "Ventilate", "Ask O&M for logs", "Heat matters most.")
        n = n.copy(header = HeaderFields(title = "Lecture 4: PV losses", course = "Renewables", tags = listOf("pv")))
        val out = MarkdownRenderer.render(DocumentBuilder.build(n))
        val md = out.markdown
        println(md)
        assertTrue(out.fileName.endsWith("-lecture-4-pv-losses.md"))
        assertTrue(md.startsWith("---\ntitle: \"Lecture 4: PV losses\"\n"))
        assertTrue(md.contains("tags: [cornell, pv]"))
        assertTrue(md.contains("> [!cue] What drives loss?\n> Output drops when hot\n>\n> - Ventilate\n> - [ ] Ask O&M for logs"))
        assertTrue(md.contains("## Summary\n\nHeat matters most."))

        val headings = MarkdownRenderer.render(DocumentBuilder.build(n), MarkdownOptions(layout = CueLayout.HEADINGS)).markdown
        assertTrue(headings.contains("### What drives loss?\n\nOutput drops when hot\n\n- Ventilate\n- [ ] Ask O&M for logs"))
    }

    @Test fun textMarkersNumbersAndHyphens() {
        val ink = TestInk()
        ink.text(700f, 400f); ink.text(700f, 480f); ink.text(700f, 560f); ink.text(700f, 640f)
        val n = recognised(note(ink), "1. First step", "2) Second", "A long hyphen-", "ated word")
        val md = MarkdownRenderer.render(DocumentBuilder.build(n)).markdown
        assertTrue(md, md.contains("1. First step\n2. Second\n\nA long hyphenated word"))
    }

    @Test fun uncertainWordsAndCorrections() {
        assertEquals(setOf(1), Uncertainty.uncertainWords("the cat sat", "the cot sat"))
        assertEquals(emptySet<Int>(), Uncertainty.uncertainWords("same", "same"))
        val ink = TestInk(); ink.text(700f, 400f)
        val key = analyzer.analyze(ink.strokes).textLines().single().key
        val n = note(ink).copy(recognition = mapOf(key to listOf(Candidate("the cat sat"), Candidate("the cot sat"))))
        assertTrue(MarkdownRenderer.render(DocumentBuilder.build(n)).markdown.contains("the ==cat== sat"))
        val fixed = n.copy(corrections = mapOf(key to "the cat sat"))
        assertTrue(MarkdownRenderer.render(DocumentBuilder.build(fixed)).markdown.contains("\nthe cat sat\n"))
    }

    @Test fun exportRule() {
        val ink = TestInk(); ink.text(700f, 400f)
        val n = recognised(note(ink), "Hello")
        val v1 = MarkdownRenderer.render(DocumentBuilder.build(n)).markdown
        val v2 = MarkdownRenderer.render(DocumentBuilder.build(n.copy(corrections = n.recognition.keys.associateWith { "Hello world" }))).markdown
        assertEquals(ExportRule.Decision.WRITE, ExportRule.decide(null, v1))
        assertEquals(ExportRule.Decision.UNCHANGED, ExportRule.decide(v1, v1))
        assertEquals(ExportRule.Decision.WRITE, ExportRule.decide(v1, v2))
        val edited = v1.replace("Hello", "Hello, edited in Obsidian")
        assertEquals(ExportRule.Decision.WRITE_COPY, ExportRule.decide(edited, v2))
        assertEquals("a (new).md", ExportRule.copyName("a.md"))
    }

    @Test fun slugsAreAscii() {
        assertEquals("2026-11-22-leccion-4-perdidas-fv", Slug.of("2026-11-22", "Lección 4: Pérdidas FV"))
        assertEquals("2026-11-22", Slug.of("2026-11-22", "¿?"))
    }

    @Test fun editorUndoKeepsReviewWork() {
        val ink = TestInk(); ink.text(700f, 400f)
        val ed = NoteEditor(note(ink).copy(strokes = emptyList()), clock = { 1L })
        ink.strokes.forEach { ed.addStroke(it) }
        ed.setCorrection("k", "fixed")
        ed.undo()
        assertEquals(ink.strokes.size - 1, ed.note.strokes.size)
        assertEquals("fixed", ed.note.corrections["k"])
        ed.redo()
        assertEquals(ink.strokes.size, ed.note.strokes.size)
        ed.moveStrokes(setOf(1L), 10f, 0f)
        assertEquals(ink.strokes[0].bounds.left + 10f, ed.note.strokes.first { it.id == 1L }.bounds.left)
        ed.setLanguage("fr")
        assertTrue(ed.note.recognition.isEmpty())
    }

    @Test fun svgFigure() {
        val ink = TestInk(); ink.sketch(800f, 600f)
        val svg = SvgRenderer.render(ink.strokes)
        assertTrue(svg.startsWith("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 360 360\""))
        assertTrue(svg.contains("stroke=\"#202020\""))
    }

    @Test fun wobblyBaselinesStillGroup() {
        val rnd = java.util.Random(7)
        val ink = TestInk()
        // 6 lines on 8 mm rules, each word drifting up to ±0.15 r, plus a skipped line before the last two.
        val baselines = listOf(400f, 480f, 560f, 640f, 800f, 880f)
        for (b in baselines) {
            var x = 700f
            repeat(4) { x = ink.word(x, b + (rnd.nextFloat() - 0.5f) * 0.3f * ink.r) + 0.4f * ink.r }
        }
        val blocks = analyzer.analyze(ink.strokes).blocks
        assertEquals(listOf(4, 2), blocks.map { it.lines.size })
    }
}

private fun TestInk.stroke2(x0: Float, y: Float, x1: Float) = underline(x0, y - 0.15f * r, x1 - x0)
