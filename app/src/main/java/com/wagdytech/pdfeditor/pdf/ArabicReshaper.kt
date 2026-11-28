package com.wagdytech.pdfeditor.pdf

/**
 * Converts logical Arabic text into glyph presentation forms (U+FE70–U+FEFF)
 * so that PDF writers without a shaping engine can draw correctly joined
 * Arabic. Handles lam-alef ligatures and passes diacritics through.
 */
object ArabicReshaper {

    private const val LAM = '\u0644'
    private const val TATWEEL = '\u0640'

    // char -> [isolated, final, initial, medial]; entries with 2 forms only
    // support isolated/final (non-connecting to the next letter).
    private val forms = mapOf(
        '\u0621' to intArrayOf(0xFE80),
        '\u0622' to intArrayOf(0xFE81, 0xFE82),
        '\u0623' to intArrayOf(0xFE83, 0xFE84),
        '\u0624' to intArrayOf(0xFE85, 0xFE86),
        '\u0625' to intArrayOf(0xFE87, 0xFE88),
        '\u0626' to intArrayOf(0xFE89, 0xFE8A, 0xFE8B, 0xFE8C),
        '\u0627' to intArrayOf(0xFE8D, 0xFE8E),
        '\u0628' to intArrayOf(0xFE8F, 0xFE90, 0xFE91, 0xFE92),
        '\u0629' to intArrayOf(0xFE93, 0xFE94),
        '\u062A' to intArrayOf(0xFE95, 0xFE96, 0xFE97, 0xFE98),
        '\u062B' to intArrayOf(0xFE99, 0xFE9A, 0xFE9B, 0xFE9C),
        '\u062C' to intArrayOf(0xFE9D, 0xFE9E, 0xFE9F, 0xFEA0),
        '\u062D' to intArrayOf(0xFEA1, 0xFEA2, 0xFEA3, 0xFEA4),
        '\u062E' to intArrayOf(0xFEA5, 0xFEA6, 0xFEA7, 0xFEA8),
        '\u062F' to intArrayOf(0xFEA9, 0xFEAA),
        '\u0630' to intArrayOf(0xFEAB, 0xFEAC),
        '\u0631' to intArrayOf(0xFEAD, 0xFEAE),
        '\u0632' to intArrayOf(0xFEAF, 0xFEB0),
        '\u0633' to intArrayOf(0xFEB1, 0xFEB2, 0xFEB3, 0xFEB4),
        '\u0634' to intArrayOf(0xFEB5, 0xFEB6, 0xFEB7, 0xFEB8),
        '\u0635' to intArrayOf(0xFEB9, 0xFEBA, 0xFEBB, 0xFEBC),
        '\u0636' to intArrayOf(0xFEBD, 0xFEBE, 0xFEBF, 0xFEC0),
        '\u0637' to intArrayOf(0xFEC1, 0xFEC2, 0xFEC3, 0xFEC4),
        '\u0638' to intArrayOf(0xFEC5, 0xFEC6, 0xFEC7, 0xFEC8),
        '\u0639' to intArrayOf(0xFEC9, 0xFECA, 0xFECB, 0xFECC),
        '\u063A' to intArrayOf(0xFECD, 0xFECE, 0xFECF, 0xFED0),
        '\u0641' to intArrayOf(0xFED1, 0xFED2, 0xFED3, 0xFED4),
        '\u0642' to intArrayOf(0xFED5, 0xFED6, 0xFED7, 0xFED8),
        '\u0643' to intArrayOf(0xFED9, 0xFEDA, 0xFEDB, 0xFEDC),
        '\u0644' to intArrayOf(0xFEDD, 0xFEDE, 0xFEDF, 0xFEE0),
        '\u0645' to intArrayOf(0xFEE1, 0xFEE2, 0xFEE3, 0xFEE4),
        '\u0646' to intArrayOf(0xFEE5, 0xFEE6, 0xFEE7, 0xFEE8),
        '\u0647' to intArrayOf(0xFEE9, 0xFEEA, 0xFEEB, 0xFEEC),
        '\u0648' to intArrayOf(0xFEED, 0xFEEE),
        '\u0649' to intArrayOf(0xFEEF, 0xFEF0),
        '\u064A' to intArrayOf(0xFEF1, 0xFEF2, 0xFEF3, 0xFEF4)
    )

    private val lamAlef = mapOf(
        '\u0622' to intArrayOf(0xFEF5, 0xFEF6),
        '\u0623' to intArrayOf(0xFEF7, 0xFEF8),
        '\u0625' to intArrayOf(0xFEF9, 0xFEFA),
        '\u0627' to intArrayOf(0xFEFB, 0xFEFC)
    )

    private fun isDiacritic(c: Char) = c in '\u064B'..'\u0652' || c == '\u0670' ||
        c in '\u06D6'..'\u06ED'

    private fun isArabicLetter(c: Char) = forms.containsKey(c) || c == TATWEEL

    private fun connectsForward(c: Char): Boolean {
        val f = forms[c] ?: return c == TATWEEL
        return f.size == 4 || c == TATWEEL
    }

    fun hasArabic(text: String): Boolean = text.any { isArabicLetter(it) }

    fun reshape(text: String): String {
        if (!hasArabic(text)) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (isDiacritic(c)) {
                sb.append(c)
                i++
                continue
            }
            if (c == LAM) {
                var j = i + 1
                while (j < text.length && isDiacritic(text[j])) j++
                if (j < text.length && lamAlef.containsKey(text[j])) {
                    val prev = previousConnectable(text, i)
                    val pair = lamAlef[text[j]]!!
                    sb.append(if (prev != null && connectsForward(prev)) pair[1] else pair[0])
                    i = j + 1
                    continue
                }
            }
            val f = forms[c]
            if (f == null) {
                sb.append(c)
                i++
                continue
            }
            val prev = previousConnectable(text, i)
            var next: Char? = null
            var k = i + 1
            while (k < text.length && isDiacritic(text[k])) k++
            if (k < text.length) next = text[k]
            val toPrev = prev != null && connectsForward(prev)
            val toNext = next != null && isArabicLetter(next) &&
                (f.size == 4 || c == TATWEEL)
            val form = when {
                toPrev && toNext -> f[3]
                toPrev -> f[1]
                toNext -> f[2]
                else -> f[0]
            }
            sb.append(form.toChar())
            i++
        }
        return sb.toString()
    }

    private fun previousConnectable(text: String, index: Int): Char? {
        var i = index - 1
        while (i >= 0) {
            val c = text[i]
            if (!isDiacritic(c)) return if (isArabicLetter(c)) c else null
            i--
        }
        return null
    }
}
