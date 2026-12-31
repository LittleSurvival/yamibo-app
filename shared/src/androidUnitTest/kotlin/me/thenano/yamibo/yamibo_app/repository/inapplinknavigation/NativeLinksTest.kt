package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.ProfileSection
import io.github.littlesurvival.dto.model.TimeInfo
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.value.*
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget.*
import me.thenano.yamibo.yamibo_app.repository.thread.inlineAttachment
import org.junit.Assert.*
import org.junit.Test

class NativeLinksTest {
    private fun link(path: String, uid: Int = 2) =
        yamiboLink(normalizeYamiboUrl("home.php?mod=$path"))!!.let { resolveSdkLink(it, uid) }

    @Test fun profileAndAvatar() {
        assertEquals(ProfileEditor(null), link("spacecp&ac=profile"))
        assertEquals(ProfileEditor(ProfileSection.Info), link("spacecp&ac=profile&op=info&mobile=2"))
        assertEquals(AvatarEditor, link("spacecp&ac=avatar&uid=2"))
        assertEquals(UserSpaceTarget(UserId(2)), link("space&do=profile"))
        assertTrue(link("spacecp&ac=profile&op=verify") is WebOnlyTarget)
        assertTrue(link("spacecp&ac=profile&op=password") is WebOnlyTarget)
    }

    @Test fun noMutationsAndNoCrossAccountEditors() {
        for (path in listOf("spacecp&ac=profile&uid=3", "spacecp&ac=avatar&uid=3",
            "spacecp&ac=avatar&delete=1", "spacecp&ac=pm&op=delete", "spacecp&ac=pm&pmsubmit=1",
            "spacecp&ac=friend&op=blacklist&subop=delete", "spacecp&ac=friend&op=ignore&uid=3",
            "spacecp&ac=profile&uid=2&uid=4", "spacecp&ac=profile&uid=bad", "spacecp&ac=pm&formhash=xyz")) {
            assertTrue(path, link(path) is WebOnlyTarget)
        }
        assertTrue(link("spacecp&ac=pm", 0) is WebOnlyTarget)
        assertTrue(link("spacecp&ac=avatar", 0) is WebOnlyTarget)
        assertNull(yamiboLink("https://bbs.yamibo.com.evil.example/home.php?mod=spacecp&ac=profile"))
    }

    @Test fun friends() {
        assertEquals(SpaceList(SpaceTab.FriendRequests, page = 2), link("spacecp&ac=friend&op=request&page=2"))
        assertEquals(SpaceList(SpaceTab.Blacklist), link("space&do=friend&view=blacklist"))
        assertEquals(SpaceList(SpaceTab.Friends), link("spacecp&ac=friend"))
        assertEquals(SpaceList(SpaceTab.Visitors), link("space&do=friend&view=visitor"))
        assertEquals(SpaceList(SpaceTab.Traces), link("space&do=friend&view=trace"))
        assertEquals(SpaceList(SpaceTab.Online), link("space&do=friend&view=online"))
        assertEquals(AddFriend(UserId(9)), link("spacecp&ac=friend&op=add&uid=9"))
        assertEquals(ManageFriend(UserId(8), 1, editNote = true), link("spacecp&ac=friend&op=editnote&uid=8"))
        assertTrue(link("space&do=friend&uid=3") is WebOnlyTarget)
    }

    @Test fun messages() {
        assertEquals(ComposeMessage, link("spacecp&ac=pm&mobile=2"))
        assertEquals(ComposeMessage, link("spacecp&ac=pm&op=send"))
        assertEquals(PrivateMessage(UserId(7)), link("spacecp&ac=pm&touid=7"))
        assertEquals(PrivateMessage(null), link("space&do=pm"))
        assertEquals(PrivateMessage(UserId(7)), link("space&do=pm&subop=view&touid=7#last"))
        assertEquals(GroupMessage(ConversationId(20), 3), link("space&do=pm&subop=view&plid=20&type=1&page=3"))
        assertEquals(GroupMessage(ConversationId(20), null), link("space&do=pm&subop=view&plid=20&type=1&daterange=2#last"))
        assertEquals(Announcements(AnnouncementId(5)), link("space&do=pm&subop=viewg&pmid=5"))
        assertEquals(Announcements(page = 3), link("space&do=pm&filter=announcepm&page=3"))
        assertEquals(Notices, link("space&do=notice"))
    }

    @Test fun rejectAmbiguousMailboxLinks() {
        for (suffix in listOf("plid=20", "plid=20&type=0", "plid=0&type=1", "plid=20&type=1&touid=7",
            "plid=20&type=1&chatpmmember=1", "plid=20&type=1&page=0", "plid=2&plid=3&type=1",
            "touid=-1", "touid=99999999999999")) {
            assertTrue(suffix, link("space&do=pm&subop=view&$suffix") is WebOnlyTarget)
        }
        assertTrue(link("spacecp&ac=pm&touid=0") is WebOnlyTarget)
        assertTrue(link("space&do=pm&subop=viewg&pmid=0") is WebOnlyTarget)
    }

    @Test fun listsAndDetails() {
        assertEquals(SpaceList(SpaceTab.MyBlogs), link("space&do=blog&view=me"))
        assertEquals(SpaceList(SpaceTab.FriendBlogs), link("space&do=blog"))
        assertEquals(SpaceList(SpaceTab.FriendBlogs), link("space&do=blog&view=we"))
        assertEquals(SpaceList(SpaceTab.MyBlogs, UserId(13), 2), link("space&do=blog&uid=13&page=2"))
        assertEquals(SpaceList(SpaceTab.ViewAllBlogs, order = BlogOrder.Hot), link("space&do=blog&view=all&order=hot"))
        assertNull(link("space&uid=9&do=blog&id=12"))
        assertEquals(BlogEditor(BlogId(7)), link("spacecp&ac=blog&op=edit&blogid=7"))
        assertEquals(SpaceList(SpaceTab.Replies, UserId(9), 3), link("space&do=thread&uid=9&type=reply&view=me&page=3"))
        assertEquals(SpaceList(SpaceTab.Threads), link("space&do=thread&view=me&type=thread"))
        assertTrue(link("space&do=thread&view=all") is WebOnlyTarget)
        assertTrue(link("space&do=blog&uid=bad") is WebOnlyTarget)
        assertTrue(link("space&do=blog&classid=5") is WebOnlyTarget)
    }

    @Test fun rejectUnsupportedFiltersAndMixedControls() {
        for (path in listOf(
            "space&do=friend&view=online&type=near",
            "space&do=friend&view=online&type=friend",
            "space&do=friend&group=2",
            "space&do=thread&view=me&type=thread&filter=save",
            "space&do=thread&view=we",
            "space&do=thread&view=all",
            "space&do=thread",
            "space&do=pm&subop=setting",
            "space&do=pm&ac=profile",
            "space&do=pm&filter=unrecognized",
            "spacecp&ac=friend&op=add&uid=16777216",
            "spacecp&ac=friend&op=changegroup&uid=16777216",
            "spacecp&ac=friend&op=add&uid=2",
            "spacecp&ac=friend&op=blacklist&start=20",
            "spacecp&ac=profile&do=pm",
            "spacecp&ac=pm&op=send&pmid=1",
        )) assertTrue(path, link(path) is WebOnlyTarget)
    }

    @Test fun nativePagesRetainScope() {
        assertEquals(PrivateMessage(null, 3), link("space&do=pm&view=inbox&page=3"))
        assertEquals(PrivateMessage(UserId(9), 2), link("space&do=pm&subop=view&touid=9&page=2"))
        assertEquals(PrivateMessage(UserId(9)), link("spacecp&ac=pm&op=send&touid=9&pmid=12&mobile=2"))
        assertEquals(SpaceList(SpaceTab.Online), link("space&do=friend&view=online&type=member"))
        assertEquals(ManageFriend(UserId(3), 4, false), link("spacecp&ac=friend&op=changegroup&uid=3&page=4"))
        assertEquals(
            SpaceList(SpaceTab.Threads, UserId(3), 2),
            link("space&uid=3&do=thread&view=me&type=thread&order=dateline&from=space&page=2"),
        )
    }

    private val file = Attachment(
        aid = AttachmentId(11), filename = "note.txt", fileSize = 199, description = "",
        timeUpload = TimeInfo(""), downloads = 0, isImage = false, canDownload = true,
        downloadUrl = "https://bbs.yamibo.com/forum.php?mod=attachment&aid=opaque%3D",
        sourceUrl = "", thumbnailUrl = "", apiSourceUrl = "", apiThumbnailUrl = "",
        apiDownloadUrl = "https://bbs.yamibo.com/source/plugin/yami_restful_api/v1/forum.php?mod=attachment&aid=11"
    )

    @Test fun attachmentsRespectExplicitPostAndThread() {
        fun from(url: String) = listOf(file).inlineAttachment(url, PostId(42), ThreadId(3))
        assertSame(file, from(file.apiDownloadUrl + "&pid=42&tid=3"))
        assertNull(from(file.apiDownloadUrl + "&pid=43"))
        assertNull(from(file.apiDownloadUrl + "&tid=4"))
        assertNull(from(file.apiDownloadUrl + "&pid=42&pid=43"))
        assertNull(from(file.downloadUrl + "&tid=oops"))
        assertNull(listOf(file, file).inlineAttachment(file.downloadUrl, PostId(42), ThreadId(3)))
        assertNull(listOf(file.copy(fileSize = -1)).inlineAttachment(file.downloadUrl, PostId(42), ThreadId(3)))
    }

    @Test fun attachmentIdentity() {
        val files = listOf(file)
        for (url in listOf(file.apiDownloadUrl, file.downloadUrl, "/forum.php?mod=attachment&amp;aid=11",
            "forum.php?aid=11&mod=attachment&mobile=2", "forum.php?mod=attachment&aid=opaque%3D")) {
            assertSame(url, file, files.inlineAttachment(url, PostId(42), ThreadId(3)))
        }
        for (url in listOf("https://example.com/forum.php?mod=attachment&aid=11",
            "https://bbs.yamibo.com:8443/forum.php?mod=attachment&aid=11",
            "forum.php?mod=attachment&aid=10", "forum.php?mod=attachment&aid=11&aid=10",
            "forum.php?mod=attachment&aid=other", "forum.php?mod=attachpay&aid=11",
            "note.txt", "forum.php?mod=attachment&aid=0")) {
            assertNull(url, files.inlineAttachment(url, PostId(42), ThreadId(3)))
        }
        assertNull(listOf(file.copy(canDownload = false)).inlineAttachment(file.downloadUrl, PostId(42), ThreadId(3)))
        assertNull(listOf(file.copy(aid = AttachmentId(0))).inlineAttachment(file.downloadUrl, PostId(42), ThreadId(3)))
        assertNull(emptyList<Attachment>().inlineAttachment(file.downloadUrl, PostId(42), ThreadId(3)))
    }
}
