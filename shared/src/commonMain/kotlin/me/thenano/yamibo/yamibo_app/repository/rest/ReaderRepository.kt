package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.forum.misc.CreditScore
import io.github.littlesurvival.rest.forum.misc.RateQuery
import io.github.littlesurvival.rest.forum.misc.RateRequest
import io.github.littlesurvival.rest.forum.misc.VotePollQuery
import io.github.littlesurvival.rest.forum.misc.VotePollRequest
import io.github.littlesurvival.rest.forum.post.reply.PostCommentQuery
import io.github.littlesurvival.rest.forum.post.reply.PostCommentRequest
import io.github.littlesurvival.rest.forum.redirect.findpost.FindPostQuery
import io.github.littlesurvival.rest.forum.viewthread.ViewThreadQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.model.page.ThreadPage
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.thread.ThreadPageReads
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.repository.thread.validatedThreadPage
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore

/** Both platforms share the page, account and author boundaries. Only cookie import differs. */
internal class ReaderRepository(
    private val cookies: CookieStore,
    private val client: YamiboClient,
    factory: DiskCacheFactory,
    private val importCookie: YamiboClient.(String) -> Unit = { setCookie(it) },
) : ThreadRepository {
    private val pages = ThreadPageReads(factory, cookies)
    private val threadForums = factory.threadForums
    // can_vote describes group permission, not whether this viewer has already voted.
    // Keep confirmed votes across refreshes, bounded and isolated by the same cookie scope as pages.
    private val recentVotes = MutableStateFlow<List<Pair<String, ThreadId>>>(emptyList())

    private fun hasVoted(session: String, tid: ThreadId) =
        recentVotes.value.isNotEmpty() && (readerAccessScope(session) to tid) in recentVotes.value

    override suspend fun fetchThread(
        tid: ThreadId, authorId: UserId?, page: Int, reverse: Boolean,
    ): YamiboResult<ThreadPage> = pages.fetch(tid, authorId, page, reverse) { session ->
        if (tid.value <= 0 || page <= 0 || (authorId != null && authorId.value <= 0)) return@fetch invalidRequest()
        val opener = authorId != null && threadForums.get(readerAccessScope(session), tid)?.authorId == authorId
        client.importCookie(session)
        val api = client.forum.viewthread
        // Reader mode has stable ordering for simultaneous replies and a separate reverse-page count.
        // An arbitrary author's posts and the full discussion require the ordinary query.
        val reading = if (opener) api.read(tid, page, reverse) else null
        val result = when {
            reading == null || reading is YamiboResult.ApiFailure && reading.code in setOf(
                "reader_author_unavailable", "reader_thread_unsupported", "platform_not_supported",
            ) -> api.get(ViewThreadQuery(tid, page, authorId, reverse = reverse))
            else -> reading
        }
        result.flatMapSuccess { it.readerPage(tid, authorId, reverse, hasVoted(session, tid)) }
    }

    override suspend fun fetchFindPost(tid: ThreadId, postId: PostId, authorId: UserId?) = request { session ->
        forum.redirect.findpost.get(FindPostQuery(postId, tid, authorId))
            .flatMapSuccess { it.readerPage(tid, authorId, reverse = false, voted = hasVoted(session, tid)) }
            .validatedThreadPage(tid, postId, authorId = authorId)
    }

    override suspend fun addFavorite(tid: ThreadId, formHash: FormHash) = request {
        addThreadFavorite(tid, formHash)
    }

    override suspend fun votePoll(fId: ForumId, tId: ThreadId, pollOptionIds: List<PollOptionId>, formHash: FormHash) =
        request { session ->
            forum.misc.votepoll.post(VotePollQuery(fId, tId), VotePollRequest(formHash, pollOptionIds))
                .mapSuccess {
                    val vote = readerAccessScope(session) to tId
                    recentVotes.update { previous -> (previous + vote).takeLast(64) }
                    it.message
                }
        }

    override suspend fun fetchRatePopoutPage(tId: ThreadId, pId: PostId) = request {
        forum.misc.rate.get(RateQuery(tId, pId)).flatMapSuccess {
            if (it.tid != tId || it.pid != pId) invalidReaderPage() else it.readerRateForm()
        }
    }

    override suspend fun fetchRateResults(tId: ThreadId, pId: PostId) = request {
        forum.misc.viewratings.get(RateQuery(tId, pId)).flatMapSuccess {
            if (it.tid != tId || it.pid != pId) invalidReaderPage() else YamiboResult.Success(it.readerRateResults())
        }
    }

    override suspend fun fetchVoters(tId: ThreadId, pollOptionId: PollOptionId?, page: Int) = request {
        forum.misc.viewvote.get(tId, pollOptionId, page).flatMapSuccess {
            if (it.tid != tId) invalidReaderPage() else YamiboResult.Success(it.readerVoters())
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
        forum.misc.rate.post(RateQuery(tId, pId), RateRequest(formHash, scores, reason, noticeAuthor))
            .mapSuccess { it.message }
    }

    override suspend fun commentPost(tId: ThreadId, pId: PostId, message: String, formHash: FormHash) = request {
        forum.post.reply.post(PostCommentQuery(tId, pId), PostCommentRequest(formHash, message)).mapSuccess { it.message }
    }

    private suspend fun <T> request(block: suspend YamiboClient.(String) -> YamiboResult<T>) = withContext(Dispatchers.Default) {
        val session = cookies.load().orEmpty()
        client.importCookie(session)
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
