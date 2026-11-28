package com.wagdytech.pdfeditor.pdf

/**
 * Maps coordinates between the displayed page space (rotated per the page's
 * /Rotate value, top-left origin, rendered bitmap pixels) and the PDF user
 * space (bottom-left origin, points).
 *
 * Display-space axes follow the bitmap produced by PdfRenderer, which already
 * has the page rotation applied: +x right, +y down.
 */
class PageTransform(
    private val pageWidth: Float,
    private val pageHeight: Float,
    private val bitmapWidth: Float,
    private val bitmapHeight: Float,
    private val rotation: Int,
    private val originX: Float = 0f,
    private val originY: Float = 0f
) {
    private val swap = rotation == 90 || rotation == 270
    private val k = (if (swap) pageHeight else pageWidth) / bitmapWidth

    init {
        require(rotation % 90 == 0) { "Unsupported rotation $rotation" }
    }

    val scale: Float get() = k

    /** Display point (bitmap px, top-left origin) to PDF user-space point. */
    fun toPdf(dx: Float, dy: Float): FloatArray = when (rotation) {
        90 -> floatArrayOf(dy * k + originX, dx * k + originY)
        180 -> floatArrayOf(originX + pageWidth - dx * k, originY + dy * k)
        270 -> floatArrayOf(originX + pageWidth - dy * k, originY + pageHeight - dx * k)
        else -> floatArrayOf(originX + dx * k, originY + pageHeight - dy * k)
    }

    /** PDF user-space point to display point (bitmap px, top-left origin). */
    fun toDisplay(x: Float, y: Float): FloatArray = when (rotation) {
        90 -> floatArrayOf(y / k, x / k)
        180 -> floatArrayOf((pageWidth - x) / k, y / k)
        270 -> floatArrayOf((pageWidth - y) / k, (pageHeight - x) / k)
        else -> floatArrayOf(x / k, (pageHeight - y) / k)
    }

    /**
     * Rotation (degrees CCW) to apply to overlay content in user space so it
     * appears upright in display space.
     */
    val contentRotation: Int get() = rotation

    fun lengthToPdf(px: Float): Float = px * k
}
