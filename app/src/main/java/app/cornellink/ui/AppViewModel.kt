package app.cornellink.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.cornellink.core.Candidate
import app.cornellink.core.CornellDoc
import app.cornellink.core.DocumentBuilder
import app.cornellink.core.ExportRule
import app.cornellink.core.HeaderFields
import app.cornellink.core.Layout
import app.cornellink.core.LayoutAnalyzer
import app.cornellink.core.MarkdownRenderer
import app.cornellink.core.Note
import app.cornellink.core.NoteEditor
import app.cornellink.core.PageTemplate
import app.cornellink.core.RenderedNote
import app.cornellink.data.Exporter
import app.cornellink.data.NoteStore
import app.cornellink.data.NoteSummary
import app.cornellink.data.Settings
import app.cornellink.reco.MlKitRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID

enum class Screen { LIBRARY, EDITOR, REVIEW }

data class ReviewState(val layout: Layout, val doc: CornellDoc, val rendered: RenderedNote)

val LANGUAGES = listOf("es" to "Español", "en" to "English", "fr" to "Français")

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = NoteStore(File(app.filesDir, "notes"))
    val settings = Settings(app)
    private val recognizer = MlKitRecognizer()

    var screen by mutableStateOf(Screen.LIBRARY); private set
    var notes by mutableStateOf<List<NoteSummary>>(emptyList()); private set
    var editor by mutableStateOf<NoteEditor?>(null); private set
    /** Bumped on every edit so Compose re-reads the editor. */
    var revision by mutableIntStateOf(0); private set
    var page by mutableIntStateOf(0)
    var review by mutableStateOf<ReviewState?>(null); private set
    /** null = not checked yet. */
    var modelReady by mutableStateOf<Boolean?>(null); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var outputFolder by mutableStateOf(settings.outputTree); private set

    private var saveJob: Job? = null
    private val onEdit: () -> Unit = {
        revision++
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(1500); saveNow() }
    }

    init { refreshList() }

    // ---------------------------------------------------------------- library

    fun refreshList() {
        viewModelScope.launch { notes = withContext(Dispatchers.IO) { store.list() } }
    }

    fun newNote() {
        val now = System.currentTimeMillis()
        val note = Note(
            id = UUID.randomUUID().toString(),
            createdAt = now,
            language = settings.defaultLanguage,
            header = HeaderFields(date = LocalDate.now().toString()),
            template = PageTemplate.openPage(screenWidthUnits()),
        )
        open(note)
        saveNow()
    }

    /** Screen width in page units (160 dp = 1 inch = 254 units), so rules come out about 8 mm apart. */
    private fun screenWidthUnits(): Float {
        val dm = getApplication<Application>().resources.displayMetrics
        return (dm.widthPixels / dm.density / 160f * 254f).coerceIn(1400f, 3200f)
    }

    fun openNote(id: String) {
        viewModelScope.launch {
            val note = runCatching { withContext(Dispatchers.IO) { store.load(id) } }
                .getOrElse { message = "Couldn't open that note: ${it.message}"; return@launch }
            open(note)
        }
    }

    private fun open(note: Note) {
        editor?.removeListener(onEdit)
        editor = NoteEditor(note).also { it.addListener(onEdit) }
        page = 0; review = null; modelReady = null
        screen = Screen.EDITOR
    }

    fun deleteNote(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            refreshList()
        }
    }

    fun setOutputFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags) }
        settings.outputTree = uri.toString()
        outputFolder = uri.toString()
    }

    // ----------------------------------------------------------------- editor

    fun saveNow() {
        val ed = editor ?: return
        val note = ed.note
        val title = displayTitle(note)
        saveJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { store.save(note, title) }.onFailure { message = "Couldn't save: ${it.message}" }
        }
    }

    /** Typed title, else the handwritten header as last recognised, else a placeholder. */
    fun displayTitle(note: Note): String =
        note.header.title.ifBlank {
            review?.doc?.header?.title?.takeIf { it != "Untitled note" } ?: "Untitled note"
        }

    fun closeEditor() {
        saveNow()
        editor?.removeListener(onEdit)
        editor = null; review = null
        screen = Screen.LIBRARY
        viewModelScope.launch { delay(300); refreshList() }
    }

    fun back() {
        when (screen) {
            Screen.REVIEW -> screen = Screen.EDITOR
            Screen.EDITOR -> closeEditor()
            Screen.LIBRARY -> Unit
        }
    }

    fun addPage() { editor?.let { page = it.addPage() } }

    fun deletePage() {
        val ed = editor ?: return
        if (ed.note.pageCount <= 1) return
        ed.deletePage(page)
        page = page.coerceAtMost(ed.note.pageCount - 1)
    }

    fun setHeader(h: HeaderFields) { editor?.setHeader(h) }
    fun setLanguage(lang: String) { editor?.setLanguage(lang); modelReady = null }

    // ----------------------------------------------------------------- review

    fun openReview() {
        screen = Screen.REVIEW
        viewModelScope.launch { recognizeAndBuild() }
    }

    fun downloadModel() {
        val lang = editor?.note?.language ?: return
        viewModelScope.launch {
            busy = "Downloading the ${languageName(lang)} handwriting model…"
            runCatching { recognizer.download(lang) }
                .onFailure { message = "Download failed: ${it.message}. Check the Wi-Fi and try again." }
            busy = null
            recognizeAndBuild()
        }
    }

    /** Re-run recognition for every line, ignoring the cache (corrections are kept). */
    fun recognizeAgain() {
        editor?.setRecognition(emptyMap())
        viewModelScope.launch { recognizeAndBuild() }
    }

    private suspend fun recognizeAndBuild() {
        val ed = editor ?: return
        val note0 = ed.note
        busy = "Reading the page layout…"
        val layout = withContext(Dispatchers.Default) { LayoutAnalyzer(note0.template).analyze(note0.strokes) }
        val lines = layout.textLines()
        val missing = lines.filter { it.key !in note0.recognition }
        if (missing.isNotEmpty()) {
            val ready = runCatching { recognizer.isDownloaded(note0.language) }.getOrDefault(false)
            modelReady = ready
            if (ready) {
                val fresh = LinkedHashMap<String, List<Candidate>>()
                var pre = ""
                var lastRegion: Any? = null
                for ((i, l) in lines.withIndex()) {
                    if (l.region != lastRegion) { pre = ""; lastRegion = l.region }
                    var result: List<Candidate>? = note0.recognition[l.key]
                    if (result == null) {
                        busy = "Recognising line ${i + 1} of ${lines.size}…"
                        result = try {
                            recognizer.recognize(note0.language, l.textStrokes, pre, l.bounds)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null // not cached: tried again next time
                        }
                    }
                    if (result != null) fresh[l.key] = result
                    pre = note0.corrections[l.key] ?: result?.firstOrNull()?.text ?: ""
                }
                // Keys of lines that no longer exist are dropped here.
                ed.setRecognition(fresh)
            }
        } else {
            modelReady = true
            // Prune stale cache entries.
            val keep = lines.map { it.key }.toSet()
            if (note0.recognition.keys.any { it !in keep }) ed.setRecognition(note0.recognition.filterKeys { it in keep })
        }
        busy = null
        rebuild(layout)
    }

    private fun rebuild(layout: Layout? = review?.layout) {
        val ed = editor ?: return
        val l = layout ?: return
        val doc = DocumentBuilder.build(ed.note, l)
        review = ReviewState(l, doc, MarkdownRenderer.render(doc, settings.markdownOptions()))
    }

    /** Text shown in the review field: the user's correction, else the recogniser's best guess. */
    fun rawText(lineKey: String): String {
        val n = editor?.note ?: return ""
        return n.corrections[lineKey] ?: n.recognition[lineKey]?.firstOrNull()?.text ?: ""
    }

    fun candidates(lineKey: String): List<Candidate> = editor?.note?.recognition?.get(lineKey).orEmpty()

    fun setCorrection(lineKey: String, text: String) {
        val ed = editor ?: return
        val best = ed.note.recognition[lineKey]?.firstOrNull()?.text
        ed.setCorrection(lineKey, if (text == best) null else text)
        rebuild()
    }

    fun setCueOverride(notesKey: String, cueKey: String?) {
        editor?.setCueOverride(notesKey, cueKey)
        rebuild()
    }

    fun refreshMarkdownOptions() = rebuild()

    fun export() {
        val tree = outputFolder ?: run { message = "Choose an output folder first (Settings in the library)."; return }
        val r = review ?: return
        viewModelScope.launch {
            busy = "Exporting…"
            val result = runCatching { withContext(Dispatchers.IO) { Exporter(getApplication<Application>()).export(Uri.parse(tree), r.rendered) } }
            busy = null
            saveNow()
            message = result.fold(
                onSuccess = {
                    when (it.decision) {
                        ExportRule.Decision.WRITE -> "Saved ${it.path}" + if (it.figures > 0) " and ${it.figures} figure(s)" else ""
                        ExportRule.Decision.UNCHANGED -> "No changes since the last export (${it.path})"
                        ExportRule.Decision.WRITE_COPY -> "The note was edited in Obsidian, so this version was saved as ${it.path}"
                    }
                },
                onFailure = { "Export failed: ${it.message}" },
            )
        }
    }

    fun shareIntent(): Intent? {
        val r = review ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_SUBJECT, r.rendered.fileName)
            putExtra(Intent.EXTRA_TEXT, r.rendered.markdown)
        }
    }

    override fun onCleared() {
        recognizer.close()
        super.onCleared()
    }
}

fun languageName(tag: String) = LANGUAGES.firstOrNull { it.first == tag }?.second ?: tag
