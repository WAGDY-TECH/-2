package com.wagdytech.pdfeditor.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.wagdytech.pdfeditor.R
import com.wagdytech.pdfeditor.databinding.ActivityEditorBinding
import com.wagdytech.pdfeditor.fonts.FontRepository
import com.wagdytech.pdfeditor.pdf.PdfExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class EditorActivity : AppCompatActivity(), PdfPageView.Callback {

    private lateinit var binding: ActivityEditorBinding
    private lateinit var session: PdfDocumentSession
    private lateinit var state: EditorState
    private lateinit var adapter: PdfPageAdapter

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var fonts: List<FontInfo> = emptyList()
    private var currentFont: FontInfo? = null
    private var pendingTextPoint: PointF? = null
    private var editingItem: TextItem? = null
    private var pagesDialog: AlertDialog? = null

    private val undoStack = ArrayDeque<Pair<Int, Any>>()

    private val importFont = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val info = FontRepository.importFromUri(this, uri)
            if (info != null) {
                fonts = FontRepository.all(this)
                currentFont = info
                Toast.makeText(this, info.name, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.error_open, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) insertImage(uri)
    }

    private val createPdf = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        if (uri != null) writeTo(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }

        session = try {
            PdfDocumentSession(this, uri)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.error_open, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        state = EditorState(session.pageCount)
        fonts = FontRepository.all(this)
        currentFont = FontRepository.default(this)

        adapter = PdfPageAdapter(scope, session, state, this)
        binding.pager.adapter = adapter
        binding.pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePageIndicator()
                binding.selectionBar.visibility = View.GONE
            }
        })

        binding.toolSelect.setOnClickListener { selectTool(Tool.SELECT) }
        binding.toolText.setOnClickListener { selectTool(Tool.TEXT) }
        binding.toolDraw.setOnClickListener { selectTool(Tool.DRAW) }
        binding.toolHighlight.setOnClickListener { selectTool(Tool.HIGHLIGHT) }
        binding.toolWhiteout.setOnClickListener { selectTool(Tool.WHITEOUT) }
        binding.toolImage.setOnClickListener { pickImage.launch(arrayOf("image/*")) }
        binding.toolPages.setOnClickListener { showPagesDialog() }
        binding.toolUndo.setOnClickListener { undo() }
        binding.actionSave.setOnClickListener { save() }

        binding.selectionEdit.setOnClickListener { editSelectedText() }
        binding.selectionDelete.setOnClickListener { deleteSelected() }

        selectTool(Tool.SELECT)
        updatePageIndicator()
    }

    private fun selectTool(tool: Tool) {
        val activeId = currentToolButtonId(tool)
        listOf(
            binding.toolSelect, binding.toolText, binding.toolDraw,
            binding.toolHighlight, binding.toolWhiteout
        ).forEach { it.alpha = if (it.id == activeId) 1f else 0.5f }
        currentPageView()?.tool = tool
    }

    private fun currentToolButtonId(tool: Tool): Int = when (tool) {
        Tool.SELECT -> binding.toolSelect.id
        Tool.TEXT -> binding.toolText.id
        Tool.DRAW -> binding.toolDraw.id
        Tool.HIGHLIGHT -> binding.toolHighlight.id
        Tool.WHITEOUT -> binding.toolWhiteout.id
        Tool.IMAGE -> binding.toolImage.id
    }

    private fun currentPageView(): PdfPageView? {
        val position = binding.pager.currentItem
        if (position < 0 || position >= state.order.size) return null
        return binding.pager.findViewWithTag(state.order[position]) as? PdfPageView
    }

    private fun updatePageIndicator() {
        binding.pageIndicator.text = getString(
            R.string.page_of, binding.pager.currentItem + 1, state.order.size
        )
    }

    override fun onPageToolEvent(
        view: PdfPageView,
        action: PdfPageView.PageToolAction,
        x: Float,
        y: Float
    ) {
        when (action) {
            PdfPageView.PageToolAction.TEXT_REQUESTED -> {
                pendingTextPoint = PointF(x, y)
                editingItem = null
                showTextDialog(null)
            }
            PdfPageView.PageToolAction.IMAGE_REQUESTED -> pickImage.launch(arrayOf("image/*"))
            PdfPageView.PageToolAction.ITEM_TAPPED -> Unit
        }
    }

    override fun onSelectionChanged(view: PdfPageView, selectedId: Long?) {
        if (selectedId == null) {
            binding.selectionBar.visibility = View.GONE
            return
        }
        val edits = state.pages[view.pageIndex]
        val isText = edits.textItems.any { it.id == selectedId }
        binding.selectionEdit.visibility = if (isText) View.VISIBLE else View.GONE
        binding.selectionBar.visibility = View.VISIBLE
    }

    private fun editSelectedText() {
        val view = currentPageView() ?: return
        val id = view.selectedId ?: return
        val edits = state.pages[view.pageIndex]
        val item = edits.textItems.firstOrNull { it.id == id } ?: return
        editingItem = item
        pendingTextPoint = PointF(item.x, item.y)
        showTextDialog(item)
    }

    private fun deleteSelected() {
        val view = currentPageView() ?: return
        val id = view.selectedId ?: return
        state.pages[view.pageIndex].removeById(id)
        view.select(null)
        binding.selectionBar.visibility = View.GONE
        view.invalidate()
    }

    private fun showTextDialog(existing: TextItem?) {
        val view = currentPageView() ?: return
        val point = pendingTextPoint ?: return
        val density = resources.displayMetrics.density

        val edit = EditText(this).apply {
            hint = getString(R.string.text_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            setTextDirection(View.TEXT_DIRECTION_LOCALE)
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            if (existing != null) setText(existing.lines.joinToString("\n"))
        }
        val fontSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@EditorActivity,
                android.R.layout.simple_spinner_dropdown_item,
                fonts.map { it.name }
            )
            val index = fonts.indexOfFirst { it.name == (existing?.font ?: currentFont)?.name }
            setSelection(index.coerceAtLeast(0))
        }
        val sizeInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText((existing?.sizePx ?: 48f).toInt().toString())
        }
        var color = existing?.color ?: Color.BLACK
        var stamp = existing?.stamp ?: true
        val colors = intArrayOf(
            Color.BLACK, Color.rgb(204, 0, 0), Color.rgb(11, 87, 208),
            Color.rgb(0, 128, 0), Color.rgb(255, 165, 0), Color.WHITE
        )
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in colors) {
            val swatch = View(this)
            swatch.layoutParams = LinearLayout.LayoutParams(
                (36 * density).toInt(), (36 * density).toInt()
            ).apply { marginEnd = (16 * density).toInt() }
            swatch.setBackgroundResource(R.drawable.circle)
            swatch.backgroundTintList = android.content.res.ColorStateList.valueOf(c)
            swatch.alpha = if (c == color) 1f else 0.4f
            swatch.setOnClickListener {
                color = c
                for (i in 0 until colorRow.childCount) {
                    colorRow.getChildAt(i).alpha = if (colors[i] == c) 1f else 0.4f
                }
            }
            colorRow.addView(swatch)
        }
        val stampBox = CheckBox(this).apply {
            text = getString(R.string.stamp_mode)
            isChecked = stamp
            setOnCheckedChangeListener { _, checked -> stamp = checked }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * density).toInt()
            setPadding(pad, pad, pad, 0)
            addView(edit)
            addView(labeled(getString(R.string.font), fontSpinner, density))
            addView(labeled(getString(R.string.size), sizeInput, density))
            addView(labeled(getString(R.string.color), colorRow, density))
            addView(stampBox)
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.toolbar_text))
            .setView(container)
            .setPositiveButton(R.string.apply) { _, _ ->
                val text = edit.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val size = sizeInput.text.toString().toFloatOrNull() ?: 48f
                val font = fonts.getOrNull(fontSpinner.selectedItemPosition)
                    ?: currentFont ?: return@setPositiveButton
                val item = TextItem(
                    id = existing?.id ?: state.newId(),
                    lines = text.split('\n'),
                    font = font,
                    sizePx = size,
                    color = color,
                    x = point.x,
                    y = point.y,
                    stamp = stamp
                )
                val edits = state.pages[view.pageIndex]
                val idx = editingItem?.let { old ->
                    edits.textItems.indexOfFirst { it.id == old.id }
                } ?: -1
                if (idx >= 0) {
                    edits.textItems[idx] = item
                } else {
                    edits.textItems.add(item)
                    undoStack.addLast(view.pageIndex to item)
                }
                selectTool(Tool.SELECT)
                view.invalidate()
            }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.import_font) { _, _ ->
                importFont.launch(
                    arrayOf("font/ttf", "font/otf", "font/*", "application/octet-stream")
                )
            }
            .show()
    }

    private fun labeled(label: String, child: View, density: Float): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tv = TextView(this).apply {
            text = label
            setPadding(0, (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
        }
        row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.35f))
        row.addView(child, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f))
        return row
    }

    private fun insertImage(uri: Uri) {
        val view = currentPageView() ?: return
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) { decodeScaled(uri) }
            if (bitmap == null) {
                Toast.makeText(this@EditorActivity, R.string.error_open, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val base = view.baseBitmap
            val w = (base?.width?.toFloat() ?: 600f) * 0.5f
            val scale = w / bitmap.width
            val h = bitmap.height * scale
            val stamp = ImageStamp(
                id = state.newId(),
                bitmap = bitmap,
                x = (base?.width ?: 600) / 2f,
                y = (base?.height ?: 800) / 2f,
                widthPx = w,
                heightPx = h
            )
            state.pages[view.pageIndex].images.add(stamp)
            undoStack.addLast(view.pageIndex to stamp)
            selectTool(Tool.SELECT)
            view.invalidate()
        }
    }

    private fun decodeScaled(uri: Uri): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()
    }

    private fun undo() {
        val (pageIndex, item) = undoStack.removeLastOrNull() ?: return
        val edits = state.pages[pageIndex]
        when (item) {
            is TextItem -> edits.textItems.removeIf { it.id == item.id }
            is StrokeItem -> edits.strokes.removeIf { it.id == item.id }
            is ImageStamp -> edits.images.removeIf { it.id == item.id }
        }
        currentPageView()?.invalidate()
    }

    private fun showPagesDialog() {
        pagesDialog = buildPagesDialog()
        pagesDialog?.show()
    }

    private fun rebuildPagesDialog() {
        pagesDialog?.dismiss()
        pagesDialog = buildPagesDialog().also { it.show() }
    }

    private fun buildPagesDialog(): AlertDialog {
        val density = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val order = state.order.toList()
        for ((rowIndex, originalIndex) in order.withIndex()) {
            val edits = state.pages[originalIndex]
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this).apply {
                text = getString(R.string.page_number, rowIndex + 1) +
                    if (edits.deleted) "  ✕" else ""
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { gravity = Gravity.CENTER_VERTICAL }
            })
            fun button(text: String, onClick: () -> Unit): MaterialButton {
                val b = MaterialButton(this)
                b.text = text
                b.isAllCaps = false
                b.minWidth = 0
                b.setOnClickListener { onClick() }
                return b
            }
            row.addView(button("⟲") { rotatePage(originalIndex, -90) })
            row.addView(button("⟳") { rotatePage(originalIndex, 90) })
            row.addView(button(if (edits.deleted) "+" else "✕") {
                edits.deleted = !edits.deleted
                rebuildPagesDialog()
            })
            row.addView(button("↑") { movePage(rowIndex, -1) })
            row.addView(button("↓") { movePage(rowIndex, 1) })
            container.addView(row)
        }
        return AlertDialog.Builder(this)
            .setTitle(R.string.pages_title)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                adapter = PdfPageAdapter(scope, session, state, this)
                binding.pager.adapter = adapter
                updatePageIndicator()
            }
            .create()
    }

    private fun rotatePage(originalIndex: Int, delta: Int) {
        val edits = state.pages[originalIndex]
        val size = runCatching { session.pageSize(originalIndex) }.getOrNull() ?: return
        val displayWidthPx = state.displayWidths[originalIndex] ?: 1240
        val preW = displayWidthPx.toFloat()
        val preH = preW * size.height / size.width
        edits.rotate(delta, preW, preH)
        state.displayWidths[originalIndex] =
            if (((edits.rotationDelta % 180) + 180) % 180 != 0) preH.toInt() else preW.toInt()
        rebuildPagesDialog()
    }

    private fun movePage(rowIndex: Int, dir: Int) {
        val target = rowIndex + dir
        if (target < 0 || target >= state.order.size) return
        val moved = state.order.removeAt(rowIndex)
        state.order.add(target, moved)
        rebuildPagesDialog()
    }

    private fun save() {
        createPdf.launch("edited.pdf")
    }

    private fun writeTo(target: Uri) {
        val source = intent?.data ?: return
        val progressDialog = AlertDialog.Builder(this)
            .setMessage(R.string.saving)
            .setCancelable(false)
            .show()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(cacheDir, "export-${System.currentTimeMillis()}.pdf")
                    val success = PdfExporter.export(
                        this@EditorActivity, source, state, temp, state.displayWidths
                    )
                    if (!success) return@runCatching false
                    contentResolver.openOutputStream(target)?.use { out ->
                        temp.inputStream().use { it.copyTo(out) }
                    } ?: return@runCatching false
                    temp.delete()
                    true
                }.getOrDefault(false)
            }
            progressDialog.dismiss()
            Toast.makeText(
                this@EditorActivity,
                if (ok) R.string.saved else R.string.save_error,
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) runCatching { session.close() }
    }
}
