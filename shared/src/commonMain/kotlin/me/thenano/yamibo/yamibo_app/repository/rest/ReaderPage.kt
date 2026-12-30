package me.thenano.yamibo.yamibo_app.repository.rest

import com.fleeksoft.ksoup.Ksoup
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.model.RestAttachment
import io.github.littlesurvival.rest.model.RestPagination
import io.github.littlesurvival.rest.model.RestPoll
import io.github.littlesurvival.rest.model.RestPost
import io.github.littlesurvival.rest.model.RestTime
import io.github.littlesurvival.rest.model.ViewThreadResponse
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User
import me.thenano.yamibo.yamibo_app.model.page.Attachment
import me.thenano.yamibo.yamibo_app.model.page.Poll
import me.thenano.yamibo.yamibo_app.model.page.PollOption
import me.thenano.yamibo.yamibo_app.model.page.PollStatus
import me.thenano.yamibo.yamibo_app.model.page.PollType
import me.thenano.yamibo.yamibo_app.model.page.Post
import me.thenano.yamibo.yamibo_app.model.page.PostComment
import me.thenano.yamibo.yamibo_app.model.page.RateBlock
import me.thenano.yamibo.yamibo_app.model.page.ThreadInfo
import me.thenano.yamibo.yamibo_app.model.page.ThreadPage
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl
import me.thenano.yamibo.yamibo_app.util.time.formatDateTime

internal fun invalidReaderPage() = YamiboResult.Failure("[THREAD_INVALID_CONTENT] 帖子內容不完整或版本不符，請重新載入")

/** Validate the server's scope before publishing or indexing any floors. Server order includes pins. */
internal fun ViewThreadResponse.readerPage(
    tid: ThreadId, author: UserId?, reverse: Boolean, voted: Boolean,
): YamiboResult<ThreadPage> {
    val nav = pagination
    if (thread.tid != tid || thread.fid != forum.fid || thread.fid.value <= 0 || nav.isSinglePost ||
        nav.page !in 1..nav.totalPages || nav.pageSize <= 0 || nav.authorid.value != (author?.value ?: 0) ||
        nav.orderType != (if (reverse) 1 else 0) || posts.isEmpty() ||
        posts.any { it.tid != tid || it.pid.value <= 0 || author != null && it.authorid != author }
    ) return invalidReaderPage()

    val info = ThreadInfo(
        tid = tid,
        title = thread.subject.readerText(),
        forum = forum.toForumSummary(),
        totalReplies = thread.replies,
        totalViews = thread.views,
        authorId = thread.authorid.takeIf { it.value > 0 && !thread.anonymous },
        canReply = viewer.isLoggedIn && permissions.canReplyThread,
    )
    val poll = special?.takeIf { it.type == "poll" && it.loaded != false }?.poll
    val rows = posts.map { post ->
        val body = post.readerBody()
        val tags = if (post.first && post.tags.isEmpty()) thread.tags else post.tags
        val mayInteract = viewer.isLoggedIn && post.contentVisible
        Post(
            pid = post.pid,
            floor = if (post.first && post.number == 0) 1 else post.number,
            isPinned = post.isPinned,
            title = body.title,
            author = User(post.authorid, post.author, post.avatar.ifBlank { null }),
            timeCreate = RestTime(post.dateline, post.timestamp).toTimeInfo(),
            lastEditedTime = body.edited,
            contentHtml = body.html,
            images = body.images,
            tags = tags.toTags(),
            poll = if (post.first && post.contentVisible) poll?.readerPoll(viewer.isLoggedIn, voted) else null,
            attachments = if (post.contentVisible) post.readerAttachments() else emptyList(),
            comments = if (!post.contentVisible) emptyList() else post.comments.mapNotNull {
                if (it.pid != post.pid || it.tid != tid) return@mapNotNull null
                PostComment(
                    User(it.authorid, it.author, it.avatar.ifBlank { null }),
                    RestTime(it.dateline, it.timestamp).toTimeInfo(),
                    it.comment.readerText(),
                )
            },
            rateBlock = if (post.contentVisible) post.readerRatings() else RateBlock(),
            canRate = mayInteract && post.canRate,
            canReply = mayInteract && post.canReply && info.canReply,
            canComment = mayInteract && post.canComment,
        )
    }
    val pageNav = RestPagination(nav.page, nav.pageSize, nav.totalPages, nav.totalPosts).toPageNav()
    return YamiboResult.Success(ThreadPage(info, rows, pageNav))
}

internal fun String.readerText() =
    if ('<' in this || '&' in this) Ksoup.parseBodyFragment(this).body().text().trim() else trim()

private fun RestPost.readerAttachments(): List<Attachment> = attachments
    .filter { !it.isImage && it.canDownload }
    .mapNotNull { file ->
        val link = file.apiDownloadUrl.ifBlank { file.downloadUrl }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        Attachment(
            name = file.filename,
            url = link,
            timeUpload = RestTime(file.dateline, file.timestamp).toTimeInfo(),
            fileSize = file.sizeLabel(),
            downloadTimes = file.downloads,
        )
    }

private fun RestAttachment.sizeLabel(): String {
    if (filesize < 1024) return "$filesize B"
    val unit = if (filesize < 1024 * 1024) 1024L else 1024L * 1024
    val suffix = if (unit == 1024L) "KB" else "MB"
    val fraction = (filesize % unit * 100 / unit).toString().padStart(2, '0')
    return "${filesize / unit}.$fraction $suffix"
}

private fun RestPoll.readerPoll(loggedIn: Boolean, voted: Boolean): Poll {
    val choices = options.map { item ->
        val image = item.image?.let { it.largeUrl.ifBlank { it.smallUrl } }
            ?.takeIf { it.isNotBlank() }?.let(::normalizeDownloadImageUrl)
        PollOption(
            option = item.polloptionid,
            optionName = item.polloption.readerText().ifBlank { item.image?.filename.orEmpty() },
            percentage = if (resultsVisible) item.percent?.toFloat() else null,
            totalVoted = if (resultsVisible) item.votes else null,
            imageUrl = image,
        )
    }
    val expires = expirationTimestamp.takeIf { it in 1L..253402300799L }
    return Poll(
        status = if (voted) PollStatus.Voted else PollStatus.Unknown,
        type = if (multiple) PollType.MultipleChoice else PollType.SingleChoice,
        endTime = TimeInfo(expires?.let { formatDateTime(it * 1000L) }.orEmpty(), epoch = expires ?: 0L),
        pollInfo = "",
        option = choices,
        maxChoices = if (multiple) maxChoices.takeIf { it > 0 }?.coerceAtMost(choices.size) ?: choices.size else 1,
        votersCount = votersCount,
        canVote = loggedIn && canVote && !voted,
        resultsVisible = resultsVisible,
    )
}
