package com.wagdytech.pdfeditor.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import com.wagdytech.pdfeditor.fonts.FontRepository
import kotlin.math.abs

/**
 * A single editable PDF page: renders the page bitmap, draws the overlay
 * items for the page, and routes touch input according to the active tool.
 * Coordinates used by [TextItem]/[StrokeItem]/[ImageStamp] are page-bitmap
 * pixels (top-left origin), independent of on-screen zoom and pan.
 */
class PdfPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Callback {
        fun onPageToolEvent(view: PdfPageView, action: PageToolAction, x: Float, y: Float)
        fun onSelectionChanged(view: PdfPageView, selectedId: Long?)
    }

    enum class PageToolAction { TEXT_REQUESTED, IMAGE_REQUESTED, ITEM_TAPPED }

    var callback: Callback? = null
    var pageIndex: Int = 0

    var tool: Tool = Tool.SELECT
        set(value) {
            field = value
            selectedId = null
            callback?.onSelectionChanged(this, null)
            invalidate()
        }

    var edits: PageEdits? = null
        set(value) {
            field = value
            selectedId = null
            invalidate()
        }

    var baseBitmap: Bitmap? = null
        set(value) {
            field = value
            resetMatrix()
            invalidate()
        }

    var currentFont: FontInfo? = null
    var currentSizePx: Float = 48f
    var currentColor: Int = Color.BLACK
    var currentStrokeWidthPx: Float = 6f

    var selectedId: Long? = null
        private set

    private var drawColor: Int = Color.BLACK
    private var drawWidth: Float = 6f
    private var highlightMode = false
    private var activeStroke: MutableList<PointF>? = null

    private val matrix = Matrix()
    private val inverse = Matrix()
    private var matrixDirty = true

    private val pagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isAntiAlias = true
    }
    private val selectionPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.rgb(11, 87, 208)
        isAntiAlias = true
    }
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val base = baseBitmap ?: return true
                val cx = detector.focusX
                val cy = detector.focusY
                matrix.postScale(detector.scaleFactor, detector.scaleFactor, cx, cy)
                clampMatrix(base)
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val page = toPage(e.x, e.y) ?: return true
                handleTap(page.x, page.y)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                val base = baseBitmap ?: return true
                val draggingItem = activeDragId != null
                if (!draggingItem) {
                    matrix.postTranslate(-distanceX, -distanceY)
                    clampMatrix(base)
                    invalidate()
                }
                return true
            }
        }
    )

    private var activeDragId: Long? = null
    private var dragStart: PointF? = null
    private var dragItemStart: PointF? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> activeDragId = null
            MotionEvent.ACTION_DOWN -> {
                if (tool == Tool.SELECT) {
                    val page = toPage(event.x, event.y)
                    if (page != null) {
                        selectedId?.let { id ->
                            val anchor = anchorOf(id)
                            if (anchor != null) {
                                activeDragId = id
                                dragStart = page
                                dragItemStart = anchor
                            }
                        }
                    }
                } else if (tool == Tool.DRAW || tool == Tool.HIGHLIGHT || tool == Tool.WHITEOUT) {
                    val page = toPage(event.x, event.y)
                    if (page != null) {
                        activeStroke = mutableListOf(page)
                        when (tool) {
                            Tool.HIGHLIGHT -> {
                                drawColor = withAlpha(currentColor, 0x66)
                                drawWidth = currentStrokeWidthPx * 4f
                                highlightMode = true
                            }
                            Tool.WHITEOUT -> {
                                drawColor = Color.WHITE
                                drawWidth = currentStrokeWidthPx * 6f
                                highlightMode = false
                            }
                            else -> {
                                drawColor = currentColor
                                drawWidth = currentStrokeWidthPx
                                highlightMode = false
                            }
                        }
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val stroke = activeStroke
                if (stroke != null) {
                    val page = toPage(event.x, event.y)
                    if (page != null) {
                        stroke.add(page)
                        invalidate()
                    }
                } else if (activeDragId != null && event.pointerCount == 1) {
                    val page = toPage(event.x, event.y)
                    val start = dragStart
                    val itemStart = dragItemStart
                    if (page != null && start != null && itemStart != null) {
                        moveTo(activeDragId!!, itemStart.x + page.x - start.x, itemStart.y + page.y - start.y)
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val stroke = activeStroke
                if (stroke != null && stroke.size > 1) {
                    edits?.strokes?.add(
                        StrokeItem(
                            id = nextPageId(),
                            points = stroke.toList(),
                            color = drawColor,
                            widthPx = drawWidth,
                            highlighter = highlightMode
                        )
                    )
                    callback?.onPageToolEvent(this, PageToolAction.ITEM_TAPPED, 0f, 0f)
                }
                activeStroke = null
                activeDragId = null
                dragStart = null
                dragItemStart = null
                invalidate()
            }
        }
        return true
    }

    private fun handleTap(x: Float, y: Float) {
        val e = edits ?: return
        when (tool) {
            Tool.TEXT -> callback?.onPageToolEvent(this, PageToolAction.TEXT_REQUESTED, x, y)
            Tool.IMAGE -> callback?.onPageToolEvent(this, PageToolAction.IMAGE_REQUESTED, x, y)
            Tool.SELECT -> {
                val hit = hitTest(x, y)
                selectedId = hit
                callback?.onSelectionChanged(this, hit)
                invalidate()
            }
            else -> Unit
        }
    }

    fun select(id: Long?) {
        selectedId = id
        invalidate()
    }

    fun itemIdAt(x: Float, y: Float): Long? = hitTest(x, y)

    var idProvider: (() -> Long)? = null

    private fun nextPageId(): Long = idProvider?.invoke() ?: System.nanoTime()

    private fun anchorOf(id: Long): PointF? {
        val e = edits ?: return null
        e.textItems.firstOrNull { it.id == id }?.let { return PointF(it.x, it.y) }
        e.images.firstOrNull { it.id == id }?.let { return PointF(it.x, it.y) }
        e.strokes.firstOrNull { it.id == id }?.let { s ->
            val first = s.points.firstOrNull() ?: return null
            return PointF(first.x, first.y)
        }
        return null
    }

    private fun moveTo(id: Long, x: Float, y: Float) {
        val e = edits ?: return
        e.textItems.firstOrNull { it.id == id }?.let { item ->
            val index = e.textItems.indexOf(item)
            e.textItems[index] = item.copy(x = x, y = y)
            return
        }
        e.images.firstOrNull { it.id == id }?.let { item ->
            val index = e.images.indexOf(item)
            e.images[index] = item.copy(x = x, y = y)
            return
        }
        e.strokes.firstOrNull { it.id == id }?.let { s ->
            val index = e.strokes.indexOf(s)
            val first = s.points.firstOrNull() ?: return
            val dx = x - first.x
            val dy = y - first.y
            val moved = s.points.map { PointF(it.x + dx, it.y + dy) }
            e.strokes[index] = s.copy(points = moved)
        }
    }

    fun boundsOf(id: Long): RectF? {
        val e = edits ?: return null
        e.textItems.firstOrNull { it.id == id }?.let { return textBounds(it) }
        e.images.firstOrNull { it.id == id }?.let { img ->
            return RectF(
                img.x - img.widthPx / 2f, img.y - img.heightPx / 2f,
                img.x + img.widthPx / 2f, img.y + img.heightPx / 2f
            )
        }
        e.strokes.firstOrNull { it.id == id }?.let { s ->
            val rect = RectF()
            s.points.forEachIndexed { i, p ->
                if (i == 0) rect.set(p.x, p.y, p.x, p.y) else rect.union(p.x, p.y)
            }
            val pad = s.widthPx / 2f + 4f
            rect.inset(-pad, -pad)
            return rect
        }
        return null
    }

    private fun textBounds(item: TextItem): RectF {
        val paint = textPaintFor(item)
        val lines = item.lines
        val lh = item.sizePx * 1.25f
        var maxWidth = 0f
        for (line in lines) maxWidth = maxOf(maxWidth, paint.measureText(line))
        val width = maxWidth + item.sizePx * 0.2f
        val height = lh * lines.size
        return RectF(item.x - width / 2f, item.y - height / 2f, item.x + width / 2f, item.y + height / 2f)
    }

    private fun textPaintFor(item: TextItem): TextPaint {
        val font = item.font
        val tf = FontRepository.typeface(context, font)
        val style = if (font.source == FontInfo.Source.SYSTEM &&
            font.name.contains("Bold", true)
        ) Typeface.BOLD else Typeface.NORMAL
        return TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = item.sizePx
            color = item.color
            isFakeBoldText = item.stamp.not() && style == Typeface.BOLD
        }
    }

    private fun hitTest(x: Float, y: Float): Long? {
        val e = edits ?: return null
        for (i in e.textItems.indices.reversed()) {
            val rect = textBounds(e.textItems[i])
            if (rect.contains(x, y)) return e.textItems[i].id
        }
        for (i in e.images.indices.reversed()) {
            val img = e.images[i]
            if (RectF(
                    img.x - img.widthPx / 2f, img.y - img.heightPx / 2f,
                    img.x + img.widthPx / 2f, img.y + img.heightPx / 2f
                ).contains(x, y)
            ) return img.id
        }
        for (i in e.strokes.indices.reversed()) {
            val s = e.strokes[i]
            val pad = (s.widthPx / 2f + 12f).coerceAtLeast(20f)
            for (j in 1 until s.points.size) {
                if (segmentDistance(x, y, s.points[j - 1], s.points[j]) <= pad) return s.id
            }
            if (s.points.size == 1) {
                val p = s.points[0]
                if (abs(p.x - x) <= pad && abs(p.y - y) <= pad) return s.id
            }
        }
        return null
    }

    private fun segmentDistance(
        px: Float, py: Float, a: PointF, b: PointF
    ): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq == 0f) 0f
        else (((px - a.x) * dx + (py - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        val cx = a.x + t * dx
        val cy = a.y + t * dy
        val ddx = px - cx
        val ddy = py - cy
        return kotlin.math.sqrt(ddx * ddx + ddy * ddy)
    }

    private fun toPage(viewX: Float, viewY: Float): PointF? {
        val base = baseBitmap ?: return null
        ensureInverse()
        val pts = floatArrayOf(viewX, viewY)
        inverse.mapPoints(pts)
        if (pts[0] < -base.width * 0.25f || pts[0] > base.width * 1.25f) return null
        if (pts[1] < -base.height * 0.25f || pts[1] > base.height * 1.25f) return null
        return PointF(pts[0], pts[1])
    }

    private fun ensureInverse() {
        if (matrixDirty) {
            matrix.invert(inverse)
            matrixDirty = false
        }
    }

    private fun invalidateMatrix() {
        matrixDirty = true
        invalidate()
    }

    private fun resetMatrix() {
        matrix.reset()
        matrixDirty = true
        post { fitWidth() }
    }

    fun fitWidth() {
        val base = baseBitmap ?: return
        if (width == 0 || height == 0) return
        val scale = width.toFloat() / base.width
        matrix.reset()
        matrix.setScale(scale, scale)
        val dy = (height - base.height * scale) / 2f
        matrix.postTranslate(0f, dy.coerceAtLeast(0f))
        matrixDirty = true
        invalidate()
    }

    private fun clampMatrix(base: Bitmap) {
        val scale = matrixScale()
        val minScale = (width.toFloat() / base.width).coerceAtLeast(0.2f)
        val maxScale = 8f
        if (scale < minScale || scale > maxScale) {
            val f = (scale.coerceIn(minScale, maxScale) / scale)
            val cx = width / 2f
            val cy = height / 2f
            matrix.postScale(f, f, cx, cy)
        }
        matrixDirty = true
    }

    private fun matrixScale(): Float {
        val v = FloatArray(9)
        matrix.getValues(v)
        return v[Matrix.MSCALE_X]
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitWidth()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val base = baseBitmap ?: return
        val e = edits ?: return
        canvas.save()
        canvas.concat(matrix)

        canvas.drawBitmap(base, 0f, 0f, pagePaint)

        for (s in e.strokes) {
            strokePaint.color = s.color
            strokePaint.strokeWidth = s.widthPx
            strokePaint.style = Paint.Style.STROKE
            val path = Path()
            s.points.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            canvas.drawPath(path, strokePaint)
        }

        for (img in e.images) {
            val dst = RectF(
                img.x - img.widthPx / 2f, img.y - img.heightPx / 2f,
                img.x + img.widthPx / 2f, img.y + img.heightPx / 2f
            )
            canvas.drawBitmap(img.bitmap, null, dst, pagePaint)
        }

        for (item in e.textItems) drawTextItem(canvas, item)

        selectedId?.let { id ->
            boundsOf(id)?.let { rect ->
                val pad = 6f
                selectionPaint.strokeWidth = 2f / matrixScale()
                canvas.drawRect(
                    rect.left - pad, rect.top - pad,
                    rect.right + pad, rect.bottom + pad,
                    selectionPaint
                )
            }
        }

        activeStroke?.let { stroke ->
            strokePaint.color = drawColor
            strokePaint.strokeWidth = drawWidth
            val path = Path()
            stroke.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            canvas.drawPath(path, strokePaint)
        }

        canvas.restore()
    }

    private fun drawTextItem(canvas: Canvas, item: TextItem) {
        val rect = textBounds(item)
        val paint = textPaintFor(item)
        val lh = item.sizePx * 1.25f
        var baseline = rect.top + item.sizePx
        for (line in item.lines) {
            val w = paint.measureText(line)
            canvas.drawText(line, rect.left + (rect.width() - w) / 2f, baseline, paint)
            baseline += lh
        }
    }


    companion object {
        fun withAlpha(color: Int, alpha: Int): Int =
            (alpha shl 24) or (color and 0x00FFFFFF)
    }
}
