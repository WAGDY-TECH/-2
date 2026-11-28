package com.wagdytech.pdfeditor.pdf

/**
 * Reorders shaped Arabic text into visual (left-to-right glyph) order for
 * PDF writers that cannot perform bidi layout. Latin words and digit runs
 * are kept in logical order so mixed Arabic/Latin lines read correctly.
 */
object RtlText {

    private fun isLtr(c: Char) = c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'

    fun toVisual(logical: String): String {
        if (!ArabicReshaper.hasArabic(logical)) return logical
        data class Token(val text: StringBuilder, val ltr: Boolean)

        val tokens = mutableListOf<Token>()
        var current: Token? = null
        for (c in logical) {
            val ltr = isLtr(c)
            val tok = current
            if (tok == null || tok.ltr != ltr) {
                current = Token(StringBuilder().append(c), ltr)
                tokens.add(current)
            } else {
                tok.text.append(c)
            }
        }
        val sb = StringBuilder(logical.length)
        for (i in tokens.indices.reversed()) {
            val t = tokens[i]
            sb.append(if (t.ltr) t.text else t.text.reversed())
        }
        return sb.toString()
    }

    fun toVisualLines(lines: List<String>): List<String> =
        lines.map { toVisual(it) }
}
