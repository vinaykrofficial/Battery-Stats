package com.batterytracker.update

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

object ReleaseNotesFormatter {

    data class ParsedLine(
        val kind: LineKind,
        val text: String
    )

    enum class LineKind {
        HEADING,
        BULLET,
        PARAGRAPH
    }

    private val linkRegex = Regex("\\[([^\\]]+)\\]\\([^)]+\\)")

    internal fun parseLines(markdown: String): List<ParsedLine> {
        val result = mutableListOf<ParsedLine>()
        val rawLines = markdown.replace("\r\n", "\n").lines()

        for (raw in rawLines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (isInternalVerificationNoise(trimmed)) continue

            val cleanLinks = linkRegex.replace(trimmed) { it.groupValues[1] }

            when {
                cleanLinks.startsWith("### ") -> {
                    result += ParsedLine(LineKind.HEADING, cleanLinks.removePrefix("### ").trim())
                }
                cleanLinks.startsWith("## ") -> {
                    result += ParsedLine(LineKind.HEADING, cleanLinks.removePrefix("## ").trim())
                }
                cleanLinks.startsWith("# ") -> {
                    result += ParsedLine(LineKind.HEADING, cleanLinks.removePrefix("# ").trim())
                }
                cleanLinks.startsWith("- ") || cleanLinks.startsWith("* ") || cleanLinks.startsWith("• ") -> {
                    val content = cleanLinks.drop(2).trim()
                    if (content.isNotEmpty()) {
                        result += ParsedLine(LineKind.BULLET, content)
                    }
                }
                else -> {
                    result += ParsedLine(LineKind.PARAGRAPH, cleanLinks)
                }
            }
        }
        return result
    }

    private fun isInternalVerificationNoise(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("verified in docker") ||
            lower.startsWith("tested on android emulator") ||
            lower.contains("testdebugunittest") ||
            lower.startsWith("**full changelog**") ||
            lower.startsWith("full changelog:") ||
            (lower.contains("apk note") && lower.contains("debug-signed"))
    }

    fun formatToSpannable(markdown: String, bulletIndentPx: Int = 28): CharSequence {
        val parsed = parseLines(markdown)
        if (parsed.isEmpty()) {
            return "A new version of BatteryTracker is ready to download and install."
        }

        val builder = SpannableStringBuilder()
        parsed.forEachIndexed { index, line ->
            if (index > 0) {
                builder.append(if (line.kind == LineKind.HEADING) "\n\n" else "\n")
                if (line.kind == LineKind.BULLET && parsed[index - 1].kind == LineKind.BULLET) {
                    // Add gentle spacing between bullet items
                    val sepStart = builder.length
                    builder.append("\n")
                    builder.setSpan(RelativeSizeSpan(0.35f), sepStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }

            val start = builder.length
            when (line.kind) {
                LineKind.HEADING -> {
                    appendInlineFormatted(builder, line.text)
                    builder.setSpan(StyleSpan(Typeface.BOLD), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(RelativeSizeSpan(1.08f), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                LineKind.BULLET -> {
                    builder.append("•  ")
                    appendInlineFormatted(builder, line.text)
                    builder.setSpan(
                        LeadingMarginSpan.Standard(0, bulletIndentPx),
                        start,
                        builder.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                LineKind.PARAGRAPH -> {
                    appendInlineFormatted(builder, line.text)
                }
            }
        }
        return builder
    }

    private fun appendInlineFormatted(builder: SpannableStringBuilder, text: String) {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val close = text.indexOf("**", i + 2)
                    if (close > i + 2) {
                        val spanStart = builder.length
                        builder.append(text.substring(i + 2, close))
                        builder.setSpan(
                            StyleSpan(Typeface.BOLD),
                            spanStart,
                            builder.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                        i = close + 2
                    } else {
                        builder.append(text[i])
                        i++
                    }
                }
                text[i] == '`' -> {
                    val close = text.indexOf('`', i + 1)
                    if (close > i + 1) {
                        val spanStart = builder.length
                        builder.append(text.substring(i + 1, close))
                        builder.setSpan(
                            TypefaceSpan("monospace"),
                            spanStart,
                            builder.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                        i = close + 1
                    } else {
                        builder.append(text[i])
                        i++
                    }
                }
                else -> {
                    builder.append(text[i])
                    i++
                }
            }
        }
    }
}
