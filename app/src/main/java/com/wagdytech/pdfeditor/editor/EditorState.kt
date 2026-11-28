package com.wagdytech.pdfeditor.editor

import android.graphics.Bitmap
import android.graphics.PointF

enum class Tool { SELECT, TEXT, DRAW, HIGHLIGHT, WHITEOUT, IMAGE }

data class FontInfo(
    val name: String,
    val path: String?,
    val source: Source
) {
    enum class Source { BUNDLED, SYSTEM, IMPORTED }
}

data class TextItem(
    val id: Long,
    val lines: List<String>,
    val font: FontInfo,
    val sizePx: Float,
    val color: Int,
    val x: Float,
    val y: Float,
    val stamp: Boolean
)

data class StrokeItem(
    val id: Long,
    val points: List<PointF>,
    val color: Int,
    val widthPx: Float,
    val highlighter: Boolean
)

data class ImageStamp(
    val id: Long,
    val bitmap: Bitmap,
    val x: Float,
    val y: Float,
    val widthPx: Float,
    val heightPx: Float
)

class PageEdits {
    val textItems = mutableListOf<TextItem>()
    val strokes = mutableListOf<StrokeItem>()
    val images = mutableListOf<ImageStamp>()
    var rotationDelta = 0
    var deleted = false

    fun removeById(id: Long): Boolean {
        if (textItems.removeIf { it.id == id }) return true
        if (strokes.removeIf { it.id == id }) return true
        return images.removeIf { it.id == id }
    }

    fun rotate(deltaDegrees: Int, bitmapWidth: Float, bitmapHeight: Float) {
        rotationDelta = ((rotationDelta + deltaDegrees) % 360 + 360) % 360
        val steps = ((deltaDegrees % 360) + 360) % 360 / 90
        repeat(steps) {
            textItems.replaceAll { it.copy(x = bitmapHeight - it.y, y = it.x) }
            images.replaceAll {
                it.copy(x = bitmapHeight - it.y, y = it.x)
            }
            strokes.replaceAll { s ->
                s.copy(points = s.points.map { p -> PointF(bitmapHeight - p.y, p.x) })
            }
        }
    }
}

class EditorState(val pageCount: Int) {
    val pages = Array(pageCount) { PageEdits() }
    val order = mutableListOf<Int>().apply { for (i in 0 until pageCount) add(i) }
    val displayWidths = mutableMapOf<Int, Int>()

    private var nextId = 1L
    fun newId(): Long = nextId++

    fun editsFor(originalIndex: Int): PageEdits = pages[originalIndex]
}
