package com.wagdytech.pdfeditor.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.LruCache
import java.io.Closeable
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import android.util.Size

/**
 * Opens a PDF with the platform renderer and provides cached page bitmaps.
 * All renderer access is serialized; call [renderPage] off the main thread.
 */
class PdfDocumentSession(
    context: Context,
    uri: Uri
) : Closeable {

    private val lock = ReentrantLock()
    private val renderer: PdfRenderer
    private val cache = object : LruCache<String, Bitmap>(8) {}
    val pageCount: Int

    init {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open $uri")
        renderer = PdfRenderer(pfd)
        pageCount = renderer.pageCount
    }

    fun pageSize(index: Int): Size = lock.withLock {
        renderer.openPage(index).use { Size(it.width, it.height) }
    }

    fun renderPage(index: Int, targetWidth: Int): Bitmap {
        val key = "$index:$targetWidth"
        lock.withLock { cache.get(key)?.let { return it } }
        return lock.withLock {
            cache.get(key)?.let { return it }
            val page = renderer.openPage(index)
            try {
                val width = targetWidth.coerceAtLeast(64)
                val height = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(64)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(key, bitmap)
                bitmap
            } finally {
                page.close()
            }
        }
    }

    override fun close() {
        lock.withLock { renderer.close() }
    }
}
