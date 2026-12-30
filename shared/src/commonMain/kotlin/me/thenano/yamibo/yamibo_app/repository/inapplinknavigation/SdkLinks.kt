package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.query.ContentPage
import io.github.littlesurvival.dto.query.DebateStand
import io.github.littlesurvival.dto.query.TagContentType
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.AlbumId
import io.github.littlesurvival.dto.value.AlbumPictureId
import io.github.littlesurvival.dto.value.ArticleId
import io.github.littlesurvival.dto.value.BlogCommentId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ShareId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.ktor.http.Parameters
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository

/** Only resolve a form or a read. Links never submit, delete or grant access. */
internal fun resolveSdkLink(url: Url, currentUid: Int): InAppLinkTarget? {
    val params = url.parameters
    val mod = params["mod"]
    val web = InAppLinkTarget.WebOnlyTarget(url.toString())
    val page = params.id("page") ?: 1
    when (url.encodedPath) {
        "/misc.php" -> if (mod == "tag") {
            val id = params.id("id")?.let(::TagId)
            val name = params["name"]?.trim()?.takeIf(String::isNotEmpty)
            val type = when (params["type"]) {
                "blog" -> TagContentType.Blogs
                "thread" -> TagContentType.Threads
                null, "", "countitem" -> null
                else -> return web
            }
            if (id != null && params["type"].isNullOrEmpty()) {
                return InAppLinkTarget.TagDetailTarget(id, name ?: "Tag ${id.value}", page)
            }
            return InAppLinkTarget.Tags(id, name, type, page)
        }
        "/forum.php" -> when (mod) {
            "post" -> return params.editorLink() ?: web
            "viewthread" -> {
                if (params["goto"] == null && params["pid"] == null && !url.fragment.startsWith("pid")) {
                    params.threadOptions(page)?.let { query ->
                        return InAppLinkTarget.ThreadReaderTarget(
                            query.threadId, "Thread ${query.threadId.value}", ReadHistoryRepository.ThreadEntryType.Normal,
                            query.authorId, page, query.postId, query,
                        )
                    }
                }
            }
        }
        "/home.php" -> {
            val owner = params.id("uid")
            val self = !params.contains("uid") || owner == currentUid
            if (mod == "spacecp") {
                if (params.names().any { it.endsWith("submit") || it == "delete" }) return web
                return when (params["ac"]) {
                    "blog" -> if (self && params["op"] in listOf(null, "edit", "add")) {
                        val id = params.id("blogid")?.let(::BlogId)
                        if (params["op"] == "edit" && id == null) web else InAppLinkTarget.BlogEditor(id)
                    } else web
                    "class" -> if (self && params["op"] == null) InAppLinkTarget.BlogManager else web
                    "album", "upload" -> if (self && params["op"] == null) InAppLinkTarget.Albums(
                        params.id("albumid")?.let(::AlbumId), null,
                    ) else web
                    "pm" -> params.id("touid")?.takeIf { params["op"] in listOf(null, "send") }
                        ?.let { InAppLinkTarget.PrivateMessage(UserId(it)) } ?: web
                    "comment" -> params.commentLink() ?: web
                    else -> web
                }
            }
            if (mod == "space") when (params["do"]) {
                "favorite" -> {
                    if (!self) return web
                    val type = when (params["type"]) {
                        null, "thread" -> FavoriteType.Thread
                        "group" -> FavoriteType.Group
                        "forum" -> FavoriteType.Forum
                        "album" -> FavoriteType.Album
                        "blog" -> FavoriteType.Blog
                        else -> return web
                    }
                    return InAppLinkTarget.WebsiteFavorites(type)
                }
                "pm" -> {
                    if (params["subop"] !in listOf(null, "view", "viewpm") || params.contains("plid")) return web
                    return InAppLinkTarget.PrivateMessage(params.id("touid")?.let(::UserId))
                }
                "notice" -> return InAppLinkTarget.Notices
                "album" -> {
                    if (!self) return web
                    val pic = params.id("picid")?.let(::AlbumPictureId)
                    val album = params["albumid"]?.toIntOrNull()?.takeIf { it >= 0 }?.let(::AlbumId)
                    return InAppLinkTarget.Albums(if (pic == null) album else null, pic)
                }
            }
        }
    }
    return null
}

private fun Parameters.id(name: String) = this[name]?.toIntOrNull()?.takeIf { it > 0 }

private fun Parameters.editorLink(): InAppLinkTarget? {
    // The mobile site adds reppost=0 to plain replies. A real reppost is not a quote.
    if (contains("reppost") && (this["action"] != "reply" || this["reppost"] != "0")) return null
    if (names().any { it !in setOf("mod", "action", "special", "fid", "tid", "pid", "repquote", "mobile", "reppost",
            "extra", "page", "infloat", "inajax", "handlekey", "from", "simple") }) return null
    val fid = id("fid")?.let(::ForumId)
    val tid = id("tid")?.let(::ThreadId)
    return when (this["action"]) {
        "newthread" -> if (fid != null && this["special"] in listOf(null, "0", "1")) {
            InAppLinkTarget.ForumEditor(fid, poll = this["special"] == "1")
        } else null
        "reply" -> if (tid != null) {
            val quote = id("repquote")?.let(::PostId)
            if (contains("repquote") && quote == null) null else InAppLinkTarget.ForumEditor(fid, tid, quote = quote)
        } else null
        "edit" -> if (tid != null) id("pid")?.let { InAppLinkTarget.ForumEditor(fid, tid, edit = PostId(it)) } else null
        else -> null
    }
}

private fun Parameters.commentLink(): InAppLinkTarget? {
    if (this["op"] !in listOf(null, "reply")) return null
    val id = id("id") ?: return null
    val target = when (this["idtype"]) {
        "blogid" -> SpaceCommentTarget.Blog(BlogId(id))
        "picid" -> SpaceCommentTarget.Photo(AlbumPictureId(id))
        "sid" -> SpaceCommentTarget.Share(ShareId(id))
        "uid" -> SpaceCommentTarget.Wall(UserId(id))
        else -> return null
    }
    val reply = id("cid")?.let(::BlogCommentId)
    if (this["op"] == "reply" && reply == null) return null
    return InAppLinkTarget.SpaceComment(target, reply)
}

private fun Parameters.threadOptions(page: Int): ThreadQuery? {
    val tid = id("tid") ?: return null
    val order = when (this["ordertype"]) {
        "0" -> ThreadOrder.Ascending
        "1" -> ThreadOrder.Descending
        "2" -> ThreadOrder.NativeAscending
        else -> null
    }
    val part = when (val value = this["cp"]) {
        "all" -> ContentPage.All
        else -> value?.toIntOrNull()?.takeIf { it >= 0 }?.let(ContentPage::Part)
    }
    val query = ThreadQuery(
        ThreadId(tid), page, authorId = id("authorid")?.let(::UserId), postId = id("viewpid")?.let(::PostId),
        orderType = order, stand = this["stand"]?.toIntOrNull()?.let { DebateStand.entries.getOrNull(it) },
        archiveId = id("archiveid"), contentPage = part,
        checkRush = this["checkrush"]?.takeIf { it == "1" || it == "0" }?.let { it == "1" },
    )
    return query.takeUnless { it == ThreadQuery(ThreadId(tid), page) }
}

/** Portal article and other members' album contents still need the website. Their favorite actions do not. */
fun websiteFavoriteLink(url: String): AddFavoriteQuery? {
    if (!isYamiboUrl(url)) return null
    val link = runCatching { Url(url) }.getOrNull() ?: return null
    val params = link.parameters
    return when {
        link.encodedPath == "/portal.php" && params["mod"] == "view" ->
            params.id("aid")?.let { AddFavoriteQuery(FavoriteTarget.Article(ArticleId(it))) }
        link.encodedPath == "/home.php" && params["mod"] == "space" && params["do"] == "album" -> {
            val album = params.id("albumid") ?: return null
            val owner = params.id("uid") ?: return null
            AddFavoriteQuery(FavoriteTarget.Album(AlbumId(album)), UserId(owner))
        }
        else -> null
    }
}
