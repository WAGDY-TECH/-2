package com.wagdytech.pdfeditor.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.wagdytech.pdfeditor.editor.EditorState
import com.wagdytech.pdfeditor.editor.ImageStamp
import com.wagdytech.pdfeditor.editor.StrokeItem
import com.wagdytech.pdfeditor.editor.TextItem
import com.wagdytech.pdfeditor.fonts.FontRepository
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * Writes the edited document: copies pages in the chosen order (skipping
 * deleted ones), applies rotations, then renders every overlay item into the
 * page content stream so the original PDF content stays vector and
 * selectable.
 *
 * Arabic text is reshaped to presentation forms and reordered visually
 * before embedding; when [TextItem.stamp] is set the text is rendered by the
 * platform shaper instead and embedded as a high-resolution transparent image
 * (works with any font, guaranteed correct joining and bidi).
 */
object PdfExporter {

    fun export(
        context: Context,
        source: Uri,
        state: EditorState,
        output: File,
        bitmapWidths: Map<Int, Int>
    ): Boolean {
        val input = context.contentResolver.openInputStream(source) ?: return false
        input.use { stream ->
            PDDocument.load(stream).use { doc ->
                val dest = PDDocument()
                try {
                    for (originalIndex in state.order) {
                        val edits = state.pages[originalIndex]
                        if (edits.deleted) continue
                        val page = doc.getPage(originalIndex)
                        val displayRotation = page.rotation
                        val imported = dest.importPage(page)
                        imported.rotation =
                            ((displayRotation + edits.rotationDelta) % 360 + 360) % 360
                        drawOverlays(
                            context, dest, imported, edits, displayRotation,
                            bitmapWidths[originalIndex] ?: 1240
                        )
                    }
                    dest.save(output)
                } finally {
                    dest.close()
                }
            }
        }
        return true
    }

    private fun drawOverlays(
        context: Context,
        doc: PDDocument,
        page: PDPage,
        edits: com.wagdytech.pdfeditor.editor.PageEdits,
        displayRotation: Int,
        bitmapWidthPx: Int
    ) {
        if (edits.textItems.isEmpty() && edits.strokes.isEmpty() && edits.images.isEmpty()) return

        val box: PDRectangle = page.cropBox
        val bitmapWidth = bitmapWidthPx.toFloat()
        val bitmapHeight = when (displayRotation) {
            90, 270 -> bitmapWidth * box.width / box.height
            else -> bitmapWidth * box.height / box.width
        }
        val transform = PageTransform(
            box.width, box.height, bitmapWidth, bitmapHeight, displayRotation,
            box.lowerLeftX, box.lowerLeftY
        )

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (stroke in edits.strokes) drawStroke(cs, stroke, transform)
            for (img in edits.images) drawImage(doc, cs, img, transform)
            for (text in edits.textItems) drawText(context, doc, cs, text, transform)
        }
    }

    private fun drawStroke(cs: PDPageContentStream, stroke: StrokeItem, t: PageTransform) {
        if (stroke.points.size < 2) return
        cs.saveGraphicsState()
        if (stroke.highlighter) {
            val gs = PDExtendedGraphicsState()
            gs.nonStrokingAlphaConstant = 0.4f
            cs.setGraphicsStateParameters(gs)
        }
        val c = stroke.color
        cs.setStrokingColor((c shr 16 and 0xFF) / 255f, (c shr 8 and 0xFF) / 255f, (c and 0xFF) / 255f)
        cs.setLineWidth(t.lengthToPdf(stroke.widthPx))
        cs.setLineCapStyle(1)
        cs.setLineJoinStyle(1)
        var first = true
        for (p in stroke.points) {
            val pdf = t.toPdf(p.x, p.y)
            if (first) {
                cs.moveTo(pdf[0], pdf[1])
                first = false
            } else {
                cs.lineTo(pdf[0], pdf[1])
            }
        }
        cs.stroke()
        cs.restoreGraphicsState()
    }

    private fun drawImage(doc: PDDocument, cs: PDPageContentStream, img: ImageStamp, t: PageTransform) {
        val center = t.toPdf(img.x, img.y)
        val w = t.lengthToPdf(img.widthPx)
        val h = t.lengthToPdf(img.heightPx)
        cs.saveGraphicsState()
        cs.transform(
            com.tom_roush.pdfbox.util.Matrix.getRotateInstance(
                Math.toRadians(t.contentRotation.toDouble()), center[0], center[1]
            )
        )
        val pdImage = LosslessFactory.createFromImage(doc, img.bitmap)
        cs.drawImage(pdImage, center[0] - w / 2f, center[1] - h / 2f, w, h)
        cs.restoreGraphicsState()
    }

    private fun drawText(
        context: Context,
        doc: PDDocument,
        cs: PDPageContentStream,
        item: TextItem,
        t: PageTransform
    ) {
        if (item.stamp) {
            drawStampedText(context, doc, cs, item, t)
            return
        }
        val fontFile = FontRepository.fontFileForExport(context, item.font) ?: return
        val font: PDFont = PDType0Font.load(doc, fontFile)
        val shaped = item.lines.map { RtlText.toVisual(ArabicReshaper.reshape(it)) }
        val size = t.lengthToPdf(item.sizePx)
        val lineHeight = size * 1.25f
        val blockHeight = lineHeight * shaped.size
        var baselineDisplayY = item.y - blockHeight / 2f + item.sizePx
        for (line in shaped) {
            if (line.isNotEmpty()) {
                val width = try {
                    font.getStringWidth(line) / 1000f * size
                } catch (_: Exception) {
                    0f
                }
                var leftDisplayX = item.x - width / 2f
                val origin = t.toPdf(leftDisplayX, baselineDisplayY)
                val rotation = t.contentRotation
                val rad = Math.toRadians(rotation.toDouble())
                cs.beginText()
                cs.setFont(font, size)
                val c = item.color
                cs.setNonStrokingColor(
                    (c shr 16 and 0xFF) / 255f, (c shr 8 and 0xFF) / 255f, (c and 0xFF) / 255f
                )
                cs.setTextMatrix(
                    com.tom_roush.pdfbox.util.Matrix(
                        cos(rad).toFloat(), sin(rad).toFloat(),
                        -sin(rad).toFloat(), cos(rad).toFloat(),
                        origin[0], origin[1]
                    )
                )
                try {
                    cs.showText(line)
                } catch (_: IllegalArgumentException) {
                    // Glyph missing from the chosen font; skip this line.
                }
                cs.endText()
            }
            baselineDisplayY += lineHeight
        }
    }

    /**
     * Renders the text with the platform text engine (full HarfBuzz shaping
     * and bidi, works with any font) and embeds it as a transparent, high
     * resolution image.
     */
    private fun drawStampedText(
        context: Context,
        doc: PDDocument,
        cs: PDPageContentStream,
        item: TextItem,
        t: PageTransform
    ) {
        val scale = 3
        val measure = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = FontRepository.typeface(context, item.font)
            textSize = item.sizePx * scale
            color = item.color
        }
        val widths = item.lines.map { measure.measureText(it) }
        val lineSpacing = measure.fontSpacing
        val textWidth = (widths.maxOrNull() ?: 0f)
        val textHeight = lineSpacing * item.lines.size
        if (textWidth <= 0f || textHeight <= 0f) return

        val bitmap = Bitmap.createBitmap(
            textWidth.toInt() + scale * 8,
            textHeight.toInt() + scale * 8,
            Bitmap.Config.ARGB_8888
        )
        val canvas = android.graphics.Canvas(bitmap)
        val drawPaint = android.graphics.Paint(measure)
        var y = scale * 4 - measure.fontMetrics.ascent
        for ((i, line) in item.lines.withIndex()) {
            val x = (bitmap.width - widths[i]) / 2f
            canvas.drawText(line, x, y, drawPaint)
            y += lineSpacing
        }

        val pdf = t.toPdf(item.x, item.y)
        val w = textWidth / scale * t.scale
        val h = textHeight / scale * t.scale
        cs.saveGraphicsState()
        cs.transform(
            com.tom_roush.pdfbox.util.Matrix.getRotateInstance(
                Math.toRadians(t.contentRotation.toDouble()), pdf[0], pdf[1]
            )
        )
        val pdImage = LosslessFactory.createFromImage(doc, bitmap)
        cs.drawImage(pdImage, pdf[0] - w / 2f, pdf[1] - h / 2f, w, h)
        cs.restoreGraphicsState()
        bitmap.recycle()
    }
}
