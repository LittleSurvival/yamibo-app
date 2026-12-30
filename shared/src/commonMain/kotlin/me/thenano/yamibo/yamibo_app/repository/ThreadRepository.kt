package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.PostCaptcha
import io.github.littlesurvival.dto.page.AlbumPhotoPage
import io.github.littlesurvival.dto.page.ComicPagesPage
import io.github.littlesurvival.dto.page.PostCommentPage
import io.github.littlesurvival.dto.page.RatingPage
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.page.VotersPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.payload.DeletePostPayload
import io.github.littlesurvival.dto.payload.EditPostPayload
import io.github.littlesurvival.dto.payload.ForumAttachmentDeletePayload
import io.github.littlesurvival.dto.payload.ForumAttachmentUploadPayload
import io.github.littlesurvival.dto.payload.NewThreadPayload
import io.github.littlesurvival.dto.payload.PostPasswordPayload
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.payload.ReplyPayload
import io.github.littlesurvival.dto.payload.SetThreadTagsPayload
import io.github.littlesurvival.dto.query.AlbumPhotosQuery
import io.github.littlesurvival.dto.query.EditPostQuery
import io.github.littlesurvival.dto.query.FindPostQuery
import io.github.littlesurvival.dto.query.ForumAttachmentDeleteQuery
import io.github.littlesurvival.dto.query.ForumAttachmentListQuery
import io.github.littlesurvival.dto.query.ForumAttachmentQuery
import io.github.littlesurvival.dto.query.ForumAttachmentUploadQuery
import io.github.littlesurvival.dto.query.ForumImageQuery
import io.github.littlesurvival.dto.query.NewThreadQuery
import io.github.littlesurvival.dto.query.PostCommentListQuery
import io.github.littlesurvival.dto.query.PostPasswordQuery
import io.github.littlesurvival.dto.query.ReplyQuery
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.query.ThreadTagsQuery
import io.github.littlesurvival.dto.response.EditPostComposeResponse
import io.github.littlesurvival.dto.response.EditPostResponse
import io.github.littlesurvival.dto.response.EditablePostResponse
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.response.ForumAttachmentDeleteResponse
import io.github.littlesurvival.dto.response.ForumAttachmentListResponse
import io.github.littlesurvival.dto.response.ForumAttachmentUploadResponse
import io.github.littlesurvival.dto.response.ForumFileResponse
import io.github.littlesurvival.dto.response.NewThreadComposeResponse
import io.github.littlesurvival.dto.response.NewThreadResponse
import io.github.littlesurvival.dto.response.PostCommentFormResponse
import io.github.littlesurvival.dto.response.PostCommentResponse
import io.github.littlesurvival.dto.response.PostPasswordResponse
import io.github.littlesurvival.dto.response.RateFormResponse
import io.github.littlesurvival.dto.response.RateResponse
import io.github.littlesurvival.dto.response.ReplyComposeResponse
import io.github.littlesurvival.dto.response.ReplyResponse
import io.github.littlesurvival.dto.response.SeccodeImage
import io.github.littlesurvival.dto.response.SetThreadTagsResponse
import io.github.littlesurvival.dto.response.SmileyResponse
import io.github.littlesurvival.dto.response.ThreadTagsResponse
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

    /** Filtered or single-floor views never reuse the ordinary page or offline indexes. */
    suspend fun fetchThread(query: ThreadQuery): YamiboResult<ThreadPage>
    suspend fun fetchFindPost(query: FindPostQuery): YamiboResult<ThreadPage>
    suspend fun fetchPostComments(query: PostCommentListQuery): YamiboResult<PostCommentPage>
    suspend fun unlockPost(query: PostPasswordQuery, payload: PostPasswordPayload): YamiboResult<PostPasswordResponse>
    suspend fun deletePost(query: EditPostQuery, payload: DeletePostPayload): YamiboResult<EditPostResponse>
    suspend fun fetchThreadTags(query: ThreadTagsQuery): YamiboResult<ThreadTagsResponse>
    suspend fun replaceThreadTags(query: ThreadTagsQuery, payload: SetThreadTagsPayload): YamiboResult<SetThreadTagsResponse>
    suspend fun fetchForumAttachment(query: ForumAttachmentQuery): YamiboResult<ForumFileResponse>
    suspend fun fetchForumImage(query: ForumImageQuery): YamiboResult<ForumFileResponse>
    suspend fun fetchProtectedReaderImage(uri: String): YamiboResult<ForumFileResponse>

    /** Locate a specific post in the full-view thread page */
    suspend fun fetchFindPost(
        tid: ThreadId,
        postId: PostId,
        authorId: UserId? = null,
    ): YamiboResult<ThreadPage>

    suspend fun fetchComicPages(tid: ThreadId, page: Int = 1, reverse: Boolean = false): YamiboResult<ComicPagesPage>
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

    /** Signed forms and editor assets are scoped to the active login and never stored in the reader cache. */
    suspend fun fetchNewThreadForm(query: NewThreadQuery): YamiboResult<NewThreadComposeResponse>
    suspend fun createThread(query: NewThreadQuery, payload: NewThreadPayload): YamiboResult<NewThreadResponse>
    suspend fun fetchReplyForm(query: ReplyQuery): YamiboResult<ReplyComposeResponse>
    suspend fun replyToThread(query: ReplyQuery, payload: ReplyPayload): YamiboResult<ReplyResponse>
    suspend fun fetchLatestPostSource(query: EditPostQuery): YamiboResult<EditablePostResponse>
    suspend fun fetchEditForm(query: EditPostQuery): YamiboResult<EditPostComposeResponse>
    suspend fun editPost(query: EditPostQuery, payload: EditPostPayload): YamiboResult<EditPostResponse>
    suspend fun fetchSmileys(): YamiboResult<SmileyResponse>
    suspend fun fetchEditorPhotos(query: AlbumPhotosQuery): YamiboResult<AlbumPhotoPage>
    suspend fun fetchEditorAttachments(
        query: ForumAttachmentListQuery,
        imagesOnly: Boolean,
    ): YamiboResult<ForumAttachmentListResponse>
    suspend fun uploadForumAttachment(
        query: ForumAttachmentUploadQuery,
        payload: ForumAttachmentUploadPayload,
    ): YamiboResult<ForumAttachmentUploadResponse>
    suspend fun deleteForumAttachments(
        query: ForumAttachmentDeleteQuery,
        payload: ForumAttachmentDeletePayload,
    ): YamiboResult<ForumAttachmentDeleteResponse>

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
