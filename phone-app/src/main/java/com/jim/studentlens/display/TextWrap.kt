package com.jim.studentlens.display

import android.graphics.Paint

/** Splits text into lines that fit a width, at spaces (or anywhere, for text without spaces such as Chinese). */
object TextWrap {

    fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        val lines = mutableListOf<String>()
        for (paragraph in text.split('\n')) {
            var line = StringBuilder()
            for (word in tokens(paragraph)) {
                val candidate = if (line.isEmpty() || word.isNoSpace) line.toString() + word.text
                else "$line ${word.text}"
                if (paint.measureText(candidate) <= maxWidth || line.isEmpty()) {
                    line = StringBuilder(candidate)
                    // A single word wider than the line is cut
                    while (paint.measureText(line.toString()) > maxWidth && line.length > 1) {
                        val n = paint.breakText(line.toString(), true, maxWidth, null).coerceAtLeast(1)
                        lines += line.substring(0, n)
                        line = StringBuilder(line.substring(n))
                    }
                } else {
                    lines += line.toString()
                    line = StringBuilder(word.text)
                }
            }
            if (line.isNotEmpty()) lines += line.toString()
        }
        return lines
    }

    private class Token(val text: String, val isNoSpace: Boolean)

    /** Words; characters of scripts written without spaces (Chinese, Japanese) are tokens of their own. */
    private fun tokens(s: String): List<Token> {
        val out = mutableListOf<Token>()
        for (word in s.split(' ').filter { it.isNotEmpty() }) {
            if (word.any(::isCjk)) word.forEachIndexed { i, c -> out += Token(c.toString(), i > 0 || isCjk(c)) }
            else out += Token(word, false)
        }
        return out
    }

    private fun isCjk(c: Char) = c.code in 0x2E80..0x9FFF || c.code in 0xF900..0xFAFF || c.code in 0xFF00..0xFFEF
}
