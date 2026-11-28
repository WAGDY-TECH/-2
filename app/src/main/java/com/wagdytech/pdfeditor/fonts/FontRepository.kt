package com.wagdytech.pdfeditor.fonts

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import com.wagdytech.pdfeditor.editor.FontInfo
import java.io.File

/**
 * Provides every font usable for text overlays:
 *  - fonts bundled with the app (Arabic-first: Amiri, Noto Naskh Arabic)
 *  - every font preinstalled on the device (/system/fonts)
 *  - any TTF/OTF the user imports through the storage picker
 */
object FontRepository {

    private const val ASSET_DIR = "fonts"
    private val loaded = mutableMapOf<String, Typeface>()

    fun bundled(context: Context): List<FontInfo> =
        context.assets.list(ASSET_DIR).orEmpty()
            .filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
            .map { displayName(it) to "$ASSET_DIR/$it" }
            .sortedBy { it.first }
            .map { FontInfo(it.first, it.second, FontInfo.Source.BUNDLED) }

    fun system(): List<FontInfo> {
        val dir = File("/system/fonts")
        return dir.listFiles { f -> f.isFile && isFontFile(f.name) }
            .orEmpty()
            .map { displayName(it.name) to it.absolutePath }
            .sortedBy { it.first }
            .map { FontInfo(it.first, it.second, FontInfo.Source.SYSTEM) }
    }

    fun imported(context: Context): List<FontInfo> {
        val dir = fontsDir(context)
        return dir.listFiles { f -> f.isFile && isFontFile(f.name) }
            .orEmpty()
            .map { displayName(it.name) to it.absolutePath }
            .sortedBy { it.first }
            .map { FontInfo(it.first, it.second, FontInfo.Source.IMPORTED) }
    }

    fun all(context: Context): List<FontInfo> {
        val seen = mutableSetOf<String>()
        return (bundled(context) + imported(context) + system()).filter {
            seen.add(it.name.lowercase())
        }
    }

    fun default(context: Context): FontInfo =
        bundled(context).firstOrNull { it.name.startsWith("Amiri") }
            ?: bundled(context).firstOrNull()
            ?: all(context).firstOrNull()
            ?: FontInfo("sans-serif", null, FontInfo.Source.SYSTEM)

    fun importFromUri(context: Context, uri: Uri): FontInfo? = runCatching {
        val resolver = context.contentResolver
        var name = queryDisplayName(context, uri)
            ?: "imported-${System.currentTimeMillis()}.ttf"
        if (!isFontFile(name)) name += ".ttf"
        val dir = fontsDir(context)
        var target = File(dir, name)
        var n = 1
        while (target.exists()) {
            val dot = name.lastIndexOf('.')
            target = File(
                dir,
                if (dot > 0) "${name.substring(0, dot)}-$n${name.substring(dot)}" else "$name-$n"
            )
            n++
        }
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        FontInfo(displayName(target.name), target.absolutePath, FontInfo.Source.IMPORTED)
    }.getOrNull()

    fun typeface(context: Context, font: FontInfo): Typeface {
        loaded[font.name]?.let { return it }
        val tf = when (font.source) {
            FontInfo.Source.SYSTEM -> font.path?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
            FontInfo.Source.IMPORTED -> font.path?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
            FontInfo.Source.BUNDLED -> bundledFile(context, font.path)?.let {
                runCatching { Typeface.createFromFile(it) }.getOrNull()
            }
        } ?: Typeface.SANS_SERIF
        loaded[font.name] = tf
        return tf
    }

    fun fontFileForExport(context: Context, font: FontInfo): File? = when (font.source) {
        FontInfo.Source.SYSTEM, FontInfo.Source.IMPORTED -> font.path?.let(::File)?.takeIf { it.isFile }
        FontInfo.Source.BUNDLED -> bundledFile(context, font.path)
    }

    private fun bundledFile(context: Context, assetPath: String?): File? {
        if (assetPath == null) return null
        return runCatching {
            val dir = fontsDir(context)
            val out = File(dir, "bundled-" + assetPath.substringAfterLast('/'))
            if (!out.exists() || out.length() == 0L) {
                context.assets.open(assetPath).use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
            }
            out
        }.getOrNull()
    }

    private fun fontsDir(context: Context): File =
        File(context.filesDir, "fonts").apply { mkdirs() }

    private fun isFontFile(name: String) =
        name.endsWith(".ttf", true) || name.endsWith(".otf", true)

    private fun displayName(fileName: String): String =
        fileName.substringBeforeLast('.')
            .replace(Regex("[-_]?(Regular|Bold|Italic|Light|Medium|Thin|Black)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[-_]+"), " ")
            .trim()

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        val cursor = context.contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return null
    }
}
