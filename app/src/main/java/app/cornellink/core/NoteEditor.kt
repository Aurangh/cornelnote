package app.cornellink.core

/**
 * Holds the note being edited and its undo/redo history. Every edit is one
 * undo step (an eraser gesture or a lasso move counts as one).
 */
class NoteEditor(initial: Note, private val clock: () -> Long = System::currentTimeMillis) {
    var note: Note = initial
        private set

    private val undoStack = ArrayDeque<Note>()
    private val redoStack = ArrayDeque<Note>()
    private val listeners = mutableListOf<() -> Unit>()

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    fun nextStrokeId(): Long = (note.strokes.maxOfOrNull { it.id } ?: 0L) + 1L

    fun strokesOnPage(page: Int) = note.strokes.filter { it.page == page }

    fun addStroke(s: InkStroke) = edit { OpenPage.makeRoom(it.copy(strokes = it.strokes + s), setOf(s.id)) }

    fun removeStrokes(ids: Set<Long>) {
        if (ids.isEmpty()) return
        edit { it.copy(strokes = it.strokes.filterNot { s -> s.id in ids }) }
    }

    fun moveStrokes(ids: Set<Long>, dx: Float, dy: Float) {
        if (ids.isEmpty() || (dx == 0f && dy == 0f)) return
        edit { n ->
            OpenPage.makeRoom(n.copy(strokes = n.strokes.map { s -> if (s.id in ids) s.translated(dx, dy) else s }), ids)
        }
    }

    fun setDrawing(ids: Set<Long>, drawing: Boolean) {
        if (ids.isEmpty()) return
        edit { it.copy(strokes = it.strokes.map { s -> if (s.id in ids) s.copy(isDrawing = drawing) else s }) }
    }

    fun addPage(): Int { edit { it.copy(pageCount = it.pageCount + 1) }; return note.pageCount - 1 }

    fun deletePage(page: Int) {
        if (note.pageCount <= 1) return
        edit { n ->
            n.copy(
                pageCount = n.pageCount - 1,
                strokes = n.strokes.filter { it.page != page }.map { if (it.page > page) it.copy(page = it.page - 1) else it },
            )
        }
    }

    /** Makes an open page at least as long as the screen. Not an undo step, and not an edit as far as dates go. */
    fun fillHeight(minHeight: Float) {
        val filled = OpenPage.fill(note, minHeight)
        if (filled !== note) { note = filled; notifyChanged() }
    }

    fun setHeader(h: HeaderFields) = edit { it.copy(header = h) }

    fun setLanguage(lang: String) {
        if (lang == note.language) return
        // Cached results belong to the old language model.
        edit { it.copy(language = lang, recognition = emptyMap()) }
    }

    /** Not an undo step: review edits are saved straight away. */
    fun setCorrection(lineKey: String, text: String?) = silent {
        it.copy(corrections = if (text == null) it.corrections - lineKey else it.corrections + (lineKey to text))
    }

    fun setCueOverride(notesKey: String, cueKey: String?) = silent {
        it.copy(cueOverrides = if (cueKey == null) it.cueOverrides - notesKey else it.cueOverrides + (notesKey to cueKey))
    }

    fun setRecognition(map: Map<String, List<Candidate>>) = silent { it.copy(recognition = map) }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(note); note = keepReview(prev); notifyChanged()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(note); note = keepReview(next); notifyChanged()
    }

    /** Undo only touches ink and page edits; review work (corrections, links, recognition cache) is kept. */
    private fun keepReview(n: Note) = n.copy(
        corrections = note.corrections,
        cueOverrides = note.cueOverrides,
        recognition = if (n.language == note.language) note.recognition else n.recognition,
        updatedAt = clock(),
    )

    private fun edit(f: (Note) -> Note) {
        undoStack.addLast(note)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        note = f(note).copy(updatedAt = clock())
        notifyChanged()
    }

    private fun silent(f: (Note) -> Note) {
        note = f(note).copy(updatedAt = clock()); notifyChanged()
    }

    private fun notifyChanged() = listeners.toList().forEach { it() }

    companion object { const val MAX_UNDO = 200 }
}
