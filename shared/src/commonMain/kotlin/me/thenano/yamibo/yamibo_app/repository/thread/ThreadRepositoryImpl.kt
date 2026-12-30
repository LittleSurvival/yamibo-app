package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.PostCaptcha
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.payload.PostCommentPayload
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.payload.RatePayload
import io.github.littlesurvival.dto.payload.VotePayload
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.query.ContentPage
import io.github.littlesurvival.dto.query.FindPostQuery
import io.github.littlesurvival.dto.query.PostCommentQuery
import io.github.littlesurvival.dto.query.RateQuery
import io.github.littlesurvival.dto.query.ReaderQuery
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.query.VoteQuery
import io.github.littlesurvival.dto.query.VotersQuery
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
            data.readerPage(tid, author, reverse, hasVoted(session, tid))
        }
    }

    override suspend fun fetchFindPost(tid: ThreadId, postId: PostId, authorId: UserId?) = request { session ->
        forum.redirect.findpost.get(FindPostQuery(postId, tid, authorId))
            .flatMapSuccess { it.readerPage(tid, authorId, reverse = false, voted = hasVoted(session, tid)) }
            .validatedThreadPage(tid, postId, authorId = authorId)
    }

    override suspend fun fetchComicPages(tid: ThreadId, page: Int) = request {
        forum.viewthread.comicpages.get(ReaderQuery(tid, page)).flatMapSuccess { result ->
            val nav = result.pagination
            if (result.tid != tid || result.orderType != 0 || nav.page != page ||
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
