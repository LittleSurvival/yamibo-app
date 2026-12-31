package me.thenano.yamibo.yamibo_app.thread.editor

import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.value.AnnouncementId
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.forum.IForumScreen
import me.thenano.yamibo.yamibo_app.message.IMessageCenterScreen
import me.thenano.yamibo.yamibo_app.message.IPrivateMessageScreen
import me.thenano.yamibo.yamibo_app.message.MessageCenterTab
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.SpaceTab
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen
import me.thenano.yamibo.yamibo_app.userspace.UserSpaceSection
import me.thenano.yamibo.yamibo_app.userspace.userSpaceDestination
import org.junit.Assert.*
import org.junit.Test

class PostReviewTest {
    private val fid = ForumId(2)
    private val tid = ThreadId(3)
    private val pid = PostId(7)

    @Test fun newThreadChecksTheCorrectBoardWithoutDroppingItsCaller() {
        val target = IForumEditorScreen(fid)
        val result = ForumEditorState(target, 2).postReview(false)
        val board = result.native as IForumScreen
        assertEquals(fid, board.fid)
        assertNotEquals(IForumScreen(fid, "caller").id, board.id)
        assertEquals("https://bbs.yamibo.com/forum.php?mod=forumdisplay&fid=2", result.website)
    }

    @Test fun repliesAndQuotesOpenNewestFirst() {
        for (quote in listOf(null, pid)) {
            val target = IForumEditorScreen(fid, tid, quotePid = quote)
            val result = ForumEditorState(target, 2).postReview(false)
            val reader = result.native as IThreadReaderScreen
            assertEquals(tid, reader.tid)
            assertEquals(ThreadOrder.Descending, reader.viewQuery?.orderType)
            assertNull(reader.targetPid)
            assertNotEquals(IThreadReaderScreen(tid, "caller", viewQuery = reader.viewQuery).id, reader.id)
            assertEquals("https://bbs.yamibo.com/forum.php?mod=viewthread&tid=3", result.website)
        }
    }

    @Test fun editsRequestTheExactPost() {
        val target = IForumEditorScreen(fid, tid, editPid = pid)
        val reader = ForumEditorState(target, 2).postReview(false).native as IThreadReaderScreen
        assertEquals(pid, reader.targetPid)
        assertEquals(pid, reader.viewQuery?.postId)
        assertEquals(tid, reader.viewQuery?.threadId)
    }

    @Test fun privateDraftAndUnknownBoardHaveSafeFallbacks() {
        val draft = ForumEditorState(IForumEditorScreen(fid), 2).postReview(true)
        assertNull(draft.native)
        assertTrue(draft.website.endsWith("home.php?mod=space&do=thread&view=me&type=thread&filter=save"))
        val unknown = ForumEditorState(IForumEditorScreen(), 2).postReview(false)
        assertNull(unknown.native)
        assertFalse(unknown.website.contains("null"))
    }

    @Test fun callerAndDestinationHaveDistinctIdentities() {
        val space = IUserSpaceScreen()
        assertNotEquals(space.id, InAppLinkTarget.AvatarEditor.userSpaceDestination().id)
        assertNotEquals(space.id, InAppLinkTarget.ProfileEditor(null).userSpaceDestination().id)
        val friend = InAppLinkTarget.ManageFriend(UserId(4), 2, false).userSpaceDestination()
        assertEquals(UserSpaceSection.Friends, friend.group)
        assertEquals(2, friend.initialPage)
        val list = InAppLinkTarget.SpaceList(SpaceTab.MyBlogs, UserId(3), 4).userSpaceDestination()
        assertEquals(UserSpaceSection.Blogs, list.group)
        assertEquals(UserId(3), list.userId)
        assertEquals(4, list.initialPage)
        assertNotEquals(IMessageCenterScreen().id, IMessageCenterScreen(composeOnOpen = true).id)
        assertNotEquals(
            IMessageCenterScreen(MessageCenterTab.Announcements).id,
            IMessageCenterScreen(MessageCenterTab.Announcements, announcementId = AnnouncementId(3)).id
        )
        val group = ConversationId(9)
        assertNotEquals(
            IPrivateMessageScreen(toUser = null, plid = group).id,
            IPrivateMessageScreen(toUser = null, plid = group, initialPage = 3).id,
        )
    }
}
