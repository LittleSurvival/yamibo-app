package me.thenano.yamibo.yamibo_app.repository.thread

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.TextNode
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.ContentState
import io.github.littlesurvival.dto.model.Poll
import io.github.littlesurvival.dto.model.PollOption
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.model.RateBlock
import io.github.littlesurvival.dto.model.TimeInfo
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.ForumImageType
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.response.RateCredit
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlin.math.abs
import kotlin.time.Instant
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl

fun String.readerText(): String =
    if ('<' in this || '&' in this) Ksoup.parseBodyFragment(this).body().text().trim() else trim()

/** The plugin can return a public restriction notice as the body of a hidden floor. */
fun Post.isReadable() = contentVisible && contentState == ContentState.Visible && !deleted

/** The metadata-only footer can also show filenames from older offline pages. */
fun Attachment.isReaderFile() = !isImage && filename.isNotBlank()

fun RateBlock.hasRatings() = rates.isNotEmpty() || totals.isNotEmpty() || hasMore ||
    (times ?: 0) > 0 || (score ?: 0) != 0 || (userCount ?: 0) > 0

fun ThreadPage.readerPoll(): Poll? =
    special?.takeIf { it.type == "poll" && it.loaded != false && posts.any { post -> post.isFirst && post.isReadable() } }?.poll

fun PollOption.readerImageUrl(): String? = image?.let { it.largeUrl.ifBlank { it.smallUrl } }
    ?.takeIf { it.isNotBlank() }?.let(::normalizeDownloadImageUrl)

// Plugin 0.0.6 hardcodes can_submit=false on GET. Use the floor permission, the advertised
// scores and remaining allowance for each credit. Permission is rechecked by the POST route.
fun RateCredit.selectableScores(): List<Int> = scores.filter {
    it != 0 && it in minimum..maximum && abs(it.toLong()) <= todayLeft
}.distinct().sortedDescending()

internal fun invalidReaderPage() = YamiboResult.Failure("[THREAD_INVALID_CONTENT] 帖子內容不完整或版本不符，請重新載入")

/** Keep the SDK page and its server order. Only prepare the display HTML, text and allowed actions. */
internal fun ThreadPage.readerPage(
    tid: ThreadId, author: UserId?, reverse: Boolean, voted: Boolean, client: YamiboClient, query: ThreadQuery? = null,
): YamiboResult<ThreadPage> {
    val single = query?.postId
    val correctOrder = when (query?.orderType) {
        ThreadOrder.Inherit -> pagination.orderType in 0..2
        ThreadOrder.NativeAscending -> pagination.orderType == 0 || pagination.orderType == 2
        ThreadOrder.Ascending -> pagination.orderType == 0
        ThreadOrder.Descending -> pagination.orderType == 1
        null -> pagination.orderType == (if (reverse) 1 else 0)
    }
    if (!correctOrder || pagination.authorId != author) return invalidReaderPage()
    if (single != null) {
        if (thread.tid != tid || thread.fid != forum.fid || !pagination.isSinglePost ||
            pagination.postId != single || posts.singleOrNull()?.pid != single ||
            posts.first().tid != tid || (author != null && posts.first().author.uid != author)
        ) return invalidReaderPage()
    } else if (!isValidThreadPage(tid, page = query?.page, authorId = author)) return invalidReaderPage()

    val poll = readerPoll()
    val canReply = viewer.isLoggedIn && permissions.canReplyThread
    return YamiboResult.Success(copy(
        thread = thread.copy(title = thread.title.readerText()),
        permissions = permissions.copy(canReplyThread = canReply),
        special = special?.copy(poll = poll?.copy(canVote = poll.canVote && viewer.isLoggedIn && !voted)),
        posts = posts.map { post ->
            val readable = post.isReadable()
            val mayInteract = readable && viewer.isLoggedIn
            val document = Ksoup.parseBodyFragment(post.contentHtml.replace("\r", ""))
            document.outputSettings().prettyPrint(false)
            val body = document.body()
            val protectedPrefix = ProtectedReaderPosts.imagePrefix(post)
            val files = if (!readable) emptyList() else post.attachments.map { file ->
                if (protectedPrefix != null) file else file.withReaderUrls(client)
            }
            if (readable) {
                // Resolve IDs before removing hidden nodes so their images are never appended as unplaced files.
                post.resolveImages(body, protectedPrefix, files)
            } else {
                body.select("img, video, audio, source, ul.post_attlist").remove()
                val publicNotice = when (post.contentState) {
                    ContentState.Deleted, ContentState.Banned, ContentState.SingleBanned,
                    ContentState.HiddenReply, ContentState.PaidThread, ContentState.PasswordLocked -> true
                    else -> false
                }
                if (post.contentVisible || !publicNotice) body.empty()
            }
            document.retainReaderContent(retainEditStatus = true)
            post.copy(
                title = post.title.readerText().ifBlank { if (readable) body.chapterTitle() else "" },
                contentHtml = body.html(),
                tags = if (post.isFirst && post.tags.value.isEmpty()) thread.tags else post.tags,
                comments = if (!readable) emptyList() else post.comments.filter { it.pid == post.pid && it.tid == tid },
                attachments = files.filter { it.canDownload },
                permissions = post.permissions.copy(
                    canRate = mayInteract && post.permissions.canRate,
                    canReply = mayInteract && post.permissions.canReply && canReply,
                    canComment = mayInteract && post.permissions.canComment,
                ),
            )
        },
    ))
}

/** Preserve server-provided (including signed) sources before filling missing public URL fields. */
private fun Attachment.withReaderUrls(client: YamiboClient): Attachment {
    if (!canDownload || aid.value <= 0) return this
    val missingDownload = apiDownloadUrl.isBlank() && downloadUrl.isBlank()
    val missingSource = isImage && apiSourceUrl.isBlank() && sourceUrl.isBlank() && missingDownload
    val missingThumbnail = isImage && apiThumbnailUrl.isBlank() && thumbnailUrl.isBlank()
    if (!missingDownload && !missingSource && !missingThumbnail) return this
    return copy(
        apiDownloadUrl = if (missingDownload) client.forum.attachment.url(aid, noThumb = true) else apiDownloadUrl,
        apiSourceUrl = if (missingSource) client.forum.image.url(aid, 0, 0) else apiSourceUrl,
        apiThumbnailUrl = if (missingThumbnail) {
            client.forum.image.url(aid, 300, 300, ForumImageType.FixNone, noCache = null)
        } else apiThumbnailUrl,
    )
}

/** Keep every inline occurrence and append unplaced images in the server's imageIds order. */
private fun Post.resolveImages(body: Element, protectedPrefix: String?, files: List<Attachment>) {
    fun Attachment.readerSource() = if (protectedPrefix != null) protectedPrefix + aid.value else imageSource()
    val byId = files.filter { it.isImage && it.canDownload }.associateBy { it.aid.value }
    val bySource = buildMap {
        for (file in files) if (file.isImage) {
            for (url in listOf(file.apiSourceUrl, file.sourceUrl, file.thumbnailUrl, file.apiThumbnailUrl, file.apiDownloadUrl, file.downloadUrl)) {
                if (url.isNotBlank()) put(normalizeDownloadImageUrl(url), file.aid.value)
            }
        }
    }
    val inlineIds = mutableSetOf<Int>()
    for (image in body.getElementsByTag("img")) {
        // Reader-local image addresses may only be minted here, never supplied by post HTML.
        if (image.attr(image.readerImageAttribute()).startsWith(PROTECTED_READER_IMAGE, ignoreCase = true)) {
            image.remove()
            continue
        }
        val declaredId = image.attr("aid")
        val aid = if (declaredId.isNotBlank()) declaredId.toIntOrNull() ?: 0 else
            image.attr("id").takeIf { it.startsWith("aimg_") }?.substringAfter('_')?.substringBefore('_')?.toIntOrNull()
                ?: bySource[normalizeDownloadImageUrl(image.attr(image.readerImageAttribute()))]
                ?: continue
        val file = byId[aid]
        val url = file?.readerSource()
        if (url == null) {
            image.remove()
            continue
        }
        inlineIds.add(aid)
        image.removeAttr("file").removeAttr("zoomfile").attr("src", url)
        if (image.attr("alt").isBlank()) image.attr("alt", file.filename)
    }
    val unplaced = if (contentHtml.isBlank() && imageIds.isEmpty()) byId.keys else imageIds.map { it.value }
    for (id in unplaced) {
        if (!inlineIds.add(id)) continue
        val file = byId[id] ?: continue
        val url = file.readerSource() ?: continue
        body.appendElement("img").attr("src", url).attr("alt", file.filename)
    }
}

private fun Attachment.imageSource() = visibleReaderImageSource(
    apiSourceUrl.ifBlank { sourceUrl }.ifBlank { apiDownloadUrl }.ifBlank { downloadUrl }
)

private val editDate = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})(?: (\d{1,2}):(\d{1,2})(?::(\d{1,2}))?)?""")

/** Discuz sends the optional edit attribution inside the HTML fragment. */
fun Post.lastEditedTime(): TimeInfo? {
    if (!isReadable() || "pstatus" !in contentHtml) return null
    val raw = Ksoup.parseBodyFragment(contentHtml).selectFirst(".pstatus")?.text()?.trim()?.ifBlank { null } ?: return null
    val parts = editDate.find(raw)?.groupValues ?: return TimeInfo(raw)
    fun field(index: Int) = parts[index].padStart(2, '0')
    val date = "${parts[1]}-${field(2)}-${field(3)}"
    val time = "${field(4)}:${field(5)}:${field(6)}"
    return TimeInfo(raw, Instant.parseOrNull("${date}T$time+08:00")?.epochSeconds)
}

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
                    if (child.hasClass("pstatus") || child.hasClass("quote") || child.hasClass("showcollapse_box") || child.hasClass("blockcode")) continue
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
