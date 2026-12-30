package me.thenano.yamibo.yamibo_app.repository.thread

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ComicImage
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ImageAnchor
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.download.ArchivedImage
import me.thenano.yamibo.yamibo_app.repository.download.MissingThreadImage
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.hasHttpScheme
import okio.ByteString.Companion.encodeUtf8

fun readerImageSourceId(url: String): String {
    ArchivedImage.parse(url)?.let { return it.sourceId }
    val source = MissingThreadImage.fromReaderUri(url)?.sourceUrl ?: normalizeDownloadImageUrl(url)
    return source.encodeUtf8().sha256().hex()
}

fun matchesReaderImageSource(url: String?, sourceId: String?, savedId: String?): Boolean =
    savedId != null && (sourceId == savedId || url?.let(ArchivedImage::parse)?.legacySourceId == savedId)

/** A changed image list falls back to its floor before using the legacy numeric position. */
fun List<ComicImage>.positionOf(anchor: ImageAnchor): Int? {
    val exact = indexOfFirst {
        it.pid == anchor.floorPid && it.occurrence == anchor.occurrence &&
            matchesReaderImageSource(it.url, readerImageSourceId(it.url), anchor.sourceId)
    }
    return if (exact >= 0) exact else indexOfFirst { it.pid == anchor.floorPid }.takeIf { it >= 0 }
}

/** A tag or RSS chapter is one ordered image list, independent of the forum's post pagination. */
suspend fun ThreadRepository.fetchChapterImages(
    tid: ThreadId,
    author: UserId?,
    beforePage: suspend () -> Unit = {},
    onPage: suspend (List<ComicImage>) -> Unit = {},
    fetchPostPage: (suspend (Int) -> YamiboResult<ThreadPage>)? = null,
    reverse: Boolean = false,
): YamiboResult<List<ComicImage>> = withContext(Dispatchers.Default) {
    val images = mutableListOf<ComicImage>()
    var number = 1
    var expected: Int? = null
    while (true) {
        beforePage()
        val result = fetchComicPages(tid, number, reverse)
        if (number == 1 && result is YamiboResult.ApiFailure && result.code == "comic_thread_unsupported") {
            // Ordinary threads may also be in a tag. Permission, payment and visibility failures are final.
            val seen = mutableSetOf<PostId>()
            while (true) {
                val ordinary = fetchPostPage?.invoke(number) ?: fetchThread(tid, author, number)
                val page = when (ordinary) {
                    is YamiboResult.Success -> ordinary.value
                    is YamiboResult.ApiFailure -> return@withContext ordinary
                    is YamiboResult.Failure -> return@withContext ordinary
                    is YamiboResult.WafChallenge -> return@withContext ordinary
                }
                if (!page.isValidThreadPage(tid, page = number, authorId = author)) return@withContext invalidReaderPage()
                val rows = page.readerImages(author)
                for (row in rows) if (row.pid !in seen) images.add(row.copy(number = images.size + 1))
                seen += page.posts.map { it.pid }
                if (!page.pagination.hasMore) break
                number++
            }
            break
        }
        val page = when (result) {
            is YamiboResult.Success -> result.value
            is YamiboResult.ApiFailure -> return@withContext result
            is YamiboResult.Failure -> return@withContext result
            is YamiboResult.WafChallenge -> return@withContext result
        }
        val nav = page.pagination
        if (page.tid != tid || page.orderType != (if (reverse) 1 else 0) ||
            nav.page != number || nav.totalItems < 0 || nav.pageSize <= 0 ||
            nav.totalItems > 0 && nav.totalPages != (nav.totalItems - 1) / nav.pageSize + 1 ||
            page.images.size != minOf(nav.pageSize, nav.totalItems - images.size) ||
            expected != null && expected != nav.totalItems
        ) return@withContext invalidReaderPage()
        expected = nav.totalItems
        val batch = ArrayList<ComicImage>(page.images.size)
        for (image in page.images) {
            val url = visibleReaderImageSource(image.url)
            val offset = images.size + batch.size
            val expectedNumber = if (reverse) nav.totalItems - offset else offset + 1
            if (image.number != expectedNumber || url == null ||
                !url.hasHttpScheme()
            ) return@withContext invalidReaderPage()
            batch.add(if (image.url == url) image else image.copy(url = url))
        }
        onPage(batch)
        images += batch
        if (!nav.hasMore) {
            if (images.size != nav.totalItems) return@withContext invalidReaderPage()
            break
        }
        if (page.images.isEmpty() || images.size >= nav.totalItems) return@withContext invalidReaderPage()
        number++
    }
    // The end of the previous chapter arrives first. Keep history and offline positions in book order.
    if (reverse && expected != null) images.reverse()
    YamiboResult.Success(images)
}

private fun ThreadPage.readerPosts(authorId: UserId?): Sequence<Post> {
    val author = authorId ?: thread.author.uid.takeIf { it.value > 0 && thread.author.anonymous != true }
    return posts.asSequence().distinctBy { it.pid }.filter { post ->
        post.isReadable() && if (author == null) post.isFirst else post.author.uid == author
    }
}

/** Download bookkeeping needs display order, while history additionally needs an occurrence and source ID. */
fun ThreadPage.readerImageUrls(authorId: UserId?): Sequence<String> =
    readerPosts(authorId).flatMap { it.readerImageUrls() }

fun ThreadPage.readerImages(authorId: UserId?): List<ComicImage> {
    return buildList {
        for (post in readerPosts(authorId)) {
            val seen = mutableMapOf<String, Int>()
            for (url in post.readerImageUrls()) {
                val occurrence = seen[url] ?: 0
                add(ComicImage(post.pid, url, occurrence, size + 1))
                seen[url] = occurrence + 1
            }
        }
    }
}

fun Post.readerImageUrls(): List<String> = if (isReadable()) readerImageUrls(contentHtml) else emptyList()

fun Element.readerImageAttribute(): String =
    when {
        attr("file").isNotBlank() -> "file"
        attr("zoomfile").isNotBlank() -> "zoomfile"
        else -> "src"
    }

fun visibleReaderHtml(html: String): Document =
    Ksoup.parseBodyFragment(html.replace("\r", "")).retainReaderContent()

private val hiddenStyle = Regex("""(?:display\s*:\s*none|visibility\s*:\s*hidden)""", RegexOption.IGNORE_CASE)

internal fun Document.retainReaderContent(retainEditStatus: Boolean = false): Document = apply {
    select(".jammer, script, style, template, noscript, [hidden], .aimg_tip, .locked img").remove()
    if (!retainEditStatus) select(".pstatus").remove()
    select("[style]").filter { hiddenStyle.containsMatchIn(it.attr("style")) }.forEach(Element::remove)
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
                if (element.hasClass("jammer") || element.hasClass("locked") || element.hasAttr("hidden") ||
                    element.hasAttr("style") && hiddenStyle.containsMatchIn(element.attr("style"))) break
                when (element.normalName()) {
                    "rt", "rp", "script", "template", "noscript" -> break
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
    document.retainReaderContent()
    document.select("div.blockcode, rt, rp, div.showcollapse_box .showcollapse_title, a[data-cfemail]").remove()
    document.select("ul.post_attlist").forEach { list ->
        val link = list.selectFirst("a[href]")
        if (link != null && link.attr("href").isNotBlank() && link.text().isNotBlank()) list.remove()
    }
    return document.getElementsByTag("img").mapNotNull { visibleReaderImageSource(it.attr(it.readerImageAttribute())) }
}
