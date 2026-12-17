package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.LocalFontRepository
import me.thenano.yamibo.yamibo_app.components.font.getFontFamily
import me.thenano.yamibo.yamibo_app.LocalNovelReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.components.text.rememberConvertedText
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.IInAppLinkResolvingScreen
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.looksLikeSupportedYamiboInAppLink
import me.thenano.yamibo.yamibo_app.repository.FontRepository
import me.thenano.yamibo.yamibo_app.repository.settings.NovelReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkContext
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.theme.contrastAgainst
import me.thenano.yamibo.yamibo_app.components.theme.ensureContrastOn
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.thread.reader.debug.DebugRecomposeProbe
import me.thenano.yamibo.yamibo_app.thread.reader.debug.isThreadReaderPerfDebugEnabled
import me.thenano.yamibo.yamibo_app.util.normalizeImageUrl
import me.thenano.yamibo.yamibo_app.util.rememberImageRequest
import me.thenano.yamibo.yamibo_app.util.state
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView

internal fun normalizeHtmlBlocks(rawBlocks: List<HtmlBlock>): List<HtmlBlock> {
    val maxMergedTextLength = 320
    val mergedBlocks = mutableListOf<HtmlBlock>()
    var pending: HtmlBlock.Text? = null
    var builder: AnnotatedString.Builder? = null
    var lastChar: Char? = null
    val rubies = mutableListOf<HtmlBlock.RubyText>()
    val paragraphs = mutableListOf<Int>()

    fun flushPendingText() {
        val first = pending ?: return
        val combined = builder
        if (combined == null) {
            if (first.annotatedString.isNotEmpty()) mergedBlocks += first
        } else if (combined.length > 0) {
            mergedBlocks += first.copy(
                annotatedString = combined.toAnnotatedString(),
                rubies = rubies.toList(),
                paragraphStartOffsets = paragraphs.toList(),
            )
        }
        pending = null
        builder = null
        lastChar = null
        rubies.clear()
        paragraphs.clear()
    }

    fun appendTextBlock(block: HtmlBlock.Text) {
        val first = pending
        val pendingLength = builder?.length ?: first?.annotatedString?.length ?: 0
        if (first == null || first.textAlign != block.textAlign ||
            (pendingLength > 0 && pendingLength + block.annotatedString.length > maxMergedTextLength)
        ) {
            flushPendingText()
            pending = block
            lastChar = block.annotatedString.lastOrNull()
            return
        }

        val combined = builder ?: AnnotatedString.Builder(first.annotatedString).also {
            builder = it
            rubies.addAll(first.rubies)
            paragraphs.addAll(first.paragraphStartOffsets)
        }
        val next = block.annotatedString
        if (pendingLength > 0 && lastChar != '\n' && next.firstOrNull() != '\n') {
            combined.append('\n')
            lastChar = '\n'
        }
        val offset = combined.length
        combined.append(next)
        if (next.isNotEmpty()) lastChar = next.last()
        block.rubies.forEach { rubies += it.copy(start = it.start + offset, end = it.end + offset) }
        block.paragraphStartOffsets.forEach { paragraphs += it + offset }
    }

    fun appendLongTextBlock(block: HtmlBlock.Text) {
        val chunkStarts = mutableListOf(0)
        val text = block.annotatedString.text
        var start = 0
        while (start < text.length) {
            val preferredEnd = (start + maxMergedTextLength).coerceAtMost(text.length)
            val end = if (preferredEnd < text.length) {
                val minimum = start + maxMergedTextLength / 3
                var newline = preferredEnd
                while (newline > minimum && text[newline] != '\n') newline--
                if (newline > minimum) newline + 1 else preferredEnd
            } else {
                preferredEnd
            }
            if (end < text.length) chunkStarts += end
            start = end
        }

        fun chunkIndex(offset: Int): Int {
            val result = chunkStarts.binarySearch(offset)
            return if (result >= 0) result else -result - 2
        }
        val paragraphsByChunk = block.paragraphStartOffsets.groupBy(::chunkIndex)
        val hasEmptyRuby = block.rubies.any { it.start >= it.end }
        val rubiesByChunk = if (hasEmptyRuby) emptyMap() else block.rubies.groupBy { chunkIndex(it.start) }
        chunkStarts.forEachIndexed { index, chunkStart ->
            val end = chunkStarts.getOrNull(index + 1) ?: text.length
            val candidates = if (hasEmptyRuby) block.rubies else rubiesByChunk[index].orEmpty()
            val chunkRubies = candidates.mapNotNull { ruby ->
                if (ruby.start >= chunkStart && ruby.end <= end) ruby.copy(start = ruby.start - chunkStart, end = ruby.end - chunkStart)
                else null
            }
            appendTextBlock(block.copy(
                annotatedString = block.annotatedString.subSequence(chunkStart, end),
                rubies = chunkRubies,
                paragraphStartOffsets = paragraphsByChunk[index].orEmpty().mapNotNull {
                    if (it < end) it - chunkStart else null
                },
                anchorId = if (chunkStart == 0) block.anchorId else "${block.anchorId}-$chunkStart",
            ))
        }
    }

    rawBlocks.forEachIndexed { index, block ->
        if (block is HtmlBlock.Text) {
            if (block.annotatedString.text.isBlank()) {
                val prev = rawBlocks.getOrNull(index - 1)
                val next = rawBlocks.getOrNull(index + 1)
                if (prev is HtmlBlock.Image || next is HtmlBlock.Image ||
                    prev is HtmlBlock.Attachment || next is HtmlBlock.Attachment
                ) return@forEachIndexed
            }
            if (block.annotatedString.length <= maxMergedTextLength) appendTextBlock(block)
            else appendLongTextBlock(block)
        } else {
            flushPendingText()
            mergedBlocks += block
        }
    }
    flushPendingText()

    return mergedBlocks
}

private data class LinkMenuState(
    val url: String,
    val linkText: String,
    val canOpenInApp: Boolean,
)

private const val SPOILER_ANNOTATION_TAG = "YAMIBO_SPOILER"

private fun applyThemedLinkStyle(text: AnnotatedString, linkColor: Color): AnnotatedString {
    val links = text.getStringAnnotations("URL", 0, text.length)
    if (links.isEmpty()) return text
    val builder = AnnotatedString.Builder(text)
    links.forEach { link ->
        builder.addStyle(
            SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
            link.start,
            link.end,
        )
    }
    return builder.toAnnotatedString()
}

private fun applySpoilerAnnotations(
    text: AnnotatedString,
    revealedKeys: Set<String>,
    defaultTextColor: Color,
): AnnotatedString {
    val spoilerRanges = findSpoilerRanges(text)
    if (spoilerRanges.isEmpty()) return text

    val builder = AnnotatedString.Builder(text)
    spoilerRanges.forEach { range ->
        val key = spoilerKey(range.start, range.end)
        builder.addStringAnnotation(SPOILER_ANNOTATION_TAG, key, range.start, range.end)
        if (key in revealedKeys) {
            builder.addStyle(
                SpanStyle(color = defaultTextColor.ensureContrastOn(range.background, 4.5)),
                range.start,
                range.end,
            )
        }
    }
    return builder.toAnnotatedString()
}

private data class SpoilerRange(
    val start: Int,
    val end: Int,
    val background: Color,
)

private fun findSpoilerRanges(text: AnnotatedString): List<SpoilerRange> {
    if (text.spanStyles.none { it.start < it.end && it.item.background != Color.Unspecified }) return emptyList()
    val directRanges = text.spanStyles.mapNotNull { range ->
        val color = range.item.color
        val background = range.item.background
        if (
            range.start < range.end &&
            color != Color.Unspecified &&
            background != Color.Unspecified &&
            color.isVisuallySameAs(background)
        ) {
            SpoilerRange(range.start, range.end, background)
        } else {
            null
        }
    }

    val colorRanges = text.spanStyles.filter { it.item.color != Color.Unspecified && it.start < it.end }
    val backgroundRanges = text.spanStyles.filter { it.item.background != Color.Unspecified && it.start < it.end }
    val overlapRanges = colorRanges.flatMap { colorRange ->
        backgroundRanges.mapNotNull { backgroundRange ->
            if (!colorRange.item.color.isVisuallySameAs(backgroundRange.item.background)) {
                return@mapNotNull null
            }
            val start = maxOf(colorRange.start, backgroundRange.start)
            val end = minOf(colorRange.end, backgroundRange.end)
            if (start < end) SpoilerRange(start, end, backgroundRange.item.background) else null
        }
    }

    return (directRanges + overlapRanges)
        .distinctBy { spoilerKey(it.start, it.end) }
        .sortedWith(compareBy<SpoilerRange> { it.start }.thenBy { it.end })
}

private fun spoilerKey(start: Int, end: Int): String = "$start:$end"

private fun Color.isVisuallySameAs(other: Color): Boolean {
    return alpha > 0.01f &&
        other.alpha > 0.01f &&
        kotlin.math.abs(red - other.red) < 0.015f &&
        kotlin.math.abs(green - other.green) < 0.015f &&
        kotlin.math.abs(blue - other.blue) < 0.015f
}

private fun AnnotatedString.adjustDarkText(defaultText: Color, pageBackground: Color): AnnotatedString {
    val styles = spanStyles.filter { it.item.color != Color.Unspecified || it.item.background != Color.Unspecified }
    if (styles.isEmpty()) return this
    var builder: AnnotatedString.Builder? = null
    // Foreground and background can come from different, nested HTML elements.
    styles.flatMap { listOf(it.start, it.end) }.distinct().sorted().zipWithNext { start, end ->
        val foreground = styles.lastOrNull { it.start <= start && it.end >= end && it.item.color != Color.Unspecified }?.item?.color
        val background = styles.lastOrNull { it.start <= start && it.end >= end && it.item.background != Color.Unspecified }?.item?.background
        val text = foreground ?: defaultText
        val adjusted = when {
            background != null && foreground?.isVisuallySameAs(background) == true -> text // Tap-to-reveal spoiler
            background != null -> text.ensureContrastOn(background.compositeOver(pageBackground), 4.5)
            text.red <= 0.2f && text.green <= 0.2f && text.blue <= 0.2f && text.alpha > 0f -> Color.White.copy(alpha = 0.9f)
            foreground != null && text.alpha > 0f && text.contrastAgainst(pageBackground) < 3.0 ->
                lerp(text, Color.White.copy(alpha = text.alpha), 0.45f)
            else -> text
        }
        if (adjusted != text) {
            val adjustedText = builder ?: AnnotatedString.Builder(this).also { builder = it }
            adjustedText.addStyle(SpanStyle(color = adjusted), start, end)
        }
    }
    return builder?.toAnnotatedString() ?: this
}

internal fun htmlTextLineHeight(
    baseFontSizeSp: Float,
    lineSpacing: Float,
    text: AnnotatedString,
    hasRuby: Boolean = false,
): TextUnit {
    var largestFontSizeSp = baseFontSizeSp
    for (span in text.spanStyles) {
        val size = span.item.fontSize.toAbsoluteSpOrNull(baseFontSizeSp) ?: continue
        if (span.start >= span.end || size <= largestFontSizeSp) continue
        // A fixed height stretches every ordinary line in a mixed-size paragraph.
        // Let the platform measure each line if an inline heading exceeds the normal line box.
        if (!hasRuby && size > baseFontSizeSp * lineSpacing && span.end - span.start < text.length) {
            return TextUnit.Unspecified
        }
        largestFontSizeSp = size
    }
    return (largestFontSizeSp * maxOf(lineSpacing, if (hasRuby) 2.15f else 1.2f)).sp
}

private fun TextUnit.toAbsoluteSpOrNull(baseFontSizeSp: Float): Float? {
    return when (type) {
        TextUnitType.Sp -> value
        TextUnitType.Em -> value * baseFontSizeSp
        else -> null
    }
}

private fun String.isHtmlBlankText(): Boolean {
    return all { it.isWhitespace() || it == '\u3000' }
}

internal fun applyFirstLineIndent(
    block: HtmlBlock.Text,
    enabled: Boolean,
    indentChars: Float,
): HtmlBlock.Text {
    val text = block.annotatedString
    if (!enabled || text.isEmpty() || block.paragraphStartOffsets.isEmpty()) return block

    // Transform only the display copy; source offsets remain stable for progress and pagination.
    val removed = BooleanArray(text.length)
    block.paragraphStartOffsets.forEach { start ->
        var end = start
        while (end in text.indices && text[end] != '\n' && text[end] != '\r' && text[end].isWhitespace()) {
            removed[end++] = true
        }
    }
    val offsets = IntArray(text.length + 1)
    val builder = AnnotatedString.Builder()
    var start = 0
    while (start < text.length) {
        var end = start + 1
        while (end < text.length && removed[end] == removed[start]) end++
        for (index in start until end) {
            offsets[index + 1] = offsets[index] + if (removed[index]) 0 else 1
        }
        if (!removed[start]) builder.append(text.subSequence(start, end))
        start = end
    }
    val normalized = builder.toAnnotatedString()
    val starts = block.paragraphStartOffsets.map { offsets[it] }.distinct()
    val width = if (indentChars.isFinite()) indentChars.coerceIn(0f, 8f) else 2f
    val insertions = starts.filter { width > 0f && it < normalized.length && normalized[it] != '\n' }
    val styled = AnnotatedString.Builder()
    var cursor = 0
    insertions.forEach { paragraphStart ->
        if (cursor < paragraphStart) styled.append(normalized.subSequence(cursor, paragraphStart))
        // A zero-height inline spacer changes horizontal layout only. ParagraphStyle ranges
        // split Compose paragraphs and can add empty lines around existing newline separators.
        styled.appendInlineContent(FIRST_LINE_INDENT_ID, "\u00a0")
        styled.addStringAnnotation(FIRST_LINE_INDENT_ID, width.toString(), styled.length - 1, styled.length)
        cursor = paragraphStart
    }
    styled.append(normalized.subSequence(cursor, normalized.length))
    fun displayStart(offset: Int) = offsets[offset] + insertions.count { it <= offsets[offset] }
    fun displayEnd(offset: Int) = offsets[offset] + insertions.count { it < offsets[offset] }
    return block.copy(
        annotatedString = styled.toAnnotatedString(),
        paragraphStartOffsets = starts.map { start -> start + insertions.count { it < start } },
        rubies = block.rubies.filter { it.start >= 0 && it.end <= text.length && it.start < it.end }
            .map { it.copy(start = displayStart(it.start), end = displayEnd(it.end)) },
    )
}

private const val FIRST_LINE_INDENT_ID = "reader-first-line-indent"

internal fun firstLineIndentPlaceholders(text: AnnotatedString): List<AnnotatedString.Range<Placeholder>> =
    text.getStringAnnotations(FIRST_LINE_INDENT_ID, 0, text.length).map { range ->
        AnnotatedString.Range(
            Placeholder(range.item.toFloat().em, 0.em, PlaceholderVerticalAlign.AboveBaseline),
            range.start,
            range.end,
        )
    }

private fun firstLineIndentContent(text: AnnotatedString): Map<String, InlineTextContent> =
    firstLineIndentPlaceholders(text).firstOrNull()?.let {
        mapOf(FIRST_LINE_INDENT_ID to InlineTextContent(it.item) {})
    }.orEmpty()

@Composable
fun HtmlRenderer(
    html: String,
    tid: ThreadId? = null,
    linkContext: InAppLinkContext = InAppLinkContext(currentTid = tid),
    @Suppress("ModifierParameter") modifier: Modifier = Modifier,
    onImageSuccess: ((String) -> Unit)? = null,
    onImageError: ((String, String) -> Unit)? = null,
    onImageReload: ((String) -> Unit)? = null,
    imageErrorMessageFor: ((String) -> String?)? = null,
    imageRetryKeyFor: ((String) -> Int)? = null,
    imageHasLoadedFor: ((String) -> Boolean)? = null,
    imageCachedHeightFor: ((String) -> Int?)? = null,
    imagePlaceholderAspectRatioFor: ((String) -> Float?)? = null,
    maxImageHeight: Dp? = null,
    onImageHeightChanged: ((String, Int) -> Unit)? = null,
    onImageAspectRatioChanged: ((String, Float) -> Unit)? = null,
) {
    if (isThreadReaderPerfDebugEnabled()) {
        DebugRecomposeProbe("HtmlRenderer", html.hashCode().toString())
    }
    val convertedHtml = rememberConvertedText(html, isHtml = true)
    val blocks = remember(convertedHtml) {
        normalizeHtmlBlocks(HtmlParser.parseHtml(convertedHtml))
    }
    HtmlBlocksRenderer(
        blocks = blocks,
        tid = tid,
        linkContext = linkContext,
        modifier = modifier,
        onImageSuccess = onImageSuccess,
        onImageError = onImageError,
        onImageReload = onImageReload,
        imageErrorMessageFor = imageErrorMessageFor,
        imageRetryKeyFor = imageRetryKeyFor,
        imageHasLoadedFor = imageHasLoadedFor,
        imageCachedHeightFor = imageCachedHeightFor,
        imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
        maxImageHeight = maxImageHeight,
        onImageHeightChanged = onImageHeightChanged,
        onImageAspectRatioChanged = onImageAspectRatioChanged,
    )
}

private data class HtmlTextSettings(
    val fontSize: Int,
    val lineSpacing: Float,
    val defaultBold: Boolean,
    val defaultItalic: Boolean,
    val firstLineIndent: Boolean,
    val firstLineIndentChars: Float,
    val fontFamily: FontFamily,
) {
    val fontWeight: FontWeight get() = if (defaultBold) FontWeight.Bold else FontWeight.Normal
    val fontStyle: FontStyle get() = if (defaultItalic) FontStyle.Italic else FontStyle.Normal
}

private class ReaderPostSettings(
    val repository: NovelReaderSettingsRepository,
    val fontRepository: FontRepository,
    val width: State<Float>,
    val text: State<HtmlTextSettings>,
)

private val LocalReaderPostSettings = compositionLocalOf<ReaderPostSettings?> { null }

@Composable
private fun readerFontFamily(repository: FontRepository, fontId: String): FontFamily =
    remember(repository, fontId) { repository.getFontFamily(fontId) ?: HtmlDefaultFontFamily }

@Composable
internal fun readerPostSettingsProvider(
    repository: NovelReaderSettingsRepository,
    contentWidthFraction: Float,
    fontSize: Int,
    lineSpacing: Float,
    firstLineIndent: Boolean,
    firstLineIndentChars: Float,
    readerFontId: String,
): ProvidedValue<*> {
    val fontRepository = LocalFontRepository.current
    val width = rememberUpdatedState(contentWidthFraction)
    val text = rememberUpdatedState(HtmlTextSettings(
        fontSize = fontSize,
        lineSpacing = lineSpacing,
        defaultBold = repository.defaultBold.state(),
        defaultItalic = repository.defaultItalic.state(),
        firstLineIndent = firstLineIndent,
        firstLineIndentChars = firstLineIndentChars,
        fontFamily = readerFontFamily(fontRepository, readerFontId),
    ))
    // Only consumers of the changed state are invalidated when width or typography changes.
    val settings = remember(repository, fontRepository) {
        ReaderPostSettings(repository, fontRepository, width, text)
    }
    return LocalReaderPostSettings provides settings
}

@Composable
internal fun readerPostContentWidth(): Float {
    val repository = LocalNovelReaderSettingsRepository.current
    val shared = LocalReaderPostSettings.current
    return if (shared != null && shared.repository === repository) shared.width.value
    else repository.contentWidthFraction.state()
}

@Composable
private fun readerTextSettings(): HtmlTextSettings {
    val settings = LocalNovelReaderSettingsRepository.current
    val fontRepository = LocalFontRepository.current
    val shared = LocalReaderPostSettings.current
    if (shared != null && shared.repository === settings && shared.fontRepository === fontRepository) {
        return shared.text.value
    }
    return HtmlTextSettings(
        fontSize = settings.fontSize.state(),
        lineSpacing = settings.lineSpacing.state(),
        defaultBold = settings.defaultBold.state(),
        defaultItalic = settings.defaultItalic.state(),
        firstLineIndent = settings.firstLineIndent.state(),
        firstLineIndentChars = settings.firstLineIndentChars.state(),
        fontFamily = readerFontFamily(fontRepository, settings.readerFontId.state()),
    )
}

@Composable
fun HtmlBlocksRenderer(
    blocks: List<HtmlBlock>,
    tid: ThreadId? = null,
    linkContext: InAppLinkContext = InAppLinkContext(currentTid = tid),
    @Suppress("ModifierParameter") modifier: Modifier = Modifier,
    onImageSuccess: ((String) -> Unit)? = null,
    onImageError: ((String, String) -> Unit)? = null,
    onImageReload: ((String) -> Unit)? = null,
    imageErrorMessageFor: ((String) -> String?)? = null,
    imageRetryKeyFor: ((String) -> Int)? = null,
    imageHasLoadedFor: ((String) -> Boolean)? = null,
    imageCachedHeightFor: ((String) -> Int?)? = null,
    imagePlaceholderAspectRatioFor: ((String) -> Float?)? = null,
    maxImageHeight: Dp? = null,
    onImageHeightChanged: ((String, Int) -> Unit)? = null,
    onImageAspectRatioChanged: ((String, Float) -> Unit)? = null,
) {
    val hasSelectableText = remember(blocks) { blocks.any { it is HtmlBlock.Text } }
    val usesReaderText = hasSelectableText || remember(blocks) {
        blocks.any { it is HtmlBlock.Quote || it is HtmlBlock.Collapse || it is HtmlBlock.Locked || it is HtmlBlock.Table }
    }
    val textSettings = if (usesReaderText) readerTextSettings() else null
    val content: @Composable () -> Unit = {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(0.dp)) {
            blocks.forEach { block ->
                HtmlBlockRenderer(
                    textSettings = textSettings,
                    block = block,
                    tid = tid,
                    linkContext = linkContext,
                    onImageSuccess = onImageSuccess,
                    onImageError = onImageError,
                    onImageReload = onImageReload,
                    imageErrorMessageFor = imageErrorMessageFor,
                    imageRetryKeyFor = imageRetryKeyFor,
                    imageHasLoadedFor = imageHasLoadedFor,
                    imageCachedHeightFor = imageCachedHeightFor,
                    imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                    maxImageHeight = maxImageHeight,
                    onImageHeightChanged = onImageHeightChanged,
                    onImageAspectRatioChanged = onImageAspectRatioChanged,
                )
            }
        }
    }
    if (hasSelectableText) {
        SelectionContainer {
            content()
        }
    } else {
        content()
    }
}

@Composable
private fun RubyTextBlock(
    text: AnnotatedString,
    rubies: List<HtmlBlock.RubyText>,
    textAlign: TextAlign,
    fontFamily: FontFamily,
    fontSizeSp: Float,
    lineHeightSp: Float,
    textColor: Color,
    fontWeight: FontWeight,
    fontStyle: FontStyle,
    modifier: Modifier = Modifier,
    onTextLayout: (TextLayoutResult) -> Unit,
) {
    val inlineLayout = remember(text, rubies) {
        buildRubyInlineLayout(text, rubies)
    }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val rubyFontSizeSp = fontSizeSp * 0.72f
    val baseStyle = remember(fontFamily, fontSizeSp, textColor, fontWeight, fontStyle) {
        TextStyle(
            color = textColor,
            fontFamily = fontFamily,
            fontSize = fontSizeSp.sp,
            lineHeight = fontSizeSp.sp,
            fontWeight = fontWeight,
            fontStyle = fontStyle,
        )
    }
    val rubyStyle = remember(fontFamily, rubyFontSizeSp, textColor, fontWeight, fontStyle) {
        TextStyle(
            color = textColor,
            fontFamily = fontFamily,
            fontSize = rubyFontSizeSp.sp,
            lineHeight = rubyFontSizeSp.sp,
            fontWeight = fontWeight,
            fontStyle = fontStyle,
        )
    }

    BoxWithConstraints(modifier = modifier) {
        val maxWidthPx = with(density) { maxWidth.roundToPx() }
        val horizontalPaddingPx = with(density) { 4.dp.roundToPx() }
        val lineHeightPx = with(density) { lineHeightSp.sp.roundToPx() }
        val inlineContent = remember(
            inlineLayout.contents,
            textMeasurer,
            baseStyle,
            rubyStyle,
            lineHeightSp,
            maxWidthPx,
            horizontalPaddingPx,
            lineHeightPx,
        ) {
            inlineLayout.contents.associate { content ->
                val baseLayout = textMeasurer.measure(
                    text = content.baseText,
                    style = baseStyle,
                    softWrap = false,
                    maxLines = 1,
                )
                val rubyWidthPx = textMeasurer.measure(
                    text = content.rubyText,
                    style = rubyStyle,
                    softWrap = false,
                    maxLines = 1,
                ).size.width
                val widthPx = (maxOf(baseLayout.size.width, rubyWidthPx) + horizontalPaddingPx)
                    .coerceAtMost(maxWidthPx)
                val widthSp = with(density) { widthPx.toSp() }
                val baseTop = with(density) {
                    (lineHeightPx - baseLayout.firstBaseline).coerceAtLeast(0f).toDp()
                }

                content.id to InlineTextContent(
                    placeholder = Placeholder(
                        width = widthSp,
                        height = lineHeightSp.sp,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.AboveBaseline,
                    ),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Text(
                            text = content.rubyText,
                            style = rubyStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                        Text(
                            text = content.baseText,
                            style = baseStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(y = baseTop),
                        )
                    }
                }
            }
        }

        Text(
            text = inlineLayout.text,
            style = TextStyle(
                color = textColor,
                fontFamily = fontFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = lineHeightSp.sp,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                textAlign = textAlign,
            ),
            modifier = Modifier.fillMaxWidth(),
            inlineContent = inlineContent + firstLineIndentContent(inlineLayout.text),
            onTextLayout = onTextLayout,
        )
    }
}

@Composable
private fun HtmlBlockRenderer(
    block: HtmlBlock,
    tid: ThreadId? = null,
    linkContext: InAppLinkContext = InAppLinkContext(currentTid = tid),
    onImageSuccess: ((String) -> Unit)? = null,
    onImageError: ((String, String) -> Unit)? = null,
    onImageReload: ((String) -> Unit)? = null,
    imageErrorMessageFor: ((String) -> String?)? = null,
    imageRetryKeyFor: ((String) -> Int)? = null,
    imageHasLoadedFor: ((String) -> Boolean)? = null,
    imageCachedHeightFor: ((String) -> Int?)? = null,
    imagePlaceholderAspectRatioFor: ((String) -> Float?)? = null,
    maxImageHeight: Dp? = null,
    onImageHeightChanged: ((String, Int) -> Unit)? = null,
    onImageAspectRatioChanged: ((String, Float) -> Unit)? = null,
    textSettings: HtmlTextSettings?,
) {
    if (isThreadReaderPerfDebugEnabled()) {
        DebugRecomposeProbe("HtmlBlockRenderer", "${block::class.simpleName}:${block.hashCode()}")
    }
    val colors = YamiboTheme.colors
    val isDarkTheme = (colors.creamBackground.red + colors.creamBackground.green + colors.creamBackground.blue) < 1.5f

    val adjustAnnotatedString: @Composable (AnnotatedString) -> AnnotatedString = { input ->
        remember(input, colors.htmlTextDark, colors.creamBackground) {
            if (isDarkTheme) input.adjustDarkText(colors.htmlTextDark, colors.creamBackground) else input
        }
    }

    when (block) {
        is HtmlBlock.Text -> {
            val settings = textSettings ?: readerTextSettings()
            val fontSize = settings.fontSize
            val lineSpacing = settings.lineSpacing
            val firstLineIndent = settings.firstLineIndent
            val firstLineIndentChars = settings.firstLineIndentChars
            val navigator = LocalNavigator.current
            var showLongPressMenu by remember { mutableStateOf<LinkMenuState?>(null) }
            var revealedSpoilerKeys by remember(block.anchorId, block.annotatedString.text) {
                mutableStateOf(emptySet<String>())
            }
            val displayBlock = remember(block, firstLineIndent, firstLineIndentChars) {
                applyFirstLineIndent(block, firstLineIndent, firstLineIndentChars)
            }
            val linkedAnnotatedString = remember(displayBlock.annotatedString, colors.htmlTextDark) {
                applyThemedLinkStyle(displayBlock.annotatedString, colors.htmlTextDark)
            }
            val readableText = adjustAnnotatedString(linkedAnnotatedString)
            val adjustedAnnotatedString = remember(readableText, revealedSpoilerKeys, colors.htmlTextDark) {
                applySpoilerAnnotations(
                    text = readableText,
                    revealedKeys = revealedSpoilerKeys,
                    defaultTextColor = colors.htmlTextDark,
                )
            }
            val lineHeight = remember(adjustedAnnotatedString, fontSize, lineSpacing, block.rubies.isNotEmpty()) {
                htmlTextLineHeight(
                    baseFontSizeSp = fontSize.toFloat(),
                    lineSpacing = lineSpacing,
                    text = adjustedAnnotatedString,
                    hasRuby = block.rubies.isNotEmpty(),
                )
            }
            val isBlankText = remember(adjustedAnnotatedString) {
                adjustedAnnotatedString.text.isHtmlBlankText()
            }
            val inlineContent = remember(adjustedAnnotatedString) { firstLineIndentContent(adjustedAnnotatedString) }
            val hasLinks = remember(adjustedAnnotatedString) {
                adjustedAnnotatedString.hasStringAnnotations("URL", 0, adjustedAnnotatedString.length)
            }
            val hasSpoilers = remember(adjustedAnnotatedString) {
                adjustedAnnotatedString.hasStringAnnotations(SPOILER_ANNOTATION_TAG, 0, adjustedAnnotatedString.length)
            }
            val layoutResult = if (hasLinks || hasSpoilers) remember { mutableStateOf<TextLayoutResult?>(null) } else null
            val textModifier = Modifier
                .fillMaxWidth()
                .then(
                    if (layoutResult != null) {
                        Modifier.pointerInput(adjustedAnnotatedString, linkContext, hasLinks, hasSpoilers) {
                            awaitPointerEventScope {
                                while (true) {
                                    // 1. Initial Pass: Intercept 'down' on links to disable global selection
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val down = event.changes.firstOrNull { it.changedToDown() }

                                    if (down != null) {
                                        val layout = layoutResult.value
                                        if (layout != null) {
                                            val offset = layout.getOffsetForPosition(down.position)
                                            if (hasSpoilers) {
                                                val spoiler = adjustedAnnotatedString
                                                    .getStringAnnotations(SPOILER_ANNOTATION_TAG, offset, offset)
                                                    .firstOrNull()
                                                if (spoiler != null && spoiler.item !in revealedSpoilerKeys) {
                                                    revealedSpoilerKeys = revealedSpoilerKeys + spoiler.item
                                                }
                                            }

                                            val hasLink = hasLinks &&
                                                adjustedAnnotatedString.getStringAnnotations("URL", offset, offset)
                                                    .isNotEmpty()
                                            if (hasLink) {
                                                // Consume down in Initial pass -> Parents/Selection internal won't see it (prevents selection)
                                                down.consume()

                                                // 2. Manual detection for this specific link tap/long press
                                                val longPressTimeout = viewConfiguration.longPressTimeoutMillis

                                                // Manual wait for up or timeout
                                                val upOrNull = withTimeoutOrNull(longPressTimeout) {
                                                    waitForUpOrCancellation()
                                                }

                                                if (upOrNull == null) {
                                                    val link =
                                                        adjustedAnnotatedString.getStringAnnotations("URL", offset, offset)
                                                            .firstOrNull()
                                                    if (link != null) {
                                                        val fullUrl = normalizeYamiboUrl(link.item)
                                                        val linkText = adjustedAnnotatedString.substring(link.start, link.end)
                                                        showLongPressMenu = LinkMenuState(
                                                            url = fullUrl,
                                                            linkText = linkText,
                                                            canOpenInApp = looksLikeSupportedYamiboInAppLink(fullUrl),
                                                        )
                                                        // Consume all movement until release
                                                        while (true) {
                                                            val moveEvent = awaitPointerEvent()
                                                            moveEvent.changes.forEach { it.consume() }
                                                            if (moveEvent.changes.none { it.pressed }) break
                                                        }
                                                    }
                                                } else {
                                                    val link =
                                                        adjustedAnnotatedString.getStringAnnotations("URL", offset, offset)
                                                            .firstOrNull()
                                                    if (link != null) {
                                                        val fullUrl = normalizeYamiboUrl(link.item)
                                                        if (looksLikeSupportedYamiboInAppLink(fullUrl)) {
                                                            navigator.navigate(IInAppLinkResolvingScreen(fullUrl, linkContext))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                )

            if (isBlankText) {
                val density = LocalDensity.current
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { lineHeight.takeOrElse { (fontSize * lineSpacing).sp }.toDp() })
                )
            } else if (block.rubies.isNotEmpty()) {
                RubyTextBlock(
                    text = adjustedAnnotatedString,
                    rubies = displayBlock.rubies,
                    textAlign = block.textAlign,
                    fontFamily = settings.fontFamily,
                    fontSizeSp = fontSize.toFloat(),
                    lineHeightSp = lineHeight.value,
                    textColor = colors.htmlTextDark,
                    fontWeight = settings.fontWeight,
                    fontStyle = settings.fontStyle,
                    modifier = textModifier,
                    onTextLayout = { layoutResult?.value = it },
                )
            } else {
                Text(
                    text = adjustedAnnotatedString,
                    style = TextStyle(
                        color = colors.htmlTextDark,
                        fontFamily = settings.fontFamily,
                        fontSize = fontSize.sp,
                        lineHeight = lineHeight,
                        fontWeight = settings.fontWeight,
                        fontStyle = settings.fontStyle,
                        textAlign = block.textAlign
                    ),
                    modifier = textModifier,
                    inlineContent = inlineContent,
                    onTextLayout = { layoutResult?.value = it }
                )
            }

            val menu = showLongPressMenu
            if (!isBlankText && menu != null) {
                val uriHandler = LocalUriHandler.current
                @Suppress("DEPRECATION") val clipboardManager = LocalClipboardManager.current
                DisableSelection {
                    val fullUrl = menu.url

                    AlertDialog(
                        onDismissRequest = { showLongPressMenu = null },
                        title = { Text(i18n("連結選項"), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp)) },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                                    Text(
                                        text = menu.linkText,
                                        color = colors.htmlTextDark,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = fullUrl,
                                        color = colors.htmlTextDark.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    )
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(bottom = 8.dp),
                                    color = colors.brownPrimary.copy(alpha = 0.1f),
                                )

                                if (menu.canOpenInApp) {
                                    TextButton(onClick = {
                                        navigator.navigate(IInAppLinkResolvingScreen(fullUrl, linkContext))
                                        showLongPressMenu = null
                                    }) { Text(i18n("App 內打開"), color = colors.brownPrimary, fontSize = 16.sp) }
                                }

                                TextButton(onClick = {
                                    navigator.navigate(IPlatformWebView(fullUrl))
                                    showLongPressMenu = null
                                }) { Text(i18n("WebView 打開"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    clipboardManager.setText(AnnotatedString(fullUrl))
                                    showLongPressMenu = null
                                }) { Text(i18n("複製連結"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    clipboardManager.setText(AnnotatedString(menu.linkText))
                                    showLongPressMenu = null
                                }) { Text(i18n("複製文字"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    try {
                                        uriHandler.openUri(fullUrl)
                                    } catch (error: Exception) {
                                        Logger.w("HtmlRenderer", "Failed to open link in external browser url=$fullUrl", error)
                                    }
                                    showLongPressMenu = null
                                }) { Text(i18n("外部瀏覽器"), color = colors.brownPrimary, fontSize = 16.sp) }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { showLongPressMenu = null }) {
                                Text(i18n("取消"), color = colors.textDark.copy(alpha = 0.5f))
                            }
                        },
                        containerColor = colors.creamSurface,
                        titleContentColor = colors.textDark,
                    )
                }
            }
        }

        is HtmlBlock.Image -> {
            val url = remember(block.url) { normalizeImageUrl(block.url) }
            if (block.isEmoticon) {
                AsyncImage(
                    model = rememberImageRequest(url, enableCrossfade = false),
                    contentDescription = block.alt,
                    modifier = Modifier
                        .padding(vertical = 2.dp)
                        .size(40.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                val cachedHeight = imageCachedHeightFor?.invoke(url)
                val retryKey = imageRetryKeyFor?.invoke(url) ?: 0
                // A faster neighbour can change the post average while this image loads.
                // Keep its initial estimate until its own measured height is available.
                val placeholderRatio = when {
                    cachedHeight != null || imagePlaceholderAspectRatioFor == null -> null
                    maxImageHeight != null -> imagePlaceholderAspectRatioFor(url)
                    else -> remember(url, retryKey) { imagePlaceholderAspectRatioFor(url) }
                }
                ImageViewer(
                    url = url,
                    contentDescription = block.alt,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp),
                    contentScale = ContentScale.FillWidth,
                    enableContextMenu = true,
                    isDarkTheme = isDarkTheme,
                    enableCrossfade = false,
                    onSuccess = onImageSuccess,
                    onError = onImageError,
                    blockedErrorMessage = imageErrorMessageFor?.invoke(url),
                    externalRetryKey = retryKey,
                    onReload = { onImageReload?.invoke(url) },
                    cachedHeightPx = cachedHeight,
                    placeholderAspectRatio = placeholderRatio,
                    maxRenderedHeight = maxImageHeight,
                    suppressLoadingPlaceholderWhenCached = imageHasLoadedFor?.invoke(url) == true,
                    onRenderedHeightChanged = { heightPx -> onImageHeightChanged?.invoke(url, heightPx) },
                    onRenderedAspectRatioChanged = { ratio -> onImageAspectRatioChanged?.invoke(url, ratio) },
                )
            }
        }

        is HtmlBlock.Attachment -> {
            val fullUrl = if (block.url.startsWith("http")) block.url else "https://bbs.yamibo.com/${block.url.removePrefix("/")}"
            val iconUrl = block.iconUrl?.let {
                if (it.startsWith("http")) it else "https://bbs.yamibo.com/${it.removePrefix("/")}"
            }
            var showAttachmentMenu by remember { mutableStateOf(false) }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clickable {
                        showAttachmentMenu = true
                    },
                shape = RoundedCornerShape(10.dp),
                color = colors.creamSurface,
                border = BorderStroke(1.dp, colors.brownPrimary.copy(alpha = 0.12f)),
                tonalElevation = 1.dp,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.creamBackground),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (iconUrl != null) {
                            AsyncImage(
                                model = rememberImageRequest(iconUrl, enableCrossfade = false),
                                contentDescription = block.fileName,
                                modifier = Modifier.size(30.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Text(
                                text = "?"
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = block.fileName,
                            color = colors.textStrong,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )

                        block.uploadInfo?.let {
                            Text(
                                text = it,
                                color = colors.htmlTextDark.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        block.statInfo?.let {
                            Text(
                                text = it,
                                color = colors.htmlTextDark.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (showAttachmentMenu) {
                val navigator = LocalNavigator.current
                val uriHandler = LocalUriHandler.current
                @Suppress("DEPRECATION") val clipboardManager = LocalClipboardManager.current
                DisableSelection {
                    AlertDialog(
                        onDismissRequest = { showAttachmentMenu = false },
                        title = { Text(i18n("附件選項"), style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp)) },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                                    Text(
                                        text = block.fileName,
                                        color = colors.htmlTextDark,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = fullUrl,
                                        color = colors.htmlTextDark.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                    block.uploadInfo?.let {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = it,
                                            color = colors.htmlTextDark.copy(alpha = 0.72f),
                                            fontSize = 12.sp
                                        )
                                    }
                                    block.statInfo?.let {
                                        Text(
                                            text = it,
                                            color = colors.htmlTextDark.copy(alpha = 0.72f),
                                            fontSize = 12.sp
                                        )
                                    }
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(bottom = 8.dp),
                                    color = colors.brownPrimary.copy(alpha = 0.1f)
                                )

                                TextButton(onClick = {
                                    navigator.navigate(IPlatformWebView(fullUrl))
                                    showAttachmentMenu = false
                                }) { Text(i18n("在應用內開啟連結"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    clipboardManager.setText(AnnotatedString(fullUrl))
                                    showAttachmentMenu = false
                                }) { Text(i18n("複製連結地址"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    clipboardManager.setText(AnnotatedString(block.fileName))
                                    showAttachmentMenu = false
                                }) { Text(i18n("複製連結文字"), color = colors.brownPrimary, fontSize = 16.sp) }

                                TextButton(onClick = {
                                    try {
                                        uriHandler.openUri(fullUrl)
                                    } catch (error: Exception) {
                                        Logger.w("HtmlRenderer", "Failed to open attachment in external browser url=$fullUrl", error)
                                    }
                                    showAttachmentMenu = false
                                }) { Text(i18n("使用外部瀏覽器開啟"), color = colors.brownPrimary, fontSize = 16.sp) }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { showAttachmentMenu = false }) {
                                Text(i18n("取消"), color = colors.textDark.copy(alpha = 0.5f))
                            }
                        },
                        containerColor = colors.creamSurface,
                        titleContentColor = colors.textDark
                    )
                }
            }
        }

        is HtmlBlock.Hr -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                thickness = 1.dp,
                color = colors.brownPrimary.copy(alpha = 0.3f)
            )
        }

        is HtmlBlock.Collapse -> {
            var expanded by remember { mutableStateOf(false) }
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, colors.brownPrimary.copy(alpha = 0.2f)),
                colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
                onClick = { expanded = !expanded }
            ) {
                Column(modifier = Modifier.padding(12.dp).fillMaxWidth()) {
                    Text(
                        text = if (expanded) "▼ ${block.title ?: i18n("點擊展開 / 收起")}" else "▶ ${block.title ?: i18n("點擊展開 / 收起")}",
                        color = colors.textStrong,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    AnimatedVisibility(visible = expanded) {
                        Column(modifier = Modifier.padding(top = 12.dp)) {
                            HorizontalDivider(
                                Modifier.padding(bottom = 12.dp),
                                color = colors.brownPrimary.copy(alpha = 0.1f)
                            )
                            block.contentBlocks.forEach {
                                HtmlBlockRenderer(
                                    textSettings = textSettings,
                                    block = it,
                                    tid = tid,
                                    linkContext = linkContext,
                                    onImageSuccess = onImageSuccess,
                                    onImageError = onImageError,
                                    onImageReload = onImageReload,
                                    imageErrorMessageFor = imageErrorMessageFor,
                                    imageRetryKeyFor = imageRetryKeyFor,
                                    imageHasLoadedFor = imageHasLoadedFor,
                                    imageCachedHeightFor = imageCachedHeightFor,
                                    imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                                    maxImageHeight = maxImageHeight,
                                    onImageHeightChanged = onImageHeightChanged,
                                    onImageAspectRatioChanged = onImageAspectRatioChanged,
                                )
                            }
                        }
                    }
                }
            }
        }

        is HtmlBlock.Locked -> {
            val dashPattern = remember { PathEffect.dashPathEffect(floatArrayOf(15f, 10f), 0f) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .drawBehind {
                        drawRoundRect(
                            color = Color(0xFFD32F2F),
                            style = Stroke(width = 4f, pathEffect = dashPattern),
                            cornerRadius = CornerRadius(24f, 24f)
                        )
                    }
                    .padding(16.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "🔒",
                            fontSize = 18.sp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = i18n("本帖隱藏內容需要積分: {}", block.cost.toString()),
                            color = Color(0xFFD32F2F),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    block.contentBlocks.forEach {
                        HtmlBlockRenderer(
                            textSettings = textSettings,
                            block = it,
                            tid = tid,
                            linkContext = linkContext,
                            onImageSuccess = onImageSuccess,
                            onImageError = onImageError,
                            onImageReload = onImageReload,
                            imageErrorMessageFor = imageErrorMessageFor,
                            imageRetryKeyFor = imageRetryKeyFor,
                            imageHasLoadedFor = imageHasLoadedFor,
                            imageCachedHeightFor = imageCachedHeightFor,
                            imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                            maxImageHeight = maxImageHeight,
                            onImageHeightChanged = onImageHeightChanged,
                            onImageAspectRatioChanged = onImageAspectRatioChanged,
                        )
                    }
                }
            }
        }

        is HtmlBlock.Quote -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.creamSurface)
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .background(colors.brownPrimary)
                )
                Column(modifier = Modifier.padding(12.dp)) {
                    block.contentBlocks.forEach {
                        HtmlBlockRenderer(
                            textSettings = textSettings,
                            block = it,
                            tid = tid,
                            linkContext = linkContext,
                            onImageSuccess = onImageSuccess,
                            onImageError = onImageError,
                            onImageReload = onImageReload,
                            imageErrorMessageFor = imageErrorMessageFor,
                            imageRetryKeyFor = imageRetryKeyFor,
                            imageHasLoadedFor = imageHasLoadedFor,
                            imageCachedHeightFor = imageCachedHeightFor,
                            imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                            maxImageHeight = maxImageHeight,
                            onImageHeightChanged = onImageHeightChanged,
                            onImageAspectRatioChanged = onImageAspectRatioChanged,
                        )
                    }
                }
            }
        }

        is HtmlBlock.Code -> {
            Surface(
                color = Color(0xFF2B2B2B), // very dark gray for code
                contentColor = Color(0xFFA9B7C6), // standard light text
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Text(
                    text = block.codeText,
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                )
            }
        }

        is HtmlBlock.Table -> {
            val settings = textSettings ?: readerTextSettings()
            val rows = block.rows
            if (rows.isEmpty()) return

            val maxCols = rows.maxOf { it.cells.size }

            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, colors.brownPrimary.copy(alpha = 0.2f)),
                colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
            ) {
                val scrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                ) {
                    Column {
                        rows.forEachIndexed { rowIdx, row ->
                            val isFirstRow = rowIdx == 0
                            val isHeaderRow = isFirstRow && row.cells.any { it.isHeader }

                            Row(modifier = Modifier.fillMaxWidth()) {
                                for (colIdx in 0 until maxCols) {
                                    val cell = row.cells.getOrNull(colIdx)
                                    val cellBg = when {
                                        isHeaderRow -> colors.brownDeep
                                        rowIdx % 2 == 0 -> colors.creamSurface
                                        else -> colors.creamBackground
                                    }
                                    val cellTextColor = if (isHeaderRow) Color.White else colors.htmlTextDark

                                    Box(
                                        modifier = Modifier
                                            .widthIn(min = 80.dp, max = 240.dp)
                                            .background(cellBg)
                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        if (cell != null && cell.blocks.isNotEmpty()) {
                                            Column {
                                                cell.blocks.forEach { innerBlock ->
                                                    when (innerBlock) {
                                                        is HtmlBlock.Text -> {
                                                            val tableFontSize = (settings.fontSize - 3).coerceAtLeast(10)
                                                            val adjustedTableText = adjustAnnotatedString(innerBlock.annotatedString)
                                                            val tableLineHeight = htmlTextLineHeight(
                                                                baseFontSizeSp = tableFontSize.toFloat(),
                                                                lineSpacing = settings.lineSpacing,
                                                                text = adjustedTableText,
                                                            )
                                                            Text(
                                                                text = adjustedTableText,
                                                                style = TextStyle(
                                                                    color = cellTextColor,
                                                                    fontFamily = settings.fontFamily,
                                                                    fontSize = tableFontSize.sp,
                                                                    lineHeight = tableLineHeight,
                                                                    fontWeight = if (cell.isHeader || settings.defaultBold) FontWeight.Bold else FontWeight.Normal,
                                                                    fontStyle = settings.fontStyle,
                                                                    textAlign = innerBlock.textAlign
                                                                )
                                                            )
                                                        }
                                                        else -> HtmlBlockRenderer(
                                                            textSettings = textSettings,
                                                            block = innerBlock,
                                                            tid = tid,
                                                            linkContext = linkContext,
                                                            onImageSuccess = onImageSuccess,
                                                            onImageError = onImageError,
                                                            onImageReload = onImageReload,
                                                            imageErrorMessageFor = imageErrorMessageFor,
                                                            imageRetryKeyFor = imageRetryKeyFor,
                                                            imageHasLoadedFor = imageHasLoadedFor,
                                                            imageCachedHeightFor = imageCachedHeightFor,
                                                            imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                                                            maxImageHeight = maxImageHeight,
                                                            onImageHeightChanged = onImageHeightChanged,
                                                            onImageAspectRatioChanged = onImageAspectRatioChanged,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Column divider
                                    if (colIdx < maxCols - 1) {
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .heightIn(min = 36.dp)
                                                .background(colors.brownPrimary.copy(alpha = 0.15f))
                                        )
                                    }
                                }
                            }

                            // Row divider
                            if (rowIdx < rows.size - 1) {
                                HorizontalDivider(color = colors.brownPrimary.copy(alpha = 0.15f))
                            }
                        }
                    }
                }
            }
        }
    }
}
