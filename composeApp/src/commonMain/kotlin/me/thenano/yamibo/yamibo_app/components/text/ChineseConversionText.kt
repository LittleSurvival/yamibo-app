package me.thenano.yamibo.yamibo_app.components.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.TextNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.ChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.ChineseConversionMode

@Composable
fun rememberConvertedText(text: String, isHtml: Boolean = false): String {
    val repository = LocalChineseConversionRepository.current
    val current by repository.currentMode.collectAsState()
    val mode = current ?: return text
    var converted by remember(repository, text, mode, isHtml) { mutableStateOf(text) }

    LaunchedEffect(repository, text, mode, isHtml) {
        converted = if (isHtml) repository.convertReaderHtml(text, mode) else repository.convert(text, mode)
    }

    return converted
}

/** The renderer and conversion can skip DOM parsing for plain text separated by literal breaks. */
internal fun hasOnlyTextAndBreaks(html: String): Boolean {
    var index = 0
    while (index < html.length) {
        when (html[index]) {
            '<' -> {
                if (!html.startsWith("<br>", index)) return false
                index += 4
            }
            '&', '\r', '\u0000', '\uffff' -> return false
            else -> index++
        }
    }
    return true
}

/** Convert text in one batch. Link destinations, attachment paths and other attributes stay intact. */
internal suspend fun ChineseConversionRepository.convertReaderHtml(html: String, mode: ChineseConversionMode): String {
    return withContext(Dispatchers.Default) {
        if (hasOnlyTextAndBreaks(html)) return@withContext convert(html, mode)
        val document = Ksoup.parseBodyFragment(html)
        val body = document.body()
        val nodes = body.nodeStream(TextNode::class).filter { it.getWholeText().isNotBlank() }.toList()
        if (nodes.isEmpty()) return@withContext html
        val source = nodes.joinToString("\u0000") { it.getWholeText() }
        val converted = convert(source, mode)
        if (source == converted) return@withContext html
        val parts = converted.split('\u0000')
        if (parts.size != nodes.size) return@withContext html
        nodes.forEachIndexed { index, node -> node.text(parts[index]) }
        document.outputSettings().prettyPrint(false)
        body.html()
    }
}
