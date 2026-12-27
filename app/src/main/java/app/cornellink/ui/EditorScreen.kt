package app.cornellink.ui

import android.app.Activity
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.height
import app.cornellink.core.HeaderFields
import app.cornellink.ui.InkCanvasView.Mode

private val PEN_COLORS = listOf(
    0xFF1B1B1F.toInt(), // ink black
    0xFF1E5BB8.toInt(), // blue
    0xFFC62828.toInt(), // red
    0xFF2E7D32.toInt(), // green
    0xFF6A1B9A.toInt(), // purple
    0xFFE65100.toInt(), // orange
)
private val HIGHLIGHTERS = listOf(0xFFFFD54F.toInt(), 0xFF81D4FA.toInt(), 0xFFA5D6A7.toInt())
/** Page units (0.1 mm): 0.3, 0.45 and 0.7 mm. */
private val WIDTHS = listOf("Fine" to 3f, "Medium" to 4.5f, "Bold" to 7f)

@Composable
fun EditorScreen(vm: AppViewModel) {
    val ed = vm.editor ?: return
    @Suppress("UNUSED_VARIABLE") val rev = vm.revision // recompose on every edit
    val note = ed.note

    var mode by remember { mutableStateOf(Mode.PEN) }
    var color by remember { mutableIntStateOf(PEN_COLORS[0]) }
    var highlighter by remember { mutableIntStateOf(HIGHLIGHTERS[0]) }
    var widthIdx by remember { mutableIntStateOf(1) }
    var selection by remember { mutableStateOf(emptySet<Long>()) }
    var showDetails by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    var canvas by remember { mutableStateOf<InkCanvasView?>(null) }

    // Open page, or an old A4 note with several pages.
    val open = note.template.open
    var fullPage by remember { mutableStateOf(vm.settings.fullPage) }
    val activity = LocalContext.current as? Activity
    DisposableEffect(fullPage) {
        val bars = activity?.window?.insetsController
        if (fullPage) {
            bars?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsets.Type.systemBars())
        }
        onDispose { bars?.show(WindowInsets.Type.systemBars()) }
    }

    Column(Modifier.fillMaxSize()) {
        // Row 1: note-level actions
        if (!fullPage) Bar(scroll = true) {
            Act("← Notes") { vm.closeEditor() }
            Text(vm.displayTitle(note), style = MaterialTheme.typography.titleMedium)
            Act("Details") { showDetails = true }
            VerticalDivider(Modifier.height(28.dp))
            LANGUAGES.forEach { (tag, _) -> Seg(tag.uppercase(), note.language == tag) { vm.setLanguage(tag) } }
            VerticalDivider(Modifier.height(28.dp))
            Act("Undo", enabled = ed.canUndo) { ed.undo() }
            Act("Redo", enabled = ed.canRedo) { ed.redo() }
            if (!open) {
                VerticalDivider(Modifier.height(28.dp))
                Act("◀", enabled = vm.page > 0) { vm.page -= 1 }
                Text("Page ${vm.page + 1} / ${note.pageCount}")
                Act("▶", enabled = vm.page < note.pageCount - 1) { vm.page += 1 }
                Act("+ Page") { vm.addPage() }
                Act("Delete page", enabled = note.pageCount > 1) { confirmDeletePage = true }
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.saveNow(); vm.openReview() }) { Text("Convert to Markdown") }
        }
        // Row 2: tools
        Bar(scroll = true) {
            Seg("Full page", fullPage) { fullPage = !fullPage; vm.settings.fullPage = fullPage }
            if (fullPage) {
                Act("Undo", enabled = ed.canUndo) { ed.undo() }
                Act("Redo", enabled = ed.canRedo) { ed.redo() }
            }
            VerticalDivider(Modifier.height(28.dp))
            Seg("Pen", mode == Mode.PEN) { mode = Mode.PEN }
            Seg("Highlighter", mode == Mode.HIGHLIGHTER) { mode = Mode.HIGHLIGHTER }
            Seg("Eraser", mode == Mode.ERASER) { mode = Mode.ERASER }
            Seg("Lasso", mode == Mode.LASSO) { mode = Mode.LASSO }
            VerticalDivider(Modifier.height(28.dp))
            if (mode == Mode.HIGHLIGHTER) {
                HIGHLIGHTERS.forEach { c -> Swatch(c, highlighter == c) { highlighter = c } }
            } else {
                PEN_COLORS.forEach { c -> Swatch(c, color == c) { color = c; if (mode != Mode.PEN) mode = Mode.PEN } }
                VerticalDivider(Modifier.height(28.dp))
                WIDTHS.forEachIndexed { i, (label, _) -> Seg(label, widthIdx == i) { widthIdx = i } }
            }
            VerticalDivider(Modifier.height(28.dp))
            if (selection.isNotEmpty()) {
                Text("${selection.size} selected")
                val isFigure = canvas?.selectionIsDrawing() == true
                Act(if (isFigure) "Back to text" else "Keep as drawing") { canvas?.markSelectionAsDrawing(!isFigure) }
                Act("Delete") { canvas?.deleteSelection() }
                Act("Deselect") { canvas?.clearSelection() }
            } else {
                Act("Fit width") { canvas?.fitWidth() }
                if (open) {
                    Act("Top") { canvas?.goToTop() }
                    Act("Summary") { canvas?.goToSummary() }
                } else Act("Fit page") { canvas?.fitPage() }
            }
        }

        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { ctx ->
                InkCanvasView(ctx).also { v ->
                    v.onSelectionChanged = { selection = it }
                    canvas = v
                }
            },
            update = { v ->
                v.editor = ed
                v.page = vm.page
                v.mode = mode
                v.penColor = color
                v.highlighterColor = highlighter
                v.penWidth = WIDTHS[widthIdx].second
                v.palmRejection = vm.settings.palmRejection
                v.penButtons = vm.settings.penButtons
            },
        )
    }

    if (showDetails) DetailsDialog(note.header, onDismiss = { showDetails = false }) { vm.setHeader(it); showDetails = false }

    if (confirmDeletePage) {
        AlertDialog(
            onDismissRequest = { confirmDeletePage = false },
            title = { Text("Delete page ${vm.page + 1}?") },
            text = { Text("Everything written on this page is removed. You can undo this.") },
            confirmButton = { TextButton(onClick = { vm.deletePage(); confirmDeletePage = false }) { Text("Delete page") } },
            dismissButton = { TextButton(onClick = { confirmDeletePage = false }) { Text("Cancel") } },
        )
    }
}

/** Typed header fields. Blank title = use the handwritten header. */
@Composable
fun DetailsDialog(initial: HeaderFields, onDismiss: () -> Unit, onSave: (HeaderFields) -> Unit) {
    var title by remember { mutableStateOf(initial.title) }
    var course by remember { mutableStateOf(initial.course) }
    var tags by remember { mutableStateOf(initial.tags.joinToString(", ")) }
    var date by remember { mutableStateOf(initial.date) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Note details") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title (blank = use the handwritten header)") }, singleLine = true)
                OutlinedTextField(course, { course = it }, label = { Text("Course or project") }, singleLine = true)
                OutlinedTextField(tags, { tags = it }, label = { Text("Tags, comma-separated") }, singleLine = true)
                OutlinedTextField(date, { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(HeaderFields(
                    title = title.trim(), course = course.trim(),
                    tags = tags.split(',').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() },
                    date = date.trim(),
                ))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
