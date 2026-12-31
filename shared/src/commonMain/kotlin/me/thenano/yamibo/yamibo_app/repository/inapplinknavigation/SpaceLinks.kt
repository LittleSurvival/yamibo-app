package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.model.ProfileSection
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.value.AnnouncementId
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.UserId
import io.ktor.http.Parameters
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget.SpaceList

/** Discuz uses uid for a space owner, touid for a message recipient and plid for a conversation. */
internal fun Url.spaceLink(currentUid: Int): InAppLinkTarget? {
    val params = parameters
    val control = params["mod"] == "spacecp"
    if (!control && params["mod"] != "space") return null
    val action = if (control) params["ac"] else params["do"]
    val web = InAppLinkTarget.WebOnlyTarget(toString())
    val owner = params.id("uid")?.let(::UserId)
    val self = !params.contains("uid") || owner?.value == currentUid
    val page = params.id("page") ?: 1
    if (params.names().any { params.getAll(it)?.size != 1 || it.endsWith("submit") || it == "delete" }) return web
    if (params.contains("page") && params.id("page") == null) return web
    if (control && params.contains("do") || !control && params.contains("ac")) return web

    if (control) {
        if (action !in setOf("profile", "avatar", "friend", "pm")) return null
        if (currentUid <= 0) return web
        if (action == "friend") return params.friendControl(self, page) ?: web
        if (!self) return web
        return when (action) {
            "profile" -> if (params.only("op")) params.profileForm() ?: web else web
            "avatar" -> if (params.only()) InAppLinkTarget.AvatarEditor else web
            else -> params.messageForm() ?: web
        }
    }

    return when (action) {
        "pm" -> if (self) params.mailbox(page) ?: web else web
        "friend" -> if (self && currentUid > 0) params.friends(page) ?: web else web
        "blog", "thread" -> {
            if (action == "blog" && (params.contains("id") || params.contains("blogid"))) return null
            if (params.contains("uid") && owner == null) return web
            val user = owner?.takeUnless { self }
            if (action == "blog") params.blogs(user, page) ?: web else params.threads(user, page) ?: web
        }
        "profile", null -> if (self && currentUid > 0) InAppLinkTarget.UserSpaceTarget(UserId(currentUid)) else null
        else -> null
    }
}

/** Only open supported views. Never translate an action, a filter or a malformed target into a different one. */
private fun Parameters.only(vararg fields: String) = names().all {
    it in fields || it in setOf("mod", "ac", "do", "uid", "mobile", "from", "infloat", "inajax", "handlekey")
}

private fun Parameters.profileForm(): InAppLinkTarget? {
    val section = when (this["op"]) {
        null -> null
        "base" -> ProfileSection.Base
        "contact" -> ProfileSection.Contact
        "edu" -> ProfileSection.Education
        "work" -> ProfileSection.Work
        "info" -> ProfileSection.Info
        else -> return null
    }
    return InAppLinkTarget.ProfileEditor(section)
}

private fun Parameters.friendControl(self: Boolean, page: Int): InAppLinkTarget? {
    if (!only("op", "page", "start") || contains("start") && this["start"] != "0") return null
    val operation = this["op"]
    if (operation == "add") {
        val uid = id("uid")?.takeIf { !self && it <= 16_777_215 } ?: return null
        return InAppLinkTarget.AddFriend(UserId(uid))
    }
    if (operation == "changegroup" || operation == "editnote") {
        val friend = id("uid")?.takeIf { !self && it <= 16_777_215 } ?: return null
        return InAppLinkTarget.ManageFriend(UserId(friend), page, editNote = operation == "editnote")
    }
    if (!self) return null
    val tab = when (operation) {
        null, "group" -> SpaceTab.Friends
        "request" -> SpaceTab.FriendRequests
        "blacklist" -> SpaceTab.Blacklist
        else -> return null
    }
    return SpaceList(tab, page = page)
}

private fun Parameters.friends(page: Int): SpaceList? {
    if (!only("view", "type", "page", "group")) return null
    if (contains("type") && (this["view"] != "online" || this["type"] != "member")) return null
    if (contains("group") && this["group"] != "-1") return null
    val tab = when (this["view"]) {
        null, "me" -> SpaceTab.Friends
        "online" -> SpaceTab.Online
        "visitor" -> SpaceTab.Visitors
        "trace" -> SpaceTab.Traces
        "blacklist" -> SpaceTab.Blacklist
        else -> return null
    }
    return SpaceList(tab, page = page)
}

private fun Parameters.blogs(user: UserId?, page: Int): SpaceList? {
    if (!only("view", "order", "page", "classid", "catid") ||
        listOf("classid", "catid").any { contains(it) && this[it] != "0" }) return null
    val tab = when (this["view"]) {
        null -> if (contains("uid") || this["from"] == "space") SpaceTab.MyBlogs else SpaceTab.FriendBlogs
        "me" -> SpaceTab.MyBlogs
        "we" -> SpaceTab.FriendBlogs
        "all" -> SpaceTab.ViewAllBlogs
        else -> return null
    }
    if (user != null && tab != SpaceTab.MyBlogs) return null
    val order = when (this["order"]) {
        null, "dateline" -> BlogOrder.Latest
        "hot" -> if (tab == SpaceTab.ViewAllBlogs) BlogOrder.Hot else return null
        else -> return null
    }
    return SpaceList(tab, user, page, order)
}

private fun Parameters.threads(user: UserId?, page: Int): SpaceList? {
    if (!only("view", "type", "page", "order") || this["view"] !in listOf(null, "me")) return null
    if (this["order"] !in listOf(null, "dateline")) return null
    // The site's unqualified thread feed is the friends feed, which is not a member's posts.
    if (!contains("view") && !contains("uid") && !contains("type")) return null
    return when (this["type"]) {
        null, "thread" -> SpaceList(SpaceTab.Threads, user, page)
        "reply" -> SpaceList(SpaceTab.Replies, user, page)
        else -> null
    }
}

private fun Parameters.messageForm(): InAppLinkTarget? {
    if (this["op"] !in listOf(null, "send")) return null
    if (!contains("touid")) return InAppLinkTarget.ComposeMessage.takeIf { only("op") }
    if (!only("op", "touid", "pmid", "daterange")) return null
    return id("touid")?.let { InAppLinkTarget.PrivateMessage(UserId(it)) }
}

private fun Parameters.mailbox(page: Int): InAppLinkTarget? {
    val subop = this["subop"]
    if (subop == "viewg") {
        if (!only("subop", "pmid")) return null
        return id("pmid")?.let { InAppLinkTarget.Announcements(AnnouncementId(it)) }
    }
    if (subop !in listOf(null, "view", "viewpm")) return null
    if (contains("plid")) {
        // The website also uses plid for single conversations and member management.
        if (subop != "view" || this["type"] != "1" || !only("subop", "plid", "type", "daterange", "page")) return null
        return id("plid")?.let { InAppLinkTarget.GroupMessage(ConversationId(it), id("page")) }
    }
    if (this["filter"] == "announcepm" && subop == null && only("filter", "page")) {
        return InAppLinkTarget.Announcements(page = page)
    }
    if (contains("touid")) {
        if (!only("subop", "touid", "page", "daterange", "type") || this["type"] !in listOf(null, "0")) return null
        return id("touid")?.let { InAppLinkTarget.PrivateMessage(UserId(it), id("page")) }
    }
    if (subop != null || !only("view", "page") || this["view"] !in listOf(null, "inbox")) return null
    return InAppLinkTarget.PrivateMessage(null, id("page"))
}
