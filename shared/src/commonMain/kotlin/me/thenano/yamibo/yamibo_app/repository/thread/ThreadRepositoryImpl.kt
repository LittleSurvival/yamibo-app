package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.PostCaptcha
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.payload.DeletePostPayload
import io.github.littlesurvival.dto.payload.EditPostPayload
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.payload.ForumAttachmentDeletePayload
import io.github.littlesurvival.dto.payload.ForumAttachmentUploadPayload
import io.github.littlesurvival.dto.payload.NewThreadPayload
import io.github.littlesurvival.dto.payload.PostCommentPayload
import io.github.littlesurvival.dto.payload.PostPasswordPayload
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.payload.RatePayload
import io.github.littlesurvival.dto.payload.ReplyPayload
import io.github.littlesurvival.dto.payload.SetThreadTagsPayload
import io.github.littlesurvival.dto.payload.VotePayload
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.query.AlbumPhotosQuery
import io.github.littlesurvival.dto.query.ContentPage
import io.github.littlesurvival.dto.query.EditPostQuery
import io.github.littlesurvival.dto.query.FindPostQuery
import io.github.littlesurvival.dto.query.ForumAttachmentDeleteQuery
import io.github.littlesurvival.dto.query.ForumAttachmentListQuery
import io.github.littlesurvival.dto.query.ForumAttachmentQuery
import io.github.littlesurvival.dto.query.ForumAttachmentUploadQuery
import io.github.littlesurvival.dto.query.ForumImageQuery
import io.github.littlesurvival.dto.query.NewThreadQuery
import io.github.littlesurvival.dto.query.PostCommentListQuery
import io.github.littlesurvival.dto.query.PostCommentQuery
import io.github.littlesurvival.dto.query.PostPasswordQuery
import io.github.littlesurvival.dto.query.RateQuery
import io.github.littlesurvival.dto.query.ReaderQuery
import io.github.littlesurvival.dto.query.ReplyQuery
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.query.ThreadTagsQuery
import io.github.littlesurvival.dto.query.VoteQuery
import io.github.littlesurvival.dto.query.VotersQuery
import io.github.littlesurvival.dto.response.ForumFileResponse
import io.github.littlesurvival.dto.response.PostCommentFormResponse
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

/** Shares account-scoped page reads and post lookup across the Android and iOS readers. */
class ThreadRepositoryImpl(
    private val cookies: CookieStore,
    private val client: YamiboClient,
    factory: DiskCacheFactory,
) : ThreadRepository {
    private val pages = ThreadPageReads(factory, cookies)
    private val threadForums = factory.threadForums
    // can_vote describes group permission, not whether this viewer has already voted.
    // Keep confirmed votes across refreshes, bounded and isolated by the same cookie scope as pages.
    private val recentVotes = MutableStateFlow<List<Pair<String, ThreadId>>>(emptyList())

    private fun hasVoted(session: String, tid: ThreadId) =
        recentVotes.value.isNotEmpty() && (readerAccessScope(session) to tid) in recentVotes.value

    override suspend fun fetchThread(
        tid: ThreadId, authorId: UserId?, page: Int, reverse: Boolean, openerOnly: Boolean,
    ): YamiboResult<ThreadPage> = pages.fetch(tid, authorId, page, reverse, openerOnly) { session ->
        if (tid.value <= 0 || page <= 0 || (authorId != null && authorId.value <= 0)) return@fetch invalidRequest()
        if (openerOnly && authorId != null) return@fetch invalidRequest()
        val opener = if (authorId != null) threadForums.get(readerAccessScope(session), tid)?.authorId else null
        client.setNativeCookies(session)
        val api = client.forum.viewthread
        // Reader mode supplies stable OP ordering, including simultaneous posts and reverse paging.
        // Ordinary queries also support an arbitrary author. Never retry a permission failure.
        val reading = if (openerOnly || authorId != null && (opener == null || opener == authorId)) {
            api.read(ReaderQuery(tid, page, reverse))
        } else null
        val result = when {
            reading == null ||
                reading is YamiboResult.Success && !openerOnly && reading.value.thread.author.uid != authorId ||
                reading is YamiboResult.ApiFailure && reading.code in setOf(
                    "reader_author_unavailable", "reader_thread_unsupported", "platform_not_supported",
                ) -> api.get(ThreadQuery(tid, page, authorId, reverse = reverse, contentPage = ContentPage.All))
            else -> reading
        }
        result.flatMapSuccess { data ->
            val author = if (openerOnly && reading is YamiboResult.Success) {
                data.thread.author.uid.takeIf { it.value > 0 && data.thread.author.anonymous != true }
                    ?: return@flatMapSuccess invalidReaderPage()
            } else authorId
            data.readerPage(tid, author, reverse, hasVoted(session, tid), client)
        }
    }

    override suspend fun fetchThread(query: ThreadQuery) = request { session ->
        forum.viewthread.get(query).flatMapSuccess { page ->
            page.readerPage(query.threadId, query.authorId, query.reverse, hasVoted(session, query.threadId), client, query)
        }
    }

    override suspend fun fetchFindPost(tid: ThreadId, postId: PostId, authorId: UserId?) =
        fetchFindPost(FindPostQuery(postId, tid, authorId))

    override suspend fun fetchFindPost(query: FindPostQuery) = request { session ->
        forum.redirect.findpost.get(query).flatMapSuccess { page ->
            val tid = query.threadId ?: page.thread.tid
            if (tid.value <= 0 || page.locatedPostId?.let { it != query.postId } == true ||
                page.locatedPage?.let { it != page.pagination.page } == true
            ) return@flatMapSuccess invalidReaderPage()
            page.readerPage(tid, query.authorId, query.reverse, hasVoted(session, tid), client)
                .validatedThreadPage(tid, query.postId, authorId = query.authorId)
        }
    }

    override suspend fun fetchPostComments(query: PostCommentListQuery) = request {
        forum.misc.commentmore.get(query).flatMapSuccess { result ->
            if (result.pagination.page != query.page ||
                result.comments.any { it.tid != query.threadId || it.pid != query.postId }
            ) invalidReaderPage() else YamiboResult.Success(result)
        }
    }

    override suspend fun unlockPost(query: PostPasswordQuery, payload: PostPasswordPayload) = request {
        val revision = UserStore.accountRevision
        forum.ajax.postpw.post(query, payload).mapSuccess {
            ProtectedReaderPosts.unlocked(query, revision)
            clearCachedThread(query.threadId)
            it
        }
    }

    override suspend fun deletePost(query: EditPostQuery, payload: DeletePostPayload) = request {
        forum.post.edit.delete(query, payload).mapSuccess {
            clearCachedThread(query.threadId)
            it
        }
    }

    override suspend fun fetchThreadTags(query: ThreadTagsQuery) = request { forum.tag.get(query) }

    override suspend fun replaceThreadTags(query: ThreadTagsQuery, payload: SetThreadTagsPayload) = request {
        forum.tag.post(query, payload).mapSuccess {
            clearCachedThread(query.threadId)
            it
        }
    }

    override suspend fun fetchForumAttachment(query: ForumAttachmentQuery) = request { forum.attachment.get(query) }

    override suspend fun fetchForumImage(query: ForumImageQuery) = request { forum.image.get(query) }

    override suspend fun fetchProtectedReaderImage(uri: String): YamiboResult<ForumFileResponse> {
        val query = ProtectedReaderPosts.imageQuery(uri) ?: return invalidRequest()
        val result = fetchForumImage(query)
        return if (ProtectedReaderPosts.imageQuery(uri) == query) result else loginRequired()
    }

    override suspend fun fetchComicPages(tid: ThreadId, page: Int, reverse: Boolean) = request {
        forum.viewthread.comicpages.get(ReaderQuery(tid, page, reverse)).flatMapSuccess { result ->
            val nav = result.pagination
            if (result.tid != tid || result.orderType != (if (reverse) 1 else 0) || nav.page != page ||
                nav.pageSize <= 0 || nav.page > nav.totalPages.coerceAtLeast(1) ||
                result.images.any { it.pid.value <= 0 || it.url.isBlank() || it.occurrence < 0 || it.number <= 0 }
            ) invalidReaderPage() else YamiboResult.Success(result)
        }
    }

    override suspend fun addFavorite(tid: ThreadId, formHash: FormHash) = request {
        home.spacecp.favorite.post(AddFavoriteQuery(FavoriteTarget.Thread(tid)), FavoritePayload(formHash))
    }

    override suspend fun votePoll(fId: ForumId, tId: ThreadId, pollOptionIds: List<PollOptionId>, formHash: FormHash) =
        request { session ->
            forum.misc.votepoll.post(VoteQuery(fId, tId), VotePayload(formHash, pollOptionIds))
                .mapSuccess { response ->
                    val vote = readerAccessScope(session) to tId
                    recentVotes.update { previous -> (previous + vote).takeLast(64) }
                    response
                }
        }

    override suspend fun fetchRatePopoutPage(tId: ThreadId, pId: PostId) = request {
        forum.misc.rate.get(RateQuery(tId, pId)).flatMapSuccess { form ->
            when {
                form.tid != tId || form.pid != pId -> invalidReaderPage()
                !form.viewer.isLoggedIn -> loginRequired()
                form.credits.isEmpty() || form.credits.distinctBy { it.id }.size != form.credits.size -> invalidReaderPage()
                else -> YamiboResult.Success(form)
            }
        }
    }

    override suspend fun fetchRateResults(tId: ThreadId, pId: PostId) = request {
        forum.misc.viewratings.get(RateQuery(tId, pId)).flatMapSuccess {
            if (it.tid != tId || it.pid != pId) invalidReaderPage() else YamiboResult.Success(it)
        }
    }

    override suspend fun fetchVoters(tId: ThreadId, pollOptionId: PollOptionId?, page: Int) = request {
        forum.misc.viewvote.get(VotersQuery(tId, pollOptionId, page)).flatMapSuccess {
            if (it.tid != tId) invalidReaderPage() else YamiboResult.Success(it)
        }
    }

    override suspend fun ratePost(
        tId: ThreadId,
        pId: PostId,
        scores: List<CreditScore>,
        reason: String,
        formHash: FormHash,
        noticeAuthor: Boolean,
    ) = request {
        forum.misc.rate.post(RateQuery(tId, pId), RatePayload(formHash, scores, reason, noticeAuthor))
    }

    override suspend fun fetchNewThreadForm(query: NewThreadQuery) = request {
        forum.post.newthread.get(query).flatMapSuccess { form ->
            if (form.forum.fid != query.forumId || form.special != (if (query.poll) 1 else 0)) invalidReaderPage()
            else YamiboResult.Success(form)
        }
    }

    override suspend fun createThread(query: NewThreadQuery, payload: NewThreadPayload) = request {
        forum.post.newthread.post(query, payload)
    }

    override suspend fun fetchReplyForm(query: ReplyQuery) = request {
        forum.post.reply.get(query).flatMapSuccess { form ->
            if (form.thread.fid != query.forumId || form.thread.tid != query.threadId || form.quote?.pid != query.quotePostId) {
                invalidReaderPage()
            } else YamiboResult.Success(form)
        }
    }

    override suspend fun replyToThread(query: ReplyQuery, payload: ReplyPayload) = request {
        forum.post.reply.post(query, payload)
    }

    override suspend fun fetchLatestPostSource(query: EditPostQuery) = request {
        forum.ajax.getpost.get(query).flatMapSuccess { source ->
            if (source.operation == "getpost" && source.tid == query.threadId && source.pid == query.postId) {
                YamiboResult.Success(source)
            } else invalidReaderPage()
        }
    }

    override suspend fun fetchEditForm(query: EditPostQuery) = request { forum.post.edit.get(query) }

    override suspend fun editPost(query: EditPostQuery, payload: EditPostPayload) = request {
        forum.post.edit.post(query, payload)
    }

    override suspend fun fetchSmileys() = request { misc.smiley.get() }

    override suspend fun fetchEditorPhotos(query: AlbumPhotosQuery) = request { forum.post.albumphoto.get(query) }

    override suspend fun fetchEditorAttachments(query: ForumAttachmentListQuery, imagesOnly: Boolean) = request {
        if (imagesOnly) forum.ajax.imagelist.get(query) else forum.ajax.attachlist.get(query)
    }

    override suspend fun uploadForumAttachment(query: ForumAttachmentUploadQuery, payload: ForumAttachmentUploadPayload) =
        request { misc.swfupload.post(query, payload) }

    override suspend fun deleteForumAttachments(query: ForumAttachmentDeleteQuery, payload: ForumAttachmentDeletePayload) =
        request { forum.ajax.deleteattach.post(query, payload) }

    override suspend fun fetchCommentForm(tId: ThreadId, pId: PostId) = request {
        forum.misc.comment.get(PostCommentQuery(tId, pId))
    }

    override suspend fun fetchCommentCaptcha(captcha: PostCaptcha) = request {
        misc.seccode.get(captcha)
    }

    override suspend fun commentPost(form: PostCommentFormResponse, message: String, verification: PostVerification?) = request {
        val hash = form.formHash ?: return@request loginRequired()
        if (!form.canSubmit || !form.viewer.isLoggedIn) return@request invalidRequest()
        forum.post.reply.post(PostCommentQuery(form.tid, form.pid), PostCommentPayload(hash, message, verification))
    }

    private suspend fun <T> request(block: suspend YamiboClient.(String) -> YamiboResult<T>) = withContext(Dispatchers.Default) {
        val session = cookies.load().orEmpty()
        client.setNativeCookies(session)
        val response = try {
            client.block(session)
        } catch (_: IllegalArgumentException) {
            // Query constructors reject invalid IDs, empty form hashes and duplicate choices before sending.
            invalidRequest()
        }
        val current = cookies.load().orEmpty()
        if (current != session && readerAccessScope(current) != readerAccessScope(session)) loginRequired() else response
    }

    override fun knownPageForPost(tid: ThreadId, author: UserId?, pid: PostId) = pages.pageOf(tid, author, pid)
    override fun cachedThreadPages(tid: ThreadId, authorId: UserId?) = pages.cachedPages(tid, authorId)
    override fun getCachedThread(tid: ThreadId, authorId: UserId?, page: Int) = pages.get(tid, authorId, page)
    override fun setCachedThread(tid: ThreadId, authorId: UserId?, page: Int, threadPage: ThreadPage) =
        pages.set(tid, authorId, page, threadPage)

    override fun clearCachedThread(tid: ThreadId) = pages.clear(tid)
}
