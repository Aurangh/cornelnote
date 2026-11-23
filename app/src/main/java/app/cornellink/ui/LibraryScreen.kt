package app.cornellink.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cornellink.core.CueLayout
import app.cornellink.data.NoteSummary
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(vm: AppViewModel) {
    var showSettings by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<NoteSummary?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setOutputFolder(uri)
    }

    Column(Modifier.fillMaxSize()) {
        Bar {
            Text("Cornell Ink", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { showSettings = true }) { Text("Settings") }
            Button(onClick = { vm.newNote() }) { Text("New note") }
        }

        if (vm.outputFolder == null) {
            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Choose the folder Cornell Ink exports into — normally your Obsidian vault. " +
                            "Notes go to Cornell/ inside it.",
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { pickFolder.launch(null) }) { Text("Choose folder") }
                }
            }
        }

        if (vm.notes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No notes yet. Tap New note to start a Cornell page.", color = MaterialTheme.colorScheme.secondary)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(vm.notes, key = { it.id }) { n ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openNote(n.id) }.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(n.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOf(n.date, "${n.pages} page${if (n.pages == 1) "" else "s"}",
                                    "edited " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(n.updatedAt)))
                                    .filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        TextButton(onClick = { confirmDelete = n }) { Text("Delete") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showSettings) SettingsDialog(vm, onPickFolder = { pickFolder.launch(null) }, onDismiss = { showSettings = false })

    confirmDelete?.let { n ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${n.title}\"?") },
            text = { Text("The handwritten note is removed from this tablet. Markdown already exported to your vault stays there.") },
            confirmButton = { TextButton(onClick = { vm.deleteNote(n.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun SettingsDialog(vm: AppViewModel, onPickFolder: () -> Unit, onDismiss: () -> Unit) {
    val s = vm.settings
    var lang by remember { mutableStateOf(s.defaultLanguage) }
    var layout by remember { mutableStateOf(s.cueLayout) }
    var uncertain by remember { mutableStateOf(s.markUncertain) }
    var blockIds by remember { mutableStateOf(s.blockIds) }
    var palm by remember { mutableStateOf(s.palmRejection) }
    var buttons by remember { mutableStateOf(s.penButtons) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { vm.refreshMarkdownOptions(); onDismiss() }) { Text("Done") } },
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Output folder", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(vm.outputFolder?.let { folderLabel(it) } ?: "Not chosen", modifier = Modifier.weight(1f))
                    TextButton(onClick = onPickFolder) { Text(if (vm.outputFolder == null) "Choose" else "Change") }
                }

                Text("Default handwriting language", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LANGUAGES.forEach { (tag, name) -> Seg(name, lang == tag) { lang = tag; s.defaultLanguage = tag } }
                }

                Text("Markdown layout", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Seg("Callouts (Obsidian)", layout == CueLayout.CALLOUT) { layout = CueLayout.CALLOUT; s.cueLayout = layout }
                    Seg("Headings (any app)", layout == CueLayout.HEADINGS) { layout = CueLayout.HEADINGS; s.cueLayout = layout }
                }

                ToggleRow("Mark uncertain words with ==…==", uncertain) { uncertain = it; s.markUncertain = it }
                ToggleRow("Add block ids (^p1b3) to trace lines back to the page", blockIds) { blockIds = it; s.blockIds = it }
                HorizontalDivider()
                ToggleRow("Palm rejection (only the pen writes)", palm) { palm = it; s.palmRejection = it }
                ToggleRow("Pen buttons: first = eraser, second = lasso", buttons) { buttons = it; s.penButtons = it }
                Spacer(Modifier.height(4.dp))
                Text(
                    "For the side-by-side Cornell look in Obsidian, copy Cornell/cornell-ink.css into " +
                        ".obsidian/snippets in your vault and enable it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
                )
            }
        },
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** "content://…/tree/primary%3ADocuments%2FVault" → "Documents/Vault". */
fun folderLabel(uri: String): String = Uri.decode(uri).substringAfterLast("/tree/").substringAfter(':').ifBlank { "Device storage" }
