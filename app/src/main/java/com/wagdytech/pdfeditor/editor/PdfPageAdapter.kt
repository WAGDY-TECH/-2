package com.wagdytech.pdfeditor.editor

import android.view.LayoutInflater
import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.wagdytech.pdfeditor.databinding.ItemPageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Feeds [PdfPageView] instances to the ViewPager2, one per page in the
 * current (possibly reordered) document order.
 */
class PdfPageAdapter(
    private val scope: CoroutineScope,
    private val session: PdfDocumentSession,
    private val state: EditorState,
    private val callback: PdfPageView.Callback
) : RecyclerView.Adapter<PdfPageAdapter.PageViewHolder>() {

    private val renderJobs = mutableMapOf<Int, Job>()

    class PageViewHolder(val view: PdfPageView) : RecyclerView.ViewHolder(view)

    fun originalIndexAt(position: Int): Int = state.order[position]

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val binding = ItemPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        val view = binding.pageView
        view.callback = callback
        return PageViewHolder(view)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        val originalIndex = state.order[position]
        val view = holder.view
        view.tag = originalIndex
        view.pageIndex = originalIndex
        view.edits = state.pages[originalIndex]
        view.idProvider = { state.newId() }

        renderJobs.remove(position)?.cancel()
        renderJobs[position] = scope.launch(Dispatchers.IO) {
            val rendered = runCatching { session.renderPage(originalIndex, 1240) }.getOrNull()
                ?: return@launch
            val delta = state.pages[originalIndex].rotationDelta
            val bitmap = if (delta != 0) rotate(rendered, delta) else rendered
            launch(Dispatchers.Main) {
                if (view.pageIndex == originalIndex) {
                    view.baseBitmap = bitmap
                    state.displayWidths[originalIndex] = bitmap.width
                }
            }
        }
    }

    private fun rotate(source: Bitmap, degrees: Int): Bitmap {
        val m = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    override fun onViewRecycled(holder: PageViewHolder) {
        val position = holder.bindingAdapterPosition
        if (position != RecyclerView.NO_POSITION) {
            renderJobs.remove(position)?.cancel()
        }
        holder.view.baseBitmap = null
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = state.order.size
}
