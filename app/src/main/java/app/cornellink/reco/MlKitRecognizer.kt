package app.cornellink.reco

import app.cornellink.core.Candidate
import app.cornellink.core.InkStroke
import app.cornellink.core.Rect
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device handwriting recognition with ML Kit. Nothing leaves the tablet after the model download. */
class MlKitRecognizer {
    private val manager = RemoteModelManager.getInstance()
    private val clients = HashMap<String, DigitalInkRecognizer>()

    private fun model(lang: String): DigitalInkRecognitionModel {
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(lang)
            ?: error("No handwriting model for '$lang'")
        return DigitalInkRecognitionModel.builder(id).build()
    }

    suspend fun isDownloaded(lang: String): Boolean = manager.isModelDownloaded(model(lang)).await() == true

    suspend fun download(lang: String) {
        manager.download(model(lang), DownloadConditions.Builder().build()).await()
    }

    /**
     * Recognises one line. [area] is the line's box (same units as the ink);
     * [preContext] is the text written just before, which helps the language model.
     */
    suspend fun recognize(lang: String, strokes: List<InkStroke>, preContext: String, area: Rect): List<Candidate> {
        val client = clients.getOrPut(lang) {
            DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model(lang)).build())
        }
        val ink = Ink.builder()
        for (s in strokes.filter { it.points.isNotEmpty() }.sortedBy { it.points.first().t }) {
            val sb = Ink.Stroke.builder()
            for (p in s.points) sb.addPoint(Ink.Point.create(p.x, p.y, p.t))
            ink.addStroke(sb.build())
        }
        val context = RecognitionContext.builder()
            .setPreContext(preContext.takeLast(20))
            .setWritingArea(WritingArea(area.width.coerceAtLeast(1f), area.height.coerceAtLeast(1f)))
            .build()
        val result = client.recognize(ink.build(), context).await()
        return result.candidates.take(3).map { Candidate(it.text, it.score) }
    }

    fun close() {
        clients.values.forEach { runCatching { it.close() } }
        clients.clear()
    }
}

/** Minimal Task → coroutine bridge (avoids an extra dependency). */
suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
