package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.forum.misc.CreditScore
import me.thenano.yamibo.yamibo_app.model.page.AddFavoriteResult
import me.thenano.yamibo.yamibo_app.model.page.RatePopoutPage
import me.thenano.yamibo.yamibo_app.model.page.RateResultPopoutPage
import me.thenano.yamibo.yamibo_app.model.page.ThreadPage
import me.thenano.yamibo.yamibo_app.model.page.VotersPopoutScreen

interface ThreadRepository {
    suspend fun fetchThread(
        tid: ThreadId,
        authorId: UserId? = null,
        page: Int = 1,
        reverse: Boolean = false,
    ): YamiboResult<ThreadPage>

    /** Locate a specific post in the full-view thread page */
    suspend fun fetchFindPost(
        tid: ThreadId,
        postId: PostId,
        authorId: UserId? = null,
    ): YamiboResult<ThreadPage>

    suspend fun addFavorite(tid: ThreadId, formHash: FormHash): YamiboResult<AddFavoriteResult>
    
    suspend fun votePoll(fId: ForumId, tId: ThreadId, pollOptionIds: List<PollOptionId>, formHash: FormHash): YamiboResult<String>
    suspend fun fetchRatePopoutPage(tId: ThreadId, pId: PostId): YamiboResult<RatePopoutPage>
    suspend fun fetchRateResults(tId: ThreadId, pId: PostId): YamiboResult<RateResultPopoutPage>
    suspend fun fetchVoters(tId: ThreadId, pollOptionId: PollOptionId? = null, page: Int = 1): YamiboResult<VotersPopoutScreen>
    suspend fun ratePost(tId: ThreadId, pId: PostId, scores: List<CreditScore>, reason: String, formHash: FormHash, noticeAuthor: Boolean = false): YamiboResult<String>
    suspend fun commentPost(tId: ThreadId, pId: PostId, message: String, formHash: FormHash): YamiboResult<String>

    fun knownPageForPost(tid: ThreadId, author: UserId?, pid: PostId): Int?

    /** Page numbers backed by cached metadata in the current account and author scope. */
    fun cachedThreadPages(tid: ThreadId, authorId: UserId?): List<Int>
    fun getCachedThread(tid: ThreadId, authorId: UserId? = null, page: Int = 1): ThreadPage?
    fun setCachedThread(tid: ThreadId, authorId: UserId? = null, page: Int, threadPage: ThreadPage)
    fun clearCachedThread(tid: ThreadId)
}
