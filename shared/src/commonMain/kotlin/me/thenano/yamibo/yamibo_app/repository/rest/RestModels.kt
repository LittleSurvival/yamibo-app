package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.model.RestForum
import io.github.littlesurvival.rest.model.RestPagination
import io.github.littlesurvival.rest.model.RestTag
import io.github.littlesurvival.rest.model.RestThreadSummary
import io.github.littlesurvival.rest.model.RestTime
import io.github.littlesurvival.rest.model.RestUser
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.ForumSummary
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.TagValue
import me.thenano.yamibo.yamibo_app.model.Tags
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User

internal val YamiboResult.ApiFailure.isLoginRequired: Boolean
    get() = statusCode == 401 || code == "login_required"

internal val YamiboResult.ApiFailure.isMaintenance: Boolean
    get() = statusCode == 503 || code == "maintenance" || code == "site_closed"

internal fun loginRequired() = YamiboResult.ApiFailure(401, "login_required", i18n("請先登入"))

/** Forum and tag rows in SDK 2 do not expose their avatar URL. Let UCenter select the file. */
internal fun listedAuthor(id: UserId, name: String) = User(
    id, name, if (id.value > 0 && name.isNotBlank()) "https://bbs.yamibo.com/uc_server/avatar.php?uid=${id.value}&size=small" else null,
)

internal fun RestTime.toTimeInfo() = TimeInfo(text = datetime, epoch = timestamp)
internal fun RestUser.toUser() = User(uid, username, avatarUrl.takeIf { it.isNotBlank() })
internal fun List<RestTag>.toTags() = Tags(map { TagValue(it.tagid, it.tagname) })

internal fun RestForum.toForumSummary() =
    ForumSummary(fid, name, "forum.php?mod=forumdisplay&fid=${fid.value}")

internal fun RestThreadSummary.toThreadSummary() = ThreadSummary(
    tid = tid,
    title = subject.readerText(),
    fid = fid,
    hasPoll = special == 1,
    url = url,
    author = author.toUser(),
    description = summary.readerText().ifBlank { null },
    replyCount = replies,
    viewCount = views,
    lastUpdate = lastpost.toTimeInfo(),
)

/** A few lists only advertise has_more. Do not fabricate a final page for those. */
internal fun RestPagination.toPageNav(): PageNav {
    val current = page.coerceAtLeast(1)
    val last = totalPages ?: total?.takeIf { pageSize > 0 }?.let { if (it <= 0) 1 else (it - 1) / pageSize + 1 }
    val next = (current + 1).takeIf { hasMore ?: (last != null && current < last) }
    val previous = (current - 1).takeIf { current > 1 }
    return PageNav(
        currentPage = current,
        totalPages = last?.coerceAtLeast(1),
        nextPageIndex = next,
        prevPageIndex = previous,
        nextUrl = next?.let { "?page=$it" },
        prevUrl = previous?.let { "?page=$it" },
    )
}
