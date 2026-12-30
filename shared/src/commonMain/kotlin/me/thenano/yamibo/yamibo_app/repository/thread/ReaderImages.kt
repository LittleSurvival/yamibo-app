package me.thenano.yamibo.yamibo_app.repository.thread

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.model.page.Post
import me.thenano.yamibo.yamibo_app.model.page.ThreadPage
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ImageAnchor
import me.thenano.yamibo.yamibo_app.repository.download.ArchivedImage
import me.thenano.yamibo.yamibo_app.repository.download.MissingThreadImage
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl
import okio.ByteString.Companion.encodeUtf8

/** A displayed occurrence. A repeated URL may belong to another floor or occur twice on one floor. */
data class ReaderImage(val postId: PostId, val url: String, val occurrence: Int) {
    val sourceId = readerImageSourceId(url)
}

fun readerImageSourceId(url: String): String {
    ArchivedImage.parse(url)?.let { return it.sourceId }
    val source = MissingThreadImage.fromReaderUri(url)?.sourceUrl ?: normalizeDownloadImageUrl(url)
    return source.encodeUtf8().sha256().hex()
}

fun matchesReaderImageSource(url: String?, sourceId: String?, savedId: String?): Boolean =
    savedId != null && (sourceId == savedId || url?.let(ArchivedImage::parse)?.legacySourceId == savedId)

/** A changed image list falls back to its floor before using the legacy numeric position. */
fun List<ReaderImage>.positionOf(anchor: ImageAnchor): Int? {
    val exact = indexOfFirst { it.postId == anchor.floorPid && matchesReaderImageSource(it.url, it.sourceId, anchor.sourceId) && it.occurrence == anchor.occurrence }
    return if (exact >= 0) exact else indexOfFirst { it.postId == anchor.floorPid }.takeIf { it >= 0 }
}

private fun ThreadPage.readerPosts(authorId: UserId?): Sequence<Post> {
    val author = authorId ?: thread.authorId ?: posts.firstOrNull()?.author?.uid ?: return emptySequence()
    return posts.asSequence().filter { it.author.uid == author }
}

/** Download bookkeeping needs display order, while history additionally needs an occurrence and source ID. */
internal fun ThreadPage.readerImageUrls(authorId: UserId?): Sequence<String> =
    readerPosts(authorId).flatMap { it.readerImageUrls() }

fun ThreadPage.readerImages(authorId: UserId?): List<ReaderImage> {
    return buildList {
        for (post in readerPosts(authorId)) {
            val seen = mutableMapOf<String, Int>()
            for (url in post.readerImageUrls()) {
                val occurrence = seen[url] ?: 0
                add(ReaderImage(post.pid, url, occurrence))
                seen[url] = occurrence + 1
            }
        }
    }
}

fun Post.readerImageUrls() = if (contentHtml.isBlank()) {
    images.mapNotNull { visibleReaderImageSource(it.url) }
} else readerImageUrls(contentHtml)

fun Element.readerImageAttribute(): String =
    when {
        attr("file").isNotBlank() -> "file"
        attr("zoomfile").isNotBlank() -> "zoomfile"
        else -> "src"
    }

fun visibleReaderHtml(html: String): Document = Ksoup.parseBodyFragment(html.replace("\r", "")).apply {
    select(".jammer").remove()
    select("[style]").filter { it.attr("style").lowercase().replace(" ", "").contains("display:none") }
        .forEach(Element::remove)
}

// Start at a literal punctuation mark so even a long inline payload can be searched without
// performing a Unicode case-insensitive comparison at every character.
private fun String.containsImageMarker(marker: String, punctuation: Int): Boolean {
    val separator = marker[punctuation]
    var index = indexOf(separator)
    while (index >= 0) {
        if (index >= punctuation && regionMatches(index - punctuation, marker, 0, marker.length, ignoreCase = true)) return true
        index = indexOf(separator, index + 1)
    }
    return false
}

internal fun visibleReaderImageSource(raw: String): String? {
    if (raw.isBlank() || raw.containsImageMarker("none.gif", 4) || raw.containsImageMarker("static/image/", 6) ||
        raw.containsImageMarker("/smiley/", 0)) return null
    return normalizeDownloadImageUrl(raw)
}

fun String.hasReaderImageTag(): Boolean {
    var tag = indexOf('<')
    while (tag >= 0) {
        if (regionMatches(tag + 1, "img", 0, 3, ignoreCase = true)) return true
        tag = indexOf('<', tag + 1)
    }
    return false
}

fun readerImageUrls(html: String, fallback: List<String> = emptyList()): List<String> {
    if (html.isBlank()) return fallback.mapNotNull(::visibleReaderImageSource)
    if (!html.hasReaderImageTag()) return emptyList()

    val document = Ksoup.parseBodyFragment(html.replace("\r", ""))
    return buildList {
        for (image in document.getElementsByTag("img")) {
            var ancestor: Element? = image
            var inCollapseTitle = false
            while (ancestor != null) {
                val element = ancestor
                if (element.hasClass("jammer") || element.hasAttr("style") &&
                    element.attr("style").lowercase().replace(" ", "").contains("display:none")) break
                when (element.normalName()) {
                    "rt", "rp" -> break
                    "div" -> if (element.hasClass("blockcode") || inCollapseTitle && element.hasClass("showcollapse_box")) break
                    "a" -> if (element.hasAttr("data-cfemail")) break
                    "ul" -> if (element.hasClass("post_attlist")) {
                        // A list with a named link becomes an attachment control. Its link text
                        // depends on what remains after hidden subtrees are removed from the DOM.
                        return attachmentImageUrls(document)
                    }
                }
                if (element.hasClass("showcollapse_title")) inCollapseTitle = true
                ancestor = element.parent()
            }
            if (ancestor == null) visibleReaderImageSource(image.attr(image.readerImageAttribute()))?.let(::add)
        }
    }
}

private fun attachmentImageUrls(document: Document): List<String> {
    document.select(".jammer").remove()
    document.select("[style]").filter { it.attr("style").lowercase().replace(" ", "").contains("display:none") }
        .forEach(Element::remove)
    document.select("div.blockcode, rt, rp, div.showcollapse_box .showcollapse_title, a[data-cfemail]").remove()
    document.select("ul.post_attlist").forEach { list ->
        val link = list.selectFirst("a[href]")
        if (link != null && link.attr("href").isNotBlank() && link.text().isNotBlank()) list.remove()
    }
    return document.getElementsByTag("img").mapNotNull { visibleReaderImageSource(it.attr(it.readerImageAttribute())) }
}
