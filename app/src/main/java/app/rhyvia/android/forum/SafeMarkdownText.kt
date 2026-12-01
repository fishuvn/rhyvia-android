package app.rhyvia.android.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.model.SafeBlock
import app.rhyvia.android.core.model.SafeInline
import app.rhyvia.android.core.model.SafeMarkdownParser

/**
 * Pure native Compose Markdown renderer (zero WebView, zero raw HTML execution).
 * All external URLs are re-validated through `SafeMarkdownParser.normalizeSafeHttpUrl` before dispatch.
 */
@Composable
fun SafeMarkdownBody(
    markdown: String,
    modifier: Modifier = Modifier,
    onOpenSafeUrl: ((String) -> Unit)? = null,
) {
    val blocks = remember(markdown) { SafeMarkdownParser.parse(markdown) }
    val uriHandler = LocalUriHandler.current
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val safeLauncher: (String) -> Unit = { rawUrl ->
        val safeUrl = SafeMarkdownParser.normalizeSafeHttpUrl(rawUrl)
        if (safeUrl != null) {
            if (onOpenSafeUrl != null) {
                onOpenSafeUrl(safeUrl)
            } else {
                runCatching { uriHandler.openUri(safeUrl) }
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        blocks.forEach { block ->
            RenderSafeBlock(
                block = block,
                linkColor = linkColor,
                codeBg = codeBg,
                onOpenSafeUrl = safeLauncher,
            )
        }
    }
}

@Composable
private fun RenderSafeBlock(
    block: SafeBlock,
    linkColor: Color,
    codeBg: Color,
    onOpenSafeUrl: (String) -> Unit,
) {
    when (block) {
        is SafeBlock.Heading -> {
            val style =
                when (block.level) {
                    1 -> MaterialTheme.typography.titleLarge
                    2 -> MaterialTheme.typography.titleMedium
                    else -> MaterialTheme.typography.titleSmall
                }
            Text(
                text = buildSafeAnnotatedString(block.inlines, linkColor, codeBg, onOpenSafeUrl),
                style = style,
                fontWeight = FontWeight.Bold,
            )
        }
        is SafeBlock.Paragraph ->
            Text(
                text = buildSafeAnnotatedString(block.inlines, linkColor, codeBg, onOpenSafeUrl),
                style = MaterialTheme.typography.bodyMedium,
            )
        is SafeBlock.BulletList ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                block.items.forEach { itemInlines ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = "•", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = buildSafeAnnotatedString(itemInlines, linkColor, codeBg, onOpenSafeUrl),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        is SafeBlock.CodeBlock ->
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(codeBg, RoundedCornerShape(8.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
            ) {
                if (!block.language.isNullOrBlank()) {
                    Text(
                        text = block.language.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = block.code,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
    }
}

private fun buildSafeAnnotatedString(
    inlines: List<SafeInline>,
    linkColor: Color,
    codeBg: Color,
    onOpenSafeUrl: (String) -> Unit,
): AnnotatedString =
    buildAnnotatedString {
        appendInlines(inlines, linkColor, codeBg, onOpenSafeUrl)
    }

private fun AnnotatedString.Builder.appendInlines(
    inlines: List<SafeInline>,
    linkColor: Color,
    codeBg: Color,
    onOpenSafeUrl: (String) -> Unit,
) {
    inlines.forEach { inline ->
        when (inline) {
            is SafeInline.Text -> append(inline.text)
            is SafeInline.Code ->
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) {
                    append(inline.code)
                }
            is SafeInline.Bold ->
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    appendInlines(inline.children, linkColor, codeBg, onOpenSafeUrl)
                }
            is SafeInline.Link -> {
                val safeHref = SafeMarkdownParser.normalizeSafeHttpUrl(inline.href)
                if (safeHref != null) {
                    val annotation =
                        LinkAnnotation.Url(
                            url = safeHref,
                            styles =
                                TextLinkStyles(
                                    style =
                                        SpanStyle(
                                            color = linkColor,
                                            textDecoration = TextDecoration.Underline,
                                        ),
                                ),
                            linkInteractionListener = { onOpenSafeUrl(safeHref) },
                        )
                    withLink(annotation) { append(inline.label) }
                } else {
                    append(inline.label)
                }
            }
        }
    }
}
