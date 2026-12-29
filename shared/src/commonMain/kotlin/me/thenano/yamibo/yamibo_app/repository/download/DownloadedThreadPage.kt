package me.thenano.yamibo.yamibo_app.repository.download

import com.fleeksoft.ksoup.Ksoup
import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.ContentState
import io.github.littlesurvival.dto.model.ForumSummary
import io.github.littlesurvival.dto.model.PlatformInfo
import io.github.littlesurvival.dto.model.Poll
import io.github.littlesurvival.dto.model.PollOption
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.model.PostComment
import io.github.littlesurvival.dto.model.PostDebate
import io.github.littlesurvival.dto.model.PostPermissions
import io.github.littlesurvival.dto.model.PostRating
import io.github.littlesurvival.dto.model.RateBlock
import io.github.littlesurvival.dto.model.RatingTotal
import io.github.littlesurvival.dto.model.TagValue
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.model.ThreadPagination
import io.github.littlesurvival.dto.model.TimeInfo
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.model.Viewer
import io.github.littlesurvival.dto.page.ThreadInfo
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.page.ThreadPermissions
import io.github.littlesurvival.dto.page.ThreadSpecial
import io.github.littlesurvival.dto.value.AttachmentId
import io.github.littlesurvival.dto.value.CreditId
import io.github.littlesurvival.dto.value.ForumFilterTypeId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostCommentId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.ThreadSortId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrls

internal fun Json.storedHeader(page: ThreadPage) =
    encodeToJsonElement(ThreadPage.serializer(), page.copy(posts = emptyList())).jsonObject

/** A post can appear in several views with different display numbers and pinning. */
internal fun JsonObject.atFloor(floor: Int, number: Int, pinned: Boolean): JsonObject {
    val row = toMutableMap()
    if ("position" in row) {
        row["position"] = JsonPrimitive(floor)
        row["number"] = JsonPrimitive(number)
        row["is_stick"] = JsonPrimitive(pinned)
    } else {
        row["floor"] = JsonPrimitive(floor)
        row["isPinned"] = JsonPrimitive(pinned)
    }
    return JsonObject(row)
}

internal fun Json.decodeDownloadedPage(key: ThreadPageDownloadKey, bytes: ByteArray): ThreadPage {
    val page = parseToJsonElement(bytes.decodeToString()).jsonObject
    if ("viewer" !in page) return decodeDownloadedPage(key, page, page.rows("posts"))
    val data = decodeFromJsonElement(ThreadPage.serializer(), page)
    require(data.thread.tid.value == key.tid && data.posts.all { it.tid == data.thread.tid })
    return data
}

/** Old archives have a nested forum and separate image lists. Only decode those fields on disk.
 * Shared post batches can be updated independently of their page header. */
internal fun Json.decodeDownloadedPage(
    key: ThreadPageDownloadKey,
    header: JsonObject,
    rows: List<JsonObject>,
): ThreadPage {
    val tid = ThreadId(key.tid)
    val posts = rows.map { row ->
        if ("position" in row) decodeFromJsonElement(Post.serializer(), row)
        else row.legacyPost(tid)
    }
    require(posts.all { it.tid == tid })
    if ("viewer" in header) {
        val page = decodeFromJsonElement(ThreadPage.serializer(), header)
        require(page.thread.tid == tid)
        return page.copy(posts = posts)
    }
    val info = header.getValue("thread").jsonObject
    require(info.int("tid") == key.tid)
    val board = info.getValue("forum").jsonObject
    val forum = ForumSummary(ForumId(requireNotNull(board.int("fid"))), board.text("name"), board.text("url"))
    val nav = header["pageNav"] as? JsonObject
    val page = nav?.int("currentPage") ?: key.page
    val total = maxOf(page, nav?.int("totalPages") ?: nav?.int("nextPageIndex") ?: page)
    val first = posts.firstOrNull { it.isFirst }
    val poll = rows.firstNotNullOfOrNull { (it["poll"] as? JsonObject)?.legacyPoll() }
    val replies = info.int("totalReplies") ?: 0
    val tags = first?.tags ?: Tags(emptyList())
    // The old snapshot contained no viewer permissions. It can never grant write access.
    return ThreadPage(
        viewer = Viewer(UserId(0), "", 0, false),
        forum = forum,
        thread = ThreadInfo(
            tid = tid, fid = forum.fid, title = info.text("title"),
            author = first?.author ?: User(UserId(key.authorId ?: 0), ""),
            timeCreate = first?.timeCreate ?: TimeInfo(""), lastUpdate = posts.lastOrNull()?.timeCreate ?: TimeInfo(""),
            replyCount = replies, viewCount = info.int("totalViews") ?: 0, commentCount = 0, allReplies = replies,
            typeId = ForumFilterTypeId(0), threadTypeName = info.text("categoryTag"), sortId = ThreadSortId(0),
            threadSortName = "", special = if (poll == null) 0 else 1, displayOrder = 0, isPinned = false,
            closed = 0, digest = 0, price = 0, isPaid = false, paymentRequired = false, readPermission = 0, tags = tags,
        ),
        posts = posts,
        pagination = ThreadPagination(
            page, posts.size.coerceAtLeast(1), maxOf(replies + 1, posts.size), total, 0,
            key.authorId?.let(::UserId), null, false,
        ),
        permissions = ThreadPermissions(false),
        special = poll?.let { ThreadSpecial(type = "poll", loaded = true, poll = it) },
        threadSort = null,
        platform = PlatformInfo("", ""),
    )
}

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().map { it.jsonObject }
private fun JsonObject.time(key: String): TimeInfo {
    val data = get(key) as? JsonObject ?: return TimeInfo("")
    return TimeInfo(data.text("text"), (data["epoch"] as? JsonPrimitive)?.longOrNull)
}

private fun JsonObject.legacyUser(): User =
    User(UserId(int("uid") ?: 0), text("name"), text("avatarUrl").ifBlank { null })

private fun JsonObject.legacyPost(tid: ThreadId): Post {
    val pid = PostId(requireNotNull(int("pid")))
    val floor = requireNotNull(int("floor"))
    val comments = rows("comments").mapIndexed { index, comment ->
        PostComment(PostCommentId(-1 - index), pid, tid, comment.getValue("user").jsonObject.legacyUser(),
            comment.text("message"), comment.time("time"))
    }
    val tags = (get("tags") as? JsonObject)?.rows("value").orEmpty().mapNotNull { tag ->
        tag.int("id")?.let { TagValue(TagId(it), tag.text("name")) }
    }
    return Post(
        pid = pid, tid = tid, floor = floor, number = floor, isFirst = floor == 1,
        isPinned = (get("isPinned") as? JsonPrimitive)?.booleanOrNull == true,
        title = text("title"), author = getValue("author").jsonObject.legacyUser(), timeCreate = time("timeCreate"),
        contentHtml = legacyHtml(), contentVisible = true, contentState = ContentState.Visible,
        deleted = false, isHot = false, invisible = 0, permissions = PostPermissions(false, false, false),
        attachments = rows("attachments").map { file ->
            Attachment(
                aid = AttachmentId(0), filename = file.text("name"), fileSize = 0L, fileSizeText = file.text("fileSize"),
                description = "", timeUpload = file.time("timeUpload"), downloads = file.int("downloadTimes") ?: 0,
                isImage = false, canDownload = false, downloadUrl = file.text("url"), sourceUrl = "",
                thumbnailUrl = "", apiDownloadUrl = "", apiSourceUrl = "", apiThumbnailUrl = "",
            )
        },
        imageIds = emptyList(), attachmentIds = emptyList(), comments = comments,
        commentCount = comments.size, commentSummaryHtml = null,
        rateBlock = (get("rateBlock") as? JsonObject).legacyRatings(),
        tags = Tags(tags), support = 0, against = 0, debate = PostDebate(0, 0),
    )
}

/** Tag 14 stored one aggregate score without currency IDs. The unnamed slot is for offline display only. */
private fun JsonObject?.legacyRatings(): RateBlock {
    fun points(score: Int) = RatingTotal(CreditId(1), score, title = "", unit = "")
    val ratings = this?.rows("rates").orEmpty().map { row ->
        PostRating(
            user = User(UserId(0), row.text("userName")),
            reason = row.text("reason"),
            scores = listOfNotNull(row.int("score")?.let(::points)),
        )
    }
    val count = this?.int("rateParticipatePeople")?.takeIf { it > 0 }
    val score = this?.int("rateTotalScore")?.takeIf { it != 0 || count != null || ratings.isNotEmpty() }
    return RateBlock(
        score = score, times = null, userCount = count, userCountExact = count != null,
        totals = listOfNotNull(score?.let(::points)), rates = ratings, hasMore = false, endpoint = "",
    )
}

private fun JsonObject.legacyHtml(): String {
    val html = text("contentHtml")
    val edit = time("lastEditedTime").text
    val images = rows("images")
    if (images.isEmpty() && edit.isBlank()) return html
    val document = Ksoup.parseBodyFragment(html)
    document.outputSettings().prettyPrint(false)
    val body = document.body()
    if (edit.isNotBlank() && body.selectFirst(".pstatus") == null) {
        body.prependElement("span").addClass("pstatus").text(edit)
    }
    val remaining = readerImageUrls(html).groupingBy { normalizeDownloadImageUrl(it) }.eachCount().toMutableMap()
    for (image in images) {
        val raw = image.text("url").takeIf { it.isNotBlank() } ?: continue
        val url = normalizeDownloadImageUrl(raw)
        val count = remaining[url] ?: 0
        if (count > 0) remaining[url] = count - 1
        else body.appendElement("img").attr("src", url).attr("alt", image.text("alt"))
    }
    return body.html()
}

private fun JsonObject.legacyPoll(): Poll {
    val options = rows("option").mapNotNull { row ->
        val id = row.int("option") ?: return@mapNotNull null
        PollOption(PollOptionId(id), row.text("optionName"), row.int("totalVoted"),
            (row["percentage"] as? JsonPrimitive)?.doubleOrNull, null)
    }
    val multiple = text("type") == "MultipleChoice"
    val info = text("pollInfo")
    val max = Regex("""最多可[选選]\s*(\d+)""").find(info)?.groupValues?.get(1)?.toIntOrNull()
    val count = Regex("""(\d+)\s*人""").find(info)?.groupValues?.get(1)?.toIntOrNull()
    return Poll(options, multiple, max ?: 1, count ?: 0, options.any { it.votes != null }, false, time("endTime").epoch ?: 0L)
}
