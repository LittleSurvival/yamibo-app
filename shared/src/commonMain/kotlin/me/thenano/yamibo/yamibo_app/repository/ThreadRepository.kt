package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.PostCaptcha
import io.github.littlesurvival.dto.page.ComicPagesPage
import io.github.littlesurvival.dto.page.RatingPage
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.page.VotersPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.response.PostCommentFormResponse
import io.github.littlesurvival.dto.response.PostCommentResponse
import io.github.littlesurvival.dto.response.RateFormResponse
import io.github.littlesurvival.dto.response.RateResponse
import io.github.littlesurvival.dto.response.SeccodeImage
import io.github.littlesurvival.dto.response.VoteResponse
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId

interface ThreadRepository {
    suspend fun fetchThread(
        tid: ThreadId,
        authorId: UserId? = null,
        page: Int = 1,
        reverse: Boolean = false,
        openerOnly: Boolean = false,
    ): YamiboResult<ThreadPage>

    /** Locate a specific post in the full-view thread page */
    suspend fun fetchFindPost(
        tid: ThreadId,
        postId: PostId,
        authorId: UserId? = null,
    ): YamiboResult<ThreadPage>

    suspend fun fetchComicPages(tid: ThreadId, page: Int = 1): YamiboResult<ComicPagesPage>
    suspend fun addFavorite(tid: ThreadId, formHash: FormHash): YamiboResult<FavoriteResponse>

    suspend fun votePoll(fId: ForumId, tId: ThreadId, pollOptionIds: List<PollOptionId>, formHash: FormHash): YamiboResult<VoteResponse>
    suspend fun fetchRatePopoutPage(tId: ThreadId, pId: PostId): YamiboResult<RateFormResponse>
    suspend fun fetchRateResults(tId: ThreadId, pId: PostId): YamiboResult<RatingPage>
    suspend fun fetchVoters(tId: ThreadId, pollOptionId: PollOptionId? = null, page: Int = 1): YamiboResult<VotersPage>
    suspend fun ratePost(
        tId: ThreadId,
        pId: PostId,
        scores: List<CreditScore>,
        reason: String,
        formHash: FormHash,
        noticeAuthor: Boolean = false,
    ): YamiboResult<RateResponse>

    suspend fun fetchCommentForm(tId: ThreadId, pId: PostId): YamiboResult<PostCommentFormResponse>
    suspend fun fetchCommentCaptcha(captcha: PostCaptcha): YamiboResult<SeccodeImage>
    suspend fun commentPost(
        form: PostCommentFormResponse,
        message: String,
        verification: PostVerification? = null,
    ): YamiboResult<PostCommentResponse>

    fun knownPageForPost(tid: ThreadId, author: UserId?, pid: PostId): Int?

    /** Page numbers backed by cached metadata in the current account and author scope. */
    fun cachedThreadPages(tid: ThreadId, authorId: UserId?): List<Int>
    fun getCachedThread(tid: ThreadId, authorId: UserId? = null, page: Int = 1): ThreadPage?
    fun setCachedThread(tid: ThreadId, authorId: UserId? = null, page: Int, threadPage: ThreadPage)
    fun clearCachedThread(tid: ThreadId)
}
