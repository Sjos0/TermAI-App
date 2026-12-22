package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SourceCodeProFontFamily
import com.example.ui.theme.TermAiTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.BorderStroke

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class BlockQuote(val lines: List<String>) : MdBlock
    data class ListItem(val bullet: String, val text: String, val indent: Int = 0) : MdBlock
    data object Rule : MdBlock
}

@Composable
fun BasicMarkdownText(
    markdown: String,
    textColor: Color,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = MaterialTheme.colorScheme.surfaceContainerLowest
    val codeBorder = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    val quoteBg = accent.copy(alpha = 0.08f)
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> style.copy(
                            fontSize = (style.fontSize.value + 5f).sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = (style.lineHeight.value + 6f).sp,
                        )
                        2 -> style.copy(
                            fontSize = (style.fontSize.value + 3f).sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = (style.lineHeight.value + 4f).sp,
                        )
                        3 -> style.copy(
                            fontSize = (style.fontSize.value + 1.5f).sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = (style.lineHeight.value + 2f).sp,
                        )
                        else -> style.copy(fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(modifier = Modifier.height(if (block.level <= 2) 4.dp else 2.dp))
                    Text(
                        text = buildInlineAnnotated(
                            raw = block.text,
                            inlineCodeBg = codeBg,
                            inlineCodeColor = accent,
                            linkColor = accent,
                        ),
                        style = headingStyle,
                        color = textColor,
                    )
                }

                is MdBlock.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
                            .background(quoteBg)
                            .padding(vertical = 6.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(20.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accent),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            block.lines.forEach { qLine ->
                                Text(
                                    text = buildInlineAnnotated(
                                        raw = qLine,
                                        inlineCodeBg = codeBg,
                                        inlineCodeColor = accent,
                                        linkColor = accent,
                                    ),
                                    style = style.copy(fontStyle = FontStyle.Italic),
                                    color = textColor.copy(alpha = 0.88f),
                                )
                            }
                        }
                    }
                }

                is MdBlock.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(codeBg)
                            .border(1.dp, codeBorder, RoundedCornerShape(10.dp)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = block.language.ifBlank { "código" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "Copiar",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { clipboard.setText(AnnotatedString(block.code)) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = block.code,
                                style = TermAiTheme.monoTypography.monoSm,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                is MdBlock.ListItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 12).dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = block.bullet,
                            style = style.copy(fontWeight = FontWeight.SemiBold),
                            color = accent,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        Text(
                            text = buildInlineAnnotated(
                                raw = block.text,
                                inlineCodeBg = codeBg,
                                inlineCodeColor = accent,
                                linkColor = accent,
                            ),
                            style = style,
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                MdBlock.Rule -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = codeBorder,
                    )
                }

                is MdBlock.Table -> {
                    val colCount = block.headers.size.coerceAtLeast(1)
                    val colWidths = List(colCount) { col ->
                        val headerLen = block.headers.getOrNull(col)?.length ?: 0
                        val maxRowLen = block.rows.maxOfOrNull { it.getOrNull(col)?.length ?: 0 } ?: 0
                        (maxOf(headerLen, maxRowLen, 6) * 8 + 20).coerceIn(84, 240).dp
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = codeBg.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, codeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        ) {
                            Row(
                                modifier = Modifier
                                    .background(codeBg)
                                    .padding(vertical = 8.dp),
                            ) {
                                block.headers.forEachIndexed { idx, cell ->
                                    Text(
                                        text = buildInlineAnnotated(
                                            raw = cell,
                                            inlineCodeBg = codeBg,
                                            inlineCodeColor = accent,
                                            linkColor = accent,
                                        ),
                                        style = style.copy(fontWeight = FontWeight.SemiBold),
                                        color = textColor,
                                        modifier = Modifier
                                            .width(colWidths[idx])
                                            .padding(horizontal = 10.dp),
                                    )
                                }
                            }
                            HorizontalDivider(thickness = 1.dp, color = codeBorder)
                            block.rows.forEachIndexed { rowIdx, row ->
                                if (rowIdx > 0) {
                                    HorizontalDivider(thickness = 0.5.dp, color = codeBorder.copy(alpha = 0.7f))
                                }
                                Row(modifier = Modifier.padding(vertical = 7.dp)) {
                                    for (idx in 0 until colCount) {
                                        val cell = row.getOrNull(idx).orEmpty()
                                        Text(
                                            text = buildInlineAnnotated(
                                                raw = cell,
                                                inlineCodeBg = codeBg,
                                                inlineCodeColor = accent,
                                                linkColor = accent,
                                            ),
                                            style = style,
                                            color = textColor,
                                            modifier = Modifier
                                                .width(colWidths[idx])
                                                .padding(horizontal = 10.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                is MdBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotated(
                            raw = block.text,
                            inlineCodeBg = codeBg,
                            inlineCodeColor = accent,
                            linkColor = accent,
                        ),
                        style = style,
                        color = textColor,
                    )
                }
            }
        }
    }
}

private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")
private val ORDERED_LIST_REGEX = Regex("""^(\d+\.)\s+(.*)$""")
private val RULE_REGEX = Regex("""^([-*_])\1{2,}\s*$""")

private val TABLE_SEP_REGEX = Regex("""^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)+\|?$""")

private fun splitTableRow(row: String): List<String> {
    var s = row.trim()
    if (s.startsWith("|")) s = s.drop(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split('|').map { it.trim() }
}

private fun parseMarkdownBlocks(input: String): List<MdBlock> {
    if (input.isEmpty()) return emptyList()
    val lines = input.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    var inCode = false
    var codeLang = ""
    val codeBuffer = StringBuilder()
    val quoteBuffer = mutableListOf<String>()

    fun flushQuote() {
        if (quoteBuffer.isNotEmpty()) {
            blocks += MdBlock.BlockQuote(quoteBuffer.toList())
            quoteBuffer.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        i++
        val leadingSpaces = line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }
        val trimmed = line.trimStart()

        if (trimmed.startsWith("```")) {
            flushQuote()
            if (!inCode) {
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuffer.clear()
            } else {
                inCode = false
                blocks += MdBlock.CodeBlock(codeLang, codeBuffer.toString().trimEnd('\n'))
                codeLang = ""
                codeBuffer.clear()
            }
            continue
        }

        if (inCode) {
            if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
            codeBuffer.append(line)
            continue
        }

        if (trimmed.startsWith(">")) {
            val content = trimmed.removePrefix(">").trimStart()
            quoteBuffer += content
            continue
        } else {
            flushQuote()
        }

        val headingMatch = HEADING_REGEX.matchEntire(trimmed)
        if (headingMatch != null) {
            blocks += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim())
            continue
        }

        if (RULE_REGEX.matches(trimmed)) {
            blocks += MdBlock.Rule
            continue
        }

        if (trimmed.contains('|') && i < lines.size && TABLE_SEP_REGEX.matches(lines[i].trim())) {
            val headers = splitTableRow(trimmed)
            i++ // skip separator line
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val r = lines[i].trim()
                if (r.isEmpty() || !r.contains('|')) break
                rows += splitTableRow(r)
                i++
            }
            if (headers.isNotEmpty()) {
                blocks += MdBlock.Table(headers, rows)
                continue
            }
        }

        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")) {
            val body = trimmed.drop(2).trimStart()
            blocks += MdBlock.ListItem("•", body, indent = (leadingSpaces / 2).coerceAtMost(3))
            continue
        }

        val orderedMatch = ORDERED_LIST_REGEX.matchEntire(trimmed)
        if (orderedMatch != null) {
            blocks += MdBlock.ListItem(
                bullet = orderedMatch.groupValues[1],
                text = orderedMatch.groupValues[2],
                indent = (leadingSpaces / 2).coerceAtMost(3),
            )
            continue
        }

        if (trimmed.isNotEmpty()) {
            blocks += MdBlock.Paragraph(line.trimEnd())
        }
    }

    flushQuote()
    if (inCode && codeBuffer.isNotEmpty()) {
        blocks += MdBlock.CodeBlock(codeLang, codeBuffer.toString())
    }
    return blocks
}

private fun buildInlineAnnotated(
    raw: String,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
    linkColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < raw.length) {
        // Bold + Italic ***text***
        if (i + 2 < raw.length && raw.startsWith("***", i)) {
            val end = raw.indexOf("***", startIndex = i + 3)
            if (end > i + 3) {
                val startOffset = length
                append(raw.substring(i + 3, end))
                addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic), startOffset, length)
                i = end + 3
                continue
            }
        }
        // Bold **text**
        if (i + 1 < raw.length && raw.startsWith("**", i)) {
            val end = raw.indexOf("**", startIndex = i + 2)
            if (end > i + 2) {
                val startOffset = length
                append(raw.substring(i + 2, end))
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), startOffset, length)
                i = end + 2
                continue
            }
        }
        // Strikethrough ~~text~~
        if (i + 1 < raw.length && raw.startsWith("~~", i)) {
            val end = raw.indexOf("~~", startIndex = i + 2)
            if (end > i + 2) {
                val startOffset = length
                append(raw.substring(i + 2, end))
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), startOffset, length)
                i = end + 2
                continue
            }
        }
        // Inline code `text`
        if (raw[i] == '`') {
            val end = raw.indexOf('`', startIndex = i + 1)
            if (end > i + 1) {
                val startOffset = length
                append(raw.substring(i + 1, end))
                addStyle(
                    SpanStyle(
                        fontFamily = SourceCodeProFontFamily,
                        background = inlineCodeBg,
                        color = inlineCodeColor,
                    ),
                    startOffset,
                    length,
                )
                i = end + 1
                continue
            }
        }
        // Link [label](url)
        if (raw[i] == '[') {
            val closeBracket = raw.indexOf(']', startIndex = i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < raw.length && raw[closeBracket + 1] == '(') {
                val closeParen = raw.indexOf(')', startIndex = closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = raw.substring(i + 1, closeBracket)
                    val startOffset = length
                    append(label)
                    addStyle(
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                        startOffset,
                        length,
                    )
                    i = closeParen + 1
                    continue
                }
            }
        }
        // Italic *text* (single asterisk not followed by space)
        if (raw[i] == '*' && i + 1 < raw.length && raw[i + 1] != ' ' && raw[i + 1] != '*') {
            val end = raw.indexOf('*', startIndex = i + 1)
            if (end > i + 1 && raw[end - 1] != ' ') {
                val startOffset = length
                append(raw.substring(i + 1, end))
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), startOffset, length)
                i = end + 1
                continue
            }
        }
        append(raw[i])
        i++
    }
}
