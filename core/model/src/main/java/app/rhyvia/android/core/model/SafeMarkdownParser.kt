package app.rhyvia.android.core.model

import java.net.URI

sealed interface SafeInline {
    data class Text(
        val text: String,
    ) : SafeInline

    data class Code(
        val code: String,
    ) : SafeInline

    data class Bold(
        val children: List<SafeInline>,
    ) : SafeInline

    data class Link(
        val label: String,
        val href: String,
    ) : SafeInline
}

sealed interface SafeBlock {
    data class Heading(
        val level: Int,
        val inlines: List<SafeInline>,
    ) : SafeBlock

    data class Paragraph(
        val inlines: List<SafeInline>,
    ) : SafeBlock

    data class BulletList(
        val items: List<List<SafeInline>>,
    ) : SafeBlock

    data class CodeBlock(
        val language: String?,
        val code: String,
    ) : SafeBlock
}

/**
 * Pure, linear-time structured Markdown parser matching `lib/markdown/sanitize.ts`.
 * - Never executes raw HTML (tags stay literal text).
 * - Rejects `javascript:`, `data:`, `file:`, `vbscript:`, relative `//`, credentials, backslashes, whitespace.
 * - Allows strictly validated `https://` and `http://` links with a non-empty host.
 */
object SafeMarkdownParser {
    private const val MAX_URL_LENGTH = 2048
    private const val MAX_INLINE_DEPTH = 2
    private val DISALLOWED_URL_CHARS = Regex("[\\s\\u0000-\\u001F\\u007F]")
    private val HTTP_SCHEME_RE = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val HEADING_RE = Regex("^(#{1,3})\\s+(.+)$")
    private val LIST_ITEM_RE = Regex("^[-*]\\s+(.+)$")
    private val FENCE_RE = Regex("^```([a-zA-Z0-9_+-]{0,24})\\s*$")

    fun normalizeSafeHttpUrl(raw: String?): String? {
        val trimmed = raw ?: return null
        if (!passesPreCheck(trimmed)) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        val hasValidScheme = scheme == "https" || scheme == "http"
        val hasValidHost = !uri.host.isNullOrBlank()
        val hasNoUserInfo = uri.rawUserInfo.isNullOrEmpty()
        return if (hasValidScheme && hasValidHost && hasNoUserInfo) uri.toASCIIString() else null
    }

    private fun passesPreCheck(raw: String): Boolean =
        raw.isNotEmpty() &&
            raw.length <= MAX_URL_LENGTH &&
            !DISALLOWED_URL_CHARS.containsMatchIn(raw) &&
            !raw.contains('\\') &&
            HTTP_SCHEME_RE.containsMatchIn(raw)

    fun parse(input: String): List<SafeBlock> {
        if (input.isBlank()) return emptyList()
        val lines = input.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<SafeBlock>()
        val paragraphLines = mutableListOf<String>()
        val listItems = mutableListOf<List<SafeInline>>()
        var idx = 0

        while (idx < lines.size) {
            val trimmed = lines[idx].trim()
            val fence = FENCE_RE.matchEntire(trimmed)
            if (fence != null) {
                flushParagraph(paragraphLines, blocks)
                flushList(listItems, blocks)
                idx = consumeCodeBlock(lines, idx + 1, fence.groupValues[1].ifEmpty { null }, blocks)
            } else if (trimmed.isEmpty()) {
                flushParagraph(paragraphLines, blocks)
                flushList(listItems, blocks)
                idx++
            } else {
                idx = consumeLine(trimmed, paragraphLines, listItems, blocks, idx)
            }
        }
        flushParagraph(paragraphLines, blocks)
        flushList(listItems, blocks)
        return blocks
    }

    private fun consumeLine(
        trimmed: String,
        paragraphLines: MutableList<String>,
        listItems: MutableList<List<SafeInline>>,
        blocks: MutableList<SafeBlock>,
        idx: Int,
    ): Int {
        val heading = HEADING_RE.matchEntire(trimmed)
        val list = LIST_ITEM_RE.matchEntire(trimmed)
        when {
            heading != null -> {
                flushParagraph(paragraphLines, blocks)
                flushList(listItems, blocks)
                blocks += SafeBlock.Heading(heading.groupValues[1].length, parseInlines(heading.groupValues[2].trim()))
            }
            list != null -> {
                flushParagraph(paragraphLines, blocks)
                listItems += parseInlines(list.groupValues[1].trim())
            }
            else -> {
                flushList(listItems, blocks)
                paragraphLines += trimmed
            }
        }
        return idx + 1
    }

    private fun consumeCodeBlock(
        lines: List<String>,
        startIdx: Int,
        language: String?,
        blocks: MutableList<SafeBlock>,
    ): Int {
        val codeLines = mutableListOf<String>()
        var idx = startIdx
        while (idx < lines.size) {
            if (lines[idx].trim() == "```") {
                idx++
                break
            }
            codeLines += lines[idx]
            idx++
        }
        blocks += SafeBlock.CodeBlock(language = language, code = codeLines.joinToString("\n"))
        return idx
    }

    private fun flushParagraph(
        paragraphLines: MutableList<String>,
        blocks: MutableList<SafeBlock>,
    ) {
        if (paragraphLines.isEmpty()) return
        val joined = paragraphLines.joinToString(" ").trim()
        paragraphLines.clear()
        if (joined.isNotEmpty()) {
            blocks += SafeBlock.Paragraph(parseInlines(joined))
        }
    }

    private fun flushList(
        listItems: MutableList<List<SafeInline>>,
        blocks: MutableList<SafeBlock>,
    ) {
        if (listItems.isEmpty()) return
        blocks += SafeBlock.BulletList(listItems.toList())
        listItems.clear()
    }

    internal fun parseInlines(
        input: String,
        depth: Int = 0,
    ): List<SafeInline> {
        val out = mutableListOf<SafeInline>()
        val parenMemo = mutableMapOf<Int, Int>()
        var i = 0
        while (i < input.length) {
            val next =
                tryParseInlineCode(input, i, out)
                    ?: tryParseLink(input, i, parenMemo, out)
                    ?: tryParseBold(input, i, depth, out)
            if (next != null) {
                i = next
            } else {
                appendText(out, input[i].toString())
                i++
            }
        }
        return out
    }

    private fun tryParseInlineCode(
        input: String,
        start: Int,
        out: MutableList<SafeInline>,
    ): Int? {
        if (input[start] != '`') return null
        val end = input.indexOf('`', start + 1)
        if (end <= start + 1) return null
        out += SafeInline.Code(input.substring(start + 1, end))
        return end + 1
    }

    private fun tryParseLink(
        input: String,
        start: Int,
        parenMemo: MutableMap<Int, Int>,
        out: MutableList<SafeInline>,
    ): Int? {
        if (input[start] != '[') return null
        val closeBracket = input.indexOf(']', start + 1)
        if (closeBracket <= start || closeBracket + 1 >= input.length || input[closeBracket + 1] != '(') {
            return null
        }
        val closeParen = findMatchingParen(input, closeBracket + 1, parenMemo)
        if (closeParen <= closeBracket + 1) return null
        val label = input.substring(start + 1, closeBracket)
        val rawUrl = input.substring(closeBracket + 2, closeParen).trim()
        val safeHref = normalizeSafeHttpUrl(rawUrl)
        if (safeHref != null) {
            out += SafeInline.Link(label = label.ifEmpty { safeHref }, href = safeHref)
        } else if (label.isNotEmpty()) {
            appendText(out, label)
        }
        return closeParen + 1
    }

    private fun tryParseBold(
        input: String,
        start: Int,
        depth: Int,
        out: MutableList<SafeInline>,
    ): Int? {
        val isBoldStart =
            depth < MAX_INLINE_DEPTH &&
                input[start] == '*' &&
                start + 1 < input.length &&
                input[start + 1] == '*'
        if (!isBoldStart) return null
        val end = input.indexOf("**", start + 2)
        if (end <= start + 2) return null
        val children = parseInlines(input.substring(start + 2, end), depth + 1)
        if (children.isNotEmpty()) {
            out += SafeInline.Bold(children)
        }
        return end + 2
    }

    private fun findMatchingParen(
        input: String,
        openIndex: Int,
        memo: MutableMap<Int, Int>,
    ): Int {
        memo[openIndex]?.let { return it }
        val limit = minOf(input.length, openIndex + MAX_URL_LENGTH + 2)
        var depth = 0
        var matched = -1
        for (idx in openIndex until limit) {
            val ch = input[idx]
            if (ch == '(') {
                depth++
            } else if (ch == ')') {
                depth--
                if (depth == 0) {
                    matched = idx
                    break
                }
            } else if (ch == '\n') {
                break
            }
        }
        memo[openIndex] = matched
        return matched
    }

    private fun appendText(
        out: MutableList<SafeInline>,
        text: String,
    ) {
        if (text.isEmpty()) return
        val last = out.lastOrNull()
        if (last is SafeInline.Text) {
            out[out.lastIndex] = SafeInline.Text(last.text + text)
        } else {
            out += SafeInline.Text(text)
        }
    }

    fun extractSafeLinks(blocks: List<SafeBlock>): List<String> {
        val links = mutableListOf<String>()
        blocks.forEach { block ->
            when (block) {
                is SafeBlock.Heading -> collectLinks(block.inlines, links)
                is SafeBlock.Paragraph -> collectLinks(block.inlines, links)
                is SafeBlock.BulletList -> block.items.forEach { collectLinks(it, links) }
                is SafeBlock.CodeBlock -> Unit
            }
        }
        return links
    }

    private fun collectLinks(
        inlines: List<SafeInline>,
        out: MutableList<String>,
    ) {
        inlines.forEach { inline ->
            when (inline) {
                is SafeInline.Link -> out += inline.href
                is SafeInline.Bold -> collectLinks(inline.children, out)
                is SafeInline.Text, is SafeInline.Code -> Unit
            }
        }
    }

    fun extractPlainText(blocks: List<SafeBlock>): String =
        blocks.joinToString("\n") { block ->
            when (block) {
                is SafeBlock.Heading -> flattenInlines(block.inlines)
                is SafeBlock.Paragraph -> flattenInlines(block.inlines)
                is SafeBlock.BulletList -> block.items.joinToString("\n") { flattenInlines(it) }
                is SafeBlock.CodeBlock -> block.code
            }
        }

    private fun flattenInlines(inlines: List<SafeInline>): String =
        inlines.joinToString("") { inline ->
            when (inline) {
                is SafeInline.Text -> inline.text
                is SafeInline.Code -> inline.code
                is SafeInline.Link -> inline.label
                is SafeInline.Bold -> flattenInlines(inline.children)
            }
        }
}
