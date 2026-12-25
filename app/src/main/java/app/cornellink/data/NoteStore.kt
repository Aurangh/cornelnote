package app.cornellink.data

import app.cornellink.core.Candidate
import app.cornellink.core.HeaderFields
import app.cornellink.core.InkPoint
import app.cornellink.core.InkStroke
import app.cornellink.core.Note
import app.cornellink.core.PageTemplate
import app.cornellink.core.Tool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

data class NoteSummary(val id: String, val title: String, val date: String, val pages: Int, val updatedAt: Long)

/**
 * One `.cink` package per note: a zip holding `meta.json` (for the library
 * list) and `note.json` (ink, corrections, recognition cache, template).
 */
class NoteStore(private val dir: File) {
    init { dir.mkdirs() }

    private fun file(id: String) = File(dir, "$id.cink")

    fun list(): List<NoteSummary> =
        dir.listFiles { f -> f.extension == "cink" }.orEmpty().mapNotNull { f ->
            runCatching {
                ZipFile(f).use { z ->
                    val m = JSONObject(z.getInputStream(z.getEntry("meta.json")).bufferedReader().readText())
                    NoteSummary(m.getString("id"), m.optString("title"), m.optString("date"), m.optInt("pages", 1), m.optLong("updatedAt"))
                }
            }.getOrNull()
        }.sortedByDescending { it.updatedAt }

    fun load(id: String): Note = ZipFile(file(id)).use { z ->
        decode(JSONObject(z.getInputStream(z.getEntry("note.json")).bufferedReader().readText()))
    }

    /** Written to a temp file first, then renamed, so a crash never leaves a half-written note. */
    fun save(note: Note, displayTitle: String) {
        val tmp = File(dir, "${note.id}.cink.tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("meta.json"))
            zip.write(JSONObject()
                .put("id", note.id).put("title", displayTitle).put("date", note.header.date)
                .put("pages", note.pageCount).put("updatedAt", note.updatedAt).put("format", 1)
                .toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("note.json"))
            zip.write(encode(note).toString().toByteArray())
            zip.closeEntry()
        }
        if (!tmp.renameTo(file(note.id))) {
            tmp.copyTo(file(note.id), overwrite = true); tmp.delete()
        }
    }

    fun delete(id: String) { file(id).delete() }

    // ------------------------------------------------------------------ JSON

    private fun encode(n: Note): JSONObject {
        val strokes = JSONArray()
        for (s in n.strokes) {
            val t0 = s.points.firstOrNull()?.t ?: 0L
            val xs = JSONArray(); val ys = JSONArray(); val ts = JSONArray(); val ps = JSONArray()
            for (p in s.points) {
                // Page units are 0.1 mm; one decimal is plenty.
                xs.put((p.x * 10).roundToInt()); ys.put((p.y * 10).roundToInt())
                ts.put(p.t - t0); ps.put((p.pressure * 1000).roundToInt())
            }
            strokes.put(JSONObject()
                .put("id", s.id).put("page", s.page).put("color", s.color).put("width", s.width.toDouble())
                .put("tool", s.tool.name).put("drawing", s.isDrawing).put("t0", t0)
                .put("x", xs).put("y", ys).put("t", ts).put("p", ps))
        }
        val reco = JSONObject()
        for ((k, cs) in n.recognition) {
            reco.put(k, JSONArray().apply {
                cs.forEach { c -> put(JSONObject().put("text", c.text).apply { c.score?.let { put("score", it.toDouble()) } }) }
            })
        }
        val t = n.template
        return JSONObject()
            .put("format", 1)
            .put("id", n.id).put("createdAt", n.createdAt).put("updatedAt", n.updatedAt)
            .put("language", n.language).put("pageCount", n.pageCount)
            .put("header", JSONObject().put("title", n.header.title).put("course", n.header.course)
                .put("tags", JSONArray(n.header.tags)).put("date", n.header.date))
            .put("template", JSONObject().put("width", t.width.toDouble()).put("height", t.height.toDouble())
                .put("headerFraction", t.headerFraction.toDouble()).put("cueFraction", t.cueFraction.toDouble())
                .put("summaryFraction", t.summaryFraction.toDouble()).put("ruleSpacing", t.ruleSpacing.toDouble())
                .put("ruled", t.ruled).put("open", t.open))
            .put("corrections", JSONObject(n.corrections as Map<*, *>))
            .put("cueOverrides", JSONObject(n.cueOverrides as Map<*, *>))
            .put("recognition", reco)
            .put("strokes", strokes)
    }

    private fun decode(o: JSONObject): Note {
        val strokes = mutableListOf<InkStroke>()
        val arr = o.getJSONArray("strokes")
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            val t0 = s.optLong("t0")
            val xs = s.getJSONArray("x"); val ys = s.getJSONArray("y"); val ts = s.getJSONArray("t"); val ps = s.getJSONArray("p")
            val pts = (0 until xs.length()).map { j ->
                InkPoint(xs.getInt(j) / 10f, ys.getInt(j) / 10f, t0 + ts.getLong(j), ps.getInt(j) / 1000f)
            }
            strokes += InkStroke(
                id = s.getLong("id"), page = s.getInt("page"), points = pts,
                color = s.getInt("color"), width = s.getDouble("width").toFloat(),
                tool = runCatching { Tool.valueOf(s.getString("tool")) }.getOrDefault(Tool.PEN),
                isDrawing = s.optBoolean("drawing"),
            )
        }
        val h = o.optJSONObject("header") ?: JSONObject()
        val tags = h.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val tj = o.optJSONObject("template")
        val template = if (tj == null) PageTemplate() else PageTemplate(
            width = tj.optDouble("width", 2100.0).toFloat(), height = tj.optDouble("height", 2970.0).toFloat(),
            headerFraction = tj.optDouble("headerFraction", 0.08).toFloat(),
            cueFraction = tj.optDouble("cueFraction", 0.30).toFloat(),
            summaryFraction = tj.optDouble("summaryFraction", 0.18).toFloat(),
            ruleSpacing = tj.optDouble("ruleSpacing", 80.0).toFloat(),
            ruled = tj.optBoolean("ruled", true),
            open = tj.optBoolean("open", false),
        )
        val reco = mutableMapOf<String, List<Candidate>>()
        o.optJSONObject("recognition")?.let { r ->
            for (k in r.keys()) {
                val a = r.getJSONArray(k)
                reco[k] = (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    Candidate(c.getString("text"), if (c.has("score")) c.getDouble("score").toFloat() else null)
                }
            }
        }
        return Note(
            id = o.getString("id"),
            createdAt = o.getLong("createdAt"),
            updatedAt = o.optLong("updatedAt", o.getLong("createdAt")),
            language = o.optString("language", "es"),
            pageCount = o.optInt("pageCount", 1),
            strokes = strokes,
            header = HeaderFields(h.optString("title"), h.optString("course"), tags, h.optString("date")),
            corrections = o.optJSONObject("corrections").toStringMap(),
            cueOverrides = o.optJSONObject("cueOverrides").toStringMap(),
            recognition = reco,
            template = template,
        )
    }

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val m = mutableMapOf<String, String>()
        for (k in keys()) m[k] = getString(k)
        return m
    }
}
