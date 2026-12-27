package app.cornellink.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import app.cornellink.core.InkPoint
import app.cornellink.core.InkStroke
import app.cornellink.core.NoteEditor
import app.cornellink.core.PageTemplate
import app.cornellink.core.Rect
import app.cornellink.core.Tool
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The handwriting surface. A plain Android View so stylus events arrive
 * unbuffered and with history, pressure, tool type and button state.
 *
 * Pen: writes (or erases/lassos with its buttons). Fingers: pan and pinch-zoom.
 * With palm rejection off, a single finger writes too.
 */
@SuppressLint("ViewConstructor")
class InkCanvasView(context: Context) : View(context) {

    enum class Mode { PEN, HIGHLIGHTER, ERASER, LASSO }

    // ------------------------------------------------------------ public state

    var editor: NoteEditor? = null
        set(v) {
            if (field === v) return
            field?.removeListener(listener)
            field = v
            v?.addListener(listener)
            clearSelection(); invalidateCache()
        }

    var page = 0
        set(v) { if (field != v) { field = v; clearSelection(); invalidateCache() } }

    var mode = Mode.PEN
        set(v) { if (field != v) { field = v; if (v != Mode.LASSO) clearSelection(); invalidate() } }

    var penColor: Int = 0xFF1B1B1F.toInt()
    /** Base pen width in page units (0.1 mm). */
    var penWidth = 4f
    var highlighterColor: Int = 0xFFFFD54F.toInt()
    var palmRejection = true
    var penButtons = true

    var onSelectionChanged: ((Set<Long>) -> Unit)? = null

    var selection: Set<Long> = emptySet()
        private set

    private val template: PageTemplate get() = editor?.note?.template ?: PageTemplate()

    private val listener: () -> Unit = {
        // Drop selected ids that no longer exist (after undo, delete…).
        val ids = editor?.note?.strokes?.map { it.id }?.toSet().orEmpty()
        if (selection.any { it !in ids }) setSelection(selection.filter { it in ids }.toSet())
        // Undo can shorten an open page.
        if (width > 0) { fillScreen(); clamp() }
        invalidateCache()
    }

    // ------------------------------------------------------------- transform

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var fitted = false
    /** An open page runs edge to edge; an A4 page sits on a dark desk. */
    private val margin get() = if (template.open) 0f else 24f * resources.displayMetrics.density

    private fun toPageX(sx: Float) = (sx - offX) / scale
    private fun toPageY(sy: Float) = (sy - offY) / scale

    fun fitWidth() {
        if (width == 0) return
        scale = (width - 2 * margin) / template.width
        offX = margin; offY = margin
        fitted = true; fillScreen(); clamp(); invalidateCache()
    }

    /** Open pages: never shorter than the screen at full width. Posted, because it edits the note. */
    private fun fillScreen() {
        val t = template
        if (!t.open || width == 0 || t.height * width / t.width >= height - 1f) return
        post { if (width > 0) editor?.fillHeight(height * template.width / width) }
    }

    fun goToTop() { offY = margin; clamp(); invalidateCache() }

    fun goToSummary() { offY = height - template.height * scale - margin; clamp(); invalidateCache() }

    fun fitPage() {
        if (width == 0) return
        scale = min((width - 2 * margin) / template.width, (height - 2 * margin) / template.height)
        offX = (width - template.width * scale) / 2f; offY = margin
        fitted = true; clamp(); invalidateCache()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        when {
            !fitted -> fitWidth()
            template.open && w != oldw && oldw > 0 -> {
                // Rotated: keep the page edge to edge and the same line at the top.
                val k = w.toFloat() / oldw
                scale *= k; offX *= k; offY *= k
                fillScreen(); clamp(); invalidateCache()
            }
            else -> { fillScreen(); clamp(); invalidateCache() }
        }
    }

    private fun clamp() {
        val pw = template.width * scale
        val ph = template.height * scale
        offX = if (pw + 2 * margin <= width) (width - pw) / 2f else offX.coerceIn(width - pw - margin, margin)
        offY = if (ph + 2 * margin <= height) offY.coerceIn(margin, height - ph - margin) else offY.coerceIn(height - ph - margin, margin)
    }

    // ------------------------------------------------------------------ touch

    private var drawingPointer = -1
    private var activeMode = Mode.PEN
    private val active = ArrayList<InkPoint>()
    private var gesturing = false
    private var lastFx = 0f
    private var lastFy = 0f

    // Eraser
    private val pendingErase = HashSet<Long>()
    private var eraserX = -1f
    private var eraserY = -1f

    // Lasso
    private val lasso = ArrayList<InkPoint>()
    private var moving = false
    private var moveStartX = 0f
    private var moveStartY = 0f
    private var moveDx = 0f
    private var moveDy = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val fit = (width - 2 * margin) / template.width
            val newScale = (scale * d.scaleFactor).coerceIn(if (template.open) fit else fit * 0.5f, fit * 6f)
            val k = newScale / scale
            offX = d.focusX - (d.focusX - offX) * k
            offY = d.focusY - (d.focusY - offY) * k
            scale = newScale
            clamp(); invalidate()
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (drawingPointer != -1) return handleInk(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val tool = e.getToolType(0)
            val isPen = tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
            if (isPen || (!palmRejection && tool == MotionEvent.TOOL_TYPE_FINGER)) return handleInk(e)
        }
        return handleGesture(e)
    }

    private fun effectiveMode(e: MotionEvent): Mode {
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) return Mode.ERASER
        if (penButtons) {
            if ((e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) return Mode.ERASER
            if ((e.buttonState and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) return Mode.LASSO
        }
        return mode
    }

    private fun handleInk(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drawingPointer = e.getPointerId(0)
                requestUnbufferedDispatch(e)
                parent?.requestDisallowInterceptTouchEvent(true)
                activeMode = effectiveMode(e)
                begin(e.x, e.y, e.eventTime, e.pressure)
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(drawingPointer)
                if (i < 0) return true
                for (h in 0 until e.historySize) {
                    extend(e.getHistoricalX(i, h), e.getHistoricalY(i, h), e.getHistoricalEventTime(h), e.getHistoricalPressure(i, h))
                }
                extend(e.getX(i), e.getY(i), e.eventTime, e.getPressure(i))
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == drawingPointer) { finish(); drawingPointer = -1 }
            }
            MotionEvent.ACTION_UP -> {
                // FLAG_CANCELED: the system decided this was a palm.
                if ((e.flags and MotionEvent.FLAG_CANCELED) != 0) cancelInk() else finish()
                drawingPointer = -1
            }
            MotionEvent.ACTION_CANCEL -> { cancelInk(); drawingPointer = -1 }
        }
        return true
    }

    private fun begin(sx: Float, sy: Float, t: Long, p: Float) {
        val x = toPageX(sx); val y = toPageY(sy)
        active.clear(); lasso.clear(); pendingErase.clear()
        when (activeMode) {
            Mode.PEN, Mode.HIGHLIGHTER -> active += InkPoint(x, y, t, p)
            Mode.ERASER -> { eraserX = sx; eraserY = sy; eraseAt(x, y) }
            Mode.LASSO -> {
                val b = selectionBounds()
                if (b != null && b.inflate(20f).contains(x, y)) {
                    moving = true; moveStartX = x; moveStartY = y; moveDx = 0f; moveDy = 0f
                } else {
                    setSelection(emptySet()); lasso += InkPoint(x, y, t)
                }
            }
        }
        invalidate()
    }

    private fun extend(sx: Float, sy: Float, t: Long, p: Float) {
        val x = toPageX(sx); val y = toPageY(sy)
        when (activeMode) {
            Mode.PEN, Mode.HIGHLIGHTER -> {
                val last = active.lastOrNull()
                if (last == null || hypot(x - last.x, y - last.y) >= 0.8f) active += InkPoint(x, y, t, p)
            }
            Mode.ERASER -> { eraserX = sx; eraserY = sy; eraseAt(x, y) }
            Mode.LASSO -> if (moving) { moveDx = x - moveStartX; moveDy = y - moveStartY } else lasso += InkPoint(x, y, t)
        }
    }

    private fun finish() {
        val ed = editor
        when (activeMode) {
            Mode.PEN, Mode.HIGHLIGHTER -> if (ed != null && active.isNotEmpty()) {
                val hl = activeMode == Mode.HIGHLIGHTER
                ed.addStroke(InkStroke(
                    id = ed.nextStrokeId(), page = page, points = ArrayList(active),
                    color = if (hl) highlighterColor else penColor,
                    width = if (hl) HIGHLIGHTER_WIDTH else penWidth,
                    tool = if (hl) Tool.HIGHLIGHTER else Tool.PEN,
                ))
            }
            Mode.ERASER -> { ed?.removeStrokes(HashSet(pendingErase)); eraserX = -1f }
            Mode.LASSO -> if (moving) {
                ed?.moveStrokes(selection, moveDx, moveDy)
                moving = false; moveDx = 0f; moveDy = 0f
            } else {
                setSelection(selectInLasso())
            }
        }
        active.clear(); lasso.clear(); pendingErase.clear()
        invalidateCache()
    }

    private fun cancelInk() {
        active.clear(); lasso.clear(); pendingErase.clear()
        moving = false; moveDx = 0f; moveDy = 0f; eraserX = -1f
        invalidateCache()
    }

    private fun eraseAt(x: Float, y: Float) {
        val radius = 14f * resources.displayMetrics.density / scale
        for (s in strokesOnPage()) {
            if (s.id in pendingErase || !s.bounds.inflate(radius + s.width).contains(x, y)) continue
            if (s.points.any { hypot(it.x - x, it.y - y) <= radius + s.width / 2 }) pendingErase += s.id
        }
    }

    private fun selectInLasso(): Set<Long> {
        if (lasso.size < 3) return emptySet()
        return strokesOnPage().filter { s ->
            val inside = s.points.count { pointInPolygon(it.x, it.y, lasso) }
            inside >= max(1, (s.points.size * 0.6f).toInt())
        }.map { it.id }.toSet()
    }

    private fun pointInPolygon(x: Float, y: Float, poly: List<InkPoint>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.y > y) != (b.y > y) && x < (b.x - a.x) * (y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }

    private fun handleGesture(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { gesturing = true; focal(e, -1); }
            MotionEvent.ACTION_POINTER_DOWN -> focal(e, -1)
            MotionEvent.ACTION_POINTER_UP -> focal(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> {
                val fx = lastFx; val fy = lastFy
                focal(e, -1)
                offX += lastFx - fx; offY += lastFy - fy
                clamp(); invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { gesturing = false; clamp(); invalidateCache() }
        }
        return true
    }

    /** Average position of the fingers still down (excluding [skip]). */
    private fun focal(e: MotionEvent, skip: Int) {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in 0 until e.pointerCount) {
            if (i == skip) continue
            sx += e.getX(i); sy += e.getY(i); n++
        }
        if (n > 0) { lastFx = sx / n; lastFy = sy / n }
    }

    // -------------------------------------------------------------- selection

    private fun setSelection(ids: Set<Long>) {
        if (ids == selection) return
        selection = ids
        onSelectionChanged?.invoke(ids)
        invalidate()
    }

    fun clearSelection() = setSelection(emptySet())

    fun deleteSelection() {
        val ids = selection
        clearSelection()
        editor?.removeStrokes(ids)
    }

    fun markSelectionAsDrawing(drawing: Boolean) { editor?.setDrawing(selection, drawing) }

    fun selectionIsDrawing(): Boolean {
        val ids = selection
        return ids.isNotEmpty() && strokesOnPage().filter { it.id in ids }.all { it.isDrawing }
    }

    private fun selectionBounds(): Rect? {
        if (selection.isEmpty()) return null
        val strokes = strokesOnPage().filter { it.id in selection }
        if (strokes.isEmpty()) return null
        return Rect.unionOf(strokes.map { it.bounds })
    }

    private fun strokesOnPage(): List<InkStroke> = editor?.strokesOnPage(page).orEmpty()

    // ---------------------------------------------------------------- drawing

    private var cache: Bitmap? = null
    private var cacheValid = false

    private fun invalidateCache() { cacheValid = false; invalidate() }

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9AA0A6.toInt(); textSize = 26f }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF4F7CC4.toInt(); strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(if (template.open) Color.WHITE else BACKGROUND)
        val direct = gesturing || moving || pendingErase.isNotEmpty()
        if (direct) {
            drawPage(canvas)
        } else {
            if (!cacheValid || cache?.width != width || cache?.height != height) rebuildCache()
            cache?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        }
        drawOverlay(canvas)
    }

    private fun rebuildCache() {
        if (width <= 0 || height <= 0) return
        val bmp = cache?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { cache?.recycle(); cache = it }
        bmp.eraseColor(if (template.open) Color.WHITE else BACKGROUND)
        drawPage(Canvas(bmp))
        cacheValid = true
    }

    private fun drawPage(canvas: Canvas) {
        val t = template
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        // Only what is on screen: open pages can get long.
        val top = -offY / scale
        val bottom = (height - offY) / scale

        // Paper
        fillPaint.color = Color.WHITE
        canvas.drawRect(0f, 0f, t.width, t.height, fillPaint)

        // Rules
        if (t.ruled) {
            linePaint.color = 0xFFD6E4F5.toInt(); linePaint.strokeWidth = 1.2f / scale
            var y = t.headerBottom + t.ruleSpacing
            while (y < t.summaryTop - 1f) { if (y in top..bottom) canvas.drawLine(0f, y, t.width, y, linePaint); y += t.ruleSpacing }
            y = t.summaryTop + t.ruleSpacing
            while (y < t.height - 1f) { canvas.drawLine(0f, y, t.width, y, linePaint); y += t.ruleSpacing }
        }

        // Region dividers
        linePaint.color = 0xFF8A94A6.toInt(); linePaint.strokeWidth = 2.5f / scale
        canvas.drawLine(0f, t.headerBottom, t.width, t.headerBottom, linePaint)
        canvas.drawLine(t.cueRight, t.headerBottom, t.cueRight, t.summaryTop, linePaint)
        canvas.drawLine(0f, t.summaryTop, t.width, t.summaryTop, linePaint)
        canvas.drawText("Title · date · tags", 16f, 34f, labelPaint)
        canvas.drawText("Cues", 16f, t.headerBottom + 32f, labelPaint)
        canvas.drawText("Notes", t.cueRight + 16f, t.headerBottom + 32f, labelPaint)
        canvas.drawText("Summary", 16f, t.summaryTop + 32f, labelPaint)
        if (!t.open) canvas.drawText("${page + 1}", t.width - 60f, t.height - 20f, labelPaint)

        // Ink: highlighter underneath, pen on top.
        val strokes = strokesOnPage().filter {
            it.id !in pendingErase &&
                ((moving && it.id in selection) || (it.bounds.bottom + it.width >= top && it.bounds.top - it.width <= bottom))
        }
        for (s in strokes) if (s.tool == Tool.HIGHLIGHTER) drawStroke(canvas, s, movedBy(s))
        for (s in strokes) if (s.tool == Tool.PEN) drawStroke(canvas, s, movedBy(s))

        canvas.restore()
    }

    private fun movedBy(s: InkStroke): Pair<Float, Float>? =
        if (moving && s.id in selection) moveDx to moveDy else null

    private fun drawStroke(canvas: Canvas, s: InkStroke, offset: Pair<Float, Float>?) {
        val dx = offset?.first ?: 0f; val dy = offset?.second ?: 0f
        drawPoints(canvas, s.points, s.color, s.width, s.tool, dx, dy)
        if (s.isDrawing) {
            // Figures get a faint dashed outline so you can see what will export as SVG.
            val b = s.bounds.offset(dx, dy).inflate(10f)
            dashPaint.strokeWidth = 1.5f / scale
            canvas.drawRect(b.left, b.top, b.right, b.bottom, dashPaint)
        }
    }

    private fun drawPoints(canvas: Canvas, pts: List<InkPoint>, color: Int, width: Float, tool: Tool, dx: Float = 0f, dy: Float = 0f) {
        if (pts.isEmpty()) return
        if (tool == Tool.HIGHLIGHTER) {
            inkPaint.color = (color and 0x00FFFFFF) or (0x66 shl 24)
            inkPaint.strokeWidth = width
            path.reset(); path.moveTo(pts[0].x + dx, pts[0].y + dy)
            for (i in 1 until pts.size) path.lineTo(pts[i].x + dx, pts[i].y + dy)
            if (pts.size == 1) path.lineTo(pts[0].x + dx + 0.1f, pts[0].y + dy)
            canvas.drawPath(path, inkPaint)
            return
        }
        inkPaint.color = color
        if (pts.size == 1) {
            fillPaint.color = color
            canvas.drawCircle(pts[0].x + dx, pts[0].y + dy, width * 0.5f, fillPaint)
            return
        }
        // Pressure-varying width, segment by segment.
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            inkPaint.strokeWidth = width * (0.55f + 0.45f * ((a.pressure + b.pressure) / 2f).coerceIn(0f, 1f))
            canvas.drawLine(a.x + dx, a.y + dy, b.x + dx, b.y + dy, inkPaint)
        }
    }

    private fun drawOverlay(canvas: Canvas) {
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)
        if (active.isNotEmpty()) {
            val hl = activeMode == Mode.HIGHLIGHTER
            drawPoints(canvas, active, if (hl) highlighterColor else penColor, if (hl) HIGHLIGHTER_WIDTH else penWidth,
                if (hl) Tool.HIGHLIGHTER else Tool.PEN)
        }
        if (lasso.size > 1) {
            path.reset(); path.moveTo(lasso[0].x, lasso[0].y)
            for (i in 1 until lasso.size) path.lineTo(lasso[i].x, lasso[i].y)
            dashPaint.strokeWidth = 2f / scale
            canvas.drawPath(path, dashPaint)
        }
        selectionBounds()?.let { b ->
            val m = b.offset(moveDx, moveDy).inflate(12f)
            dashPaint.strokeWidth = 2f / scale
            canvas.drawRect(m.left, m.top, m.right, m.bottom, dashPaint)
        }
        canvas.restore()
        if (eraserX >= 0f) {
            linePaint.color = 0xFF8A94A6.toInt(); linePaint.strokeWidth = 2f
            canvas.drawCircle(eraserX, eraserY, 14f * resources.displayMetrics.density, linePaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        editor?.removeListener(listener)
        cache?.recycle(); cache = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        editor?.let { it.removeListener(listener); it.addListener(listener) }
    }

    companion object {
        private const val BACKGROUND = 0xFF2B2D31.toInt()
        const val HIGHLIGHTER_WIDTH = 36f
    }
}
