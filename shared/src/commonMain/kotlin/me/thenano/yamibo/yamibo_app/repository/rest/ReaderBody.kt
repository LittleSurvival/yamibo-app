package me.thenano.yamibo.yamibo_app.repository.rest

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.TextNode
import io.github.littlesurvival.rest.model.RestAttachment
import io.github.littlesurvival.rest.model.RestPost
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.page.PostImage
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageAttribute
import me.thenano.yamibo.yamibo_app.repository.thread.visibleReaderHtml
import me.thenano.yamibo.yamibo_app.repository.thread.visibleReaderImageSource

internal data class ReaderBody(
    val title: String,
    val edited: TimeInfo?,
    val html: String,
    val images: List<PostImage>,
)

/** REST delivers a rendered message fragment. Inline occurrences stay in place, even for a repeated aid. */
internal fun RestPost.readerBody(): ReaderBody {
    val document = visibleReaderHtml(message)
    document.outputSettings().prettyPrint(false)
    val body = document.body()
    val edited = body.selectFirst(".pstatus")?.text()?.takeIf { it.isNotBlank() }?.let(TimeInfo::parse)
    body.select(".pstatus, script, style, .aimg_tip").remove()
    val title = subject.readerText().ifBlank { if (contentVisible) body.chapterTitle() else "" }
    if (!contentVisible) {
        body.select("img").remove()
        return ReaderBody(title, edited, body.html(), emptyList())
    }

    val byId = attachments.filter { it.isImage && it.canDownload }.associateBy { it.aid.value }
    val inline = mutableSetOf<Long>()
    val images = mutableListOf<PostImage>()
    for (image in body.getElementsByTag("img")) {
        val aid = image.attr("aid").toLongOrNull()
            ?: image.attr("id").takeIf { it.startsWith("aimg_") }?.substringAfter('_')?.substringBefore('_')?.toLongOrNull()
        if (aid != null && aid > 0) {
            val file = byId[aid]
            val url = file?.imageSource()
            if (url == null) {
                image.remove()
                continue
            }
            inline.add(aid)
            image.removeAttr("file").removeAttr("zoomfile").attr("src", url)
            if (image.attr("alt").isBlank()) image.attr("alt", file.filename)
        }
        val url = visibleReaderImageSource(image.attr(image.readerImageAttribute())) ?: continue
        images += PostImage(url, image.attr("alt").ifBlank { null })
    }
    // Discuz lists supplemental images separately. Attachment map order is not their display order.
    for (id in imageIds) {
        if (!inline.add(id.value)) continue
        val file = byId[id.value] ?: continue
        val url = file.imageSource() ?: continue
        body.appendElement("img").attr("src", url).attr("alt", file.filename)
        images += PostImage(url, file.filename)
    }
    return ReaderBody(title, edited, body.html(), images)
}

private fun RestAttachment.imageSource() = visibleReaderImageSource(
    apiSourceUrl.ifBlank { sourceUrl }.ifBlank { apiDownloadUrl }.ifBlank { downloadUrl }
)

/** Most novel chapters have no separate subject. Keep the heading and #N# catalog conventions. */
private fun Element.chapterTitle(): String {
    val fragments = mutableListOf<String>()
    fun scan(parent: Element, depth: Int): String? {
        if (depth > 32) return null
        for (child in parent.childNodes()) {
            if (fragments.size >= 6) break
            when (child) {
                is TextNode -> child.text().trim().takeIf { it.isNotBlank() }?.let(fragments::add)
                is Element -> {
                    if (child.hasClass("quote") || child.hasClass("showcollapse_box") || child.hasClass("blockcode")) continue
                    when (child.normalName()) {
                        "strong", "h2" -> child.text().trim().takeIf { it.any(Char::isLetterOrDigit) }?.let { return it }
                        "span", "font", "div", "p", "b", "center" -> scan(child, depth + 1)?.let { return it }
                    }
                }
            }
        }
        return null
    }
    return scan(this, 0) ?: fragments.firstOrNull { it.any(Char::isLetterOrDigit) }.orEmpty()
}
