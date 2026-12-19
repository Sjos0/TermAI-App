package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.SourceCodeProFontFamily
import com.example.ui.theme.TermAiTheme

private sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class ListItem(val bullet: String, val text: String) : MdBlock
}

/**
 * Renderizador leve de Markdown básico (negrito, código inline, blocos de código e listas)
 * sem bibliotecas externas pesadas.
 */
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

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.CodeBlock -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(codeBg)
                            .border(1.dp, codeBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = block.code,
                            style = TermAiTheme.monoTypography.monoSm,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                is MdBlock.ListItem -> {
                    Text(
                        text = buildInlineAnnotated(
                            raw = "${block.bullet} ${block.text}",
                            inlineCodeBg = codeBg,
                            inlineCodeColor = MaterialTheme.colorScheme.primary,
                        ),
                        style = style,
                        color = textColor,
                    )
                }
                is MdBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotated(
                            raw = block.text,
                            inlineCodeBg = codeBg,
                            inlineCodeColor = MaterialTheme.colorScheme.primary,
                        ),
                        style = style,
                        color = textColor,
                    )
                }
            }
        }
    }
}

private fun parseMarkdownBlocks(input: String): List<MdBlock> {
    if (input.isEmpty()) return emptyList()
    val lines = input.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    var inCode = false
    var codeLang = ""
    val codeBuffer = StringBuilder()

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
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

        when {
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                blocks += MdBlock.ListItem("•", trimmed.drop(2))
            }
            trimmed.matches(Regex("^\\d+\\.\\s+.*")) -> {
                val dotIdx = trimmed.indexOf('.')
                val prefix = trimmed.substring(0, dotIdx + 1)
                val body = trimmed.substring(dotIdx + 1).trimStart()
                blocks += MdBlock.ListItem(prefix, body)
            }
            trimmed.isNotEmpty() -> {
                blocks += MdBlock.Paragraph(line)
            }
        }
    }

    if (inCode && codeBuffer.isNotEmpty()) {
        blocks += MdBlock.CodeBlock(codeLang, codeBuffer.toString())
    }
    return blocks
}

private fun buildInlineAnnotated(
    raw: String,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < raw.length) {
        // Bold **text**
        if (i + 1 < raw.length && raw[i] == '*' && raw[i + 1] == '*') {
            val end = raw.indexOf("**", startIndex = i + 2)
            if (end > i + 2) {
                val startOffset = length
                append(raw.substring(i + 2, end))
                addStyle(
                    SpanStyle(fontWeight = FontWeight.Bold),
                    startOffset,
                    length,
                )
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
        append(raw[i])
        i++
    }
}
