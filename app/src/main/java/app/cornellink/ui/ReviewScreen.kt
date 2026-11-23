package app.cornellink.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cornellink.core.DocBlock
import app.cornellink.core.DocLine
import app.cornellink.core.DocumentBuilder
import app.cornellink.core.LineKind
import app.cornellink.core.Region

@Composable
fun ReviewScreen(vm: AppViewModel) {
    val ed = vm.editor ?: return
    @Suppress("UNUSED_VARIABLE") val rev = vm.revision
    var tab by remember { mutableIntStateOf(0) }
    val context = LocalContext.current

    Column(Modifier.fillMaxSize()) {
        Bar(scroll = true) {
            Act("← Back to page") { vm.back() }
            Text("Review · ${languageName(ed.note.language)}", style = MaterialTheme.typography.titleMedium)
            Seg("Lines", tab == 0) { tab = 0 }
            Seg("Markdown", tab == 1) { tab = 1 }
            Act("Recognise again", enabled = vm.busy == null && vm.modelReady == true) { vm.recognizeAgain() }
            Act("Share", enabled = vm.review != null) {
                vm.shareIntent()?.let { context.startActivity(Intent.createChooser(it, "Share Markdown")) }
            }
            Button(onClick = { vm.export() }, enabled = vm.review != null && vm.busy == null) { Text("Export to vault") }
        }

        vm.busy?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(it, Modifier.padding(12.dp))
        }

        if (vm.modelReady == false) {
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "The ${languageName(ed.note.language)} handwriting model (about 20 MB) isn't on this tablet yet. " +
                            "It downloads once; after that recognition works offline.",
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { vm.downloadModel() }, enabled = vm.busy == null) { Text("Download") }
                }
            }
        }

        val r = vm.review ?: return@Column
        if (tab == 1) {
            MarkdownPreview(r.rendered.fileName, r.rendered.markdown)
            return@Column
        }

        val note = ed.note
        val doc = r.doc
        val headerLines = r.layout.blocks.filter { it.region == Region.HEADER }
            .flatMap { b -> b.lines.map { DocumentBuilder.resolveLine(it, note) } }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (headerLines.isNotEmpty()) {
                section("Header")
                item(key = "header") { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { headerLines.forEach { LineRow(vm, it) } } } }
            }
            if (doc.lead.isNotEmpty()) {
                section("Notes before the first cue")
                doc.lead.forEach { b -> item(key = b.key) { NotesCard(vm, b, null) } }
            }
            doc.sections.forEachIndexed { i, s ->
                section("Cue ${i + 1}")
                item(key = s.cue.key) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("CUE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            s.cue.lines.forEach { LineRow(vm, it) }
                        }
                    }
                }
                s.notes.forEach { b -> item(key = b.key) { NotesCard(vm, b, s.cue.plainText) } }
                if (s.notes.isEmpty()) item(key = s.cue.key + "-empty") {
                    Text("No notes beside this cue.", color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(start = 24.dp))
                }
            }
            if (doc.summary.isNotEmpty()) {
                section("Summary")
                doc.summary.forEach { b -> item(key = b.key) { Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { b.lines.forEach { LineRow(vm, it) } } } } }
            }
            if (doc.sections.isEmpty() && doc.lead.isEmpty() && doc.summary.isEmpty() && headerLines.isEmpty()) {
                item { Text("Nothing written on the page yet.") }
            }
        }
    }
}

private fun LazyListScope.section(title: String) {
    item(key = "section-$title") {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun NotesCard(vm: AppViewModel, block: DocBlock, cueText: String?) {
    var open by remember { mutableStateOf(false) }
    val doc = vm.review?.doc
    Card(Modifier.fillMaxWidth().padding(start = 24.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("NOTES · page ${block.page + 1}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary, modifier = Modifier.weight(1f))
                Box {
                    TextButton(onClick = { open = true }) { Text("Cue: " + (cueText?.ifBlank { "…" }?.take(40) ?: "none") + " ▾") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text("Automatic (by position)") }, onClick = { vm.setCueOverride(block.key, null); open = false })
                        DropdownMenuItem(text = { Text("No cue") }, onClick = { vm.setCueOverride(block.key, ""); open = false })
                        doc?.sections?.forEach { s ->
                            DropdownMenuItem(text = { Text(s.cue.plainText.ifBlank { "…" }.take(60)) },
                                onClick = { vm.setCueOverride(block.key, s.cue.key); open = false })
                        }
                    }
                }
            }
            block.lines.forEach { LineRow(vm, it) }
        }
    }
}

@Composable
private fun LineRow(vm: AppViewModel, line: DocLine) {
    if (line.kind == LineKind.DRAWING) {
        Text("▣ Figure ${line.figureId} — exported as SVG and embedded", modifier = Modifier.padding(vertical = 6.dp),
            color = MaterialTheme.colorScheme.secondary)
        return
    }
    val candidates = vm.candidates(line.key)
    var text by remember(line.key, candidates.firstOrNull()?.text) { mutableStateOf(vm.rawText(line.key)) }
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(
            when (line.kind) {
                LineKind.BULLET -> "•"; LineKind.NUMBERED -> "${line.number ?: 1}."
                LineKind.TASK -> if (line.taskDone) "☑" else "☐"; LineKind.HEADING -> "H"
                else -> "¶"
            },
            modifier = Modifier.width(32.dp).padding(top = 18.dp),
            color = MaterialTheme.colorScheme.secondary,
        )
        Column(Modifier.weight(1f)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; vm.setCorrection(line.key, it) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("(not recognised yet)") },
            )
            val others = candidates.map { it.text }.filter { it.isNotBlank() && it != text }.distinct().take(2)
            if (others.isNotEmpty() || line.uncertain.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (line.uncertain.isNotEmpty() && !line.corrected) {
                        val words = line.text.split(' ').filter { it.isNotEmpty() }
                        Text("Check: " + line.uncertain.sorted().mapNotNull { words.getOrNull(it) }.joinToString(", "),
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    others.forEach { alt ->
                        TextButton(onClick = { text = alt; vm.setCorrection(line.key, alt) }) { Text("→ $alt") }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownPreview(fileName: String, markdown: String) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(fileName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { clipboard.setText(AnnotatedString(markdown)) }) { Text("Copy") }
        }
        SelectionContainer {
            Text(markdown, fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}
