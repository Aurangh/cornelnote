package app.cornellink.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.cornellink.core.ExportRule
import app.cornellink.core.RenderedNote

/**
 * Writes the Markdown and its SVG figures into the folder the user picked
 * (normally an Obsidian vault): `Cornell/<slug>.md` and `Cornell/attachments/`.
 */
class Exporter(private val context: Context) {

    data class Result(val path: String, val decision: ExportRule.Decision, val figures: Int)

    fun export(tree: Uri, note: RenderedNote): Result {
        val root = DocumentFile.fromTreeUri(context, tree)
            ?: error("The output folder is not available. Choose it again in Settings.")
        if (!root.canWrite()) error("Cornell Ink can't write to the output folder. Choose it again in Settings.")
        val dir = subdir(root, "Cornell")
        val attachments = subdir(dir, "attachments")

        val existing = dir.findFile(note.fileName)
        val old = existing?.let { read(it.uri) }
        val decision = ExportRule.decide(old, note.markdown)
        val written = when (decision) {
            ExportRule.Decision.UNCHANGED -> note.fileName
            ExportRule.Decision.WRITE -> {
                write(existing ?: create(dir, "text/markdown", note.fileName), note.markdown); note.fileName
            }
            ExportRule.Decision.WRITE_COPY -> {
                val name = ExportRule.copyName(note.fileName)
                write(dir.findFile(name) ?: create(dir, "text/markdown", name), note.markdown); name
            }
        }
        for ((name, svg) in note.figures) {
            write(attachments.findFile(name) ?: create(attachments, "image/svg+xml", name), svg)
        }
        if (dir.findFile(CSS_NAME) == null) write(create(dir, "text/css", CSS_NAME), CSS)
        return Result("Cornell/$written", decision, note.figures.size)
    }

    private fun subdir(parent: DocumentFile, name: String): DocumentFile =
        parent.findFile(name)?.takeIf { it.isDirectory }
            ?: parent.createDirectory(name)
            ?: error("Couldn't create the folder $name")

    private fun create(dir: DocumentFile, mime: String, name: String): DocumentFile =
        dir.createFile(mime, name) ?: error("Couldn't create $name")

    private fun read(uri: Uri): String? =
        context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }

    private fun write(file: DocumentFile, text: String) {
        context.contentResolver.openOutputStream(file.uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            ?: error("Couldn't write ${file.name}")
    }

    companion object {
        const val CSS_NAME = "cornell-ink.css"
        /** Same file as obsidian/cornell-ink.css in the project. */
        val CSS = """
            /* Cornell Ink — Obsidian CSS snippet.
               Copy to <vault>/.obsidian/snippets/ and enable it under Settings → Appearance → CSS snippets.
               Renders each "> [!cue] …" callout as a two-column Cornell row. */
            .callout[data-callout="cue"] {
                --callout-color: 79, 124, 196;
                --callout-icon: lucide-help-circle;
                display: grid;
                grid-template-columns: 30% 1fr;
                column-gap: 1em;
                padding: 0.6em 0.9em;
            }
            .callout[data-callout="cue"] > .callout-title {
                grid-column: 1;
                align-self: start;
                padding-right: 0.9em;
                border-right: 1px solid var(--background-modifier-border);
                font-weight: 600;
            }
            .callout[data-callout="cue"] > .callout-content { grid-column: 2; padding: 0; }
            .callout[data-callout="cue"] > .callout-content > :first-child { margin-top: 0; }
        """.trimIndent() + "\n"
    }
}
