package me.thenano.yamibo.yamibo_app.thread.reader

import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import io.github.littlesurvival.dto.query.ContentPage
import io.github.littlesurvival.dto.query.DebateStand
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.navigation.RestorableNavigatable
import me.thenano.yamibo.yamibo_app.navigation.RestorableScreenEntry
import me.thenano.yamibo.yamibo_app.navigation.RestorableScreenSnapshot
import me.thenano.yamibo.yamibo_app.navigation.TypedRestorableNavigatableDecoder
import me.thenano.yamibo.yamibo_app.navigation.decodeRestorePayload
import me.thenano.yamibo.yamibo_app.navigation.restoreSnapshot
import me.thenano.yamibo.yamibo_app.repository.ContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository

@Serializable
private data class ThreadReaderRestorePayload(
    val tid: Int,
    val title: String,
    val threadTypeName: String = ReadHistoryRepository.ThreadEntryType.Normal.name,
    val authorId: Int? = null,
    val initialPage: Int = 1,
    val targetPid: Int? = null,
    val catalogCoverTargetTypeName: String? = null,
    val catalogCoverTargetId: Long? = null,
    val catalogTagId: Int? = null,
    val catalogTagName: String? = null,
    val catalogTagPage: Int? = null,
    val catalogRssSubscriptionId: Long? = null,
    val catalogRssTitle: String? = null,
    val catalogRssQuery: String? = null,
    val catalogRssPage: Int? = null,
    val offlineOnly: Boolean = false,
    val offlinePage: ThreadPageDownloadKey? = null,
    val fromModeSwitch: Boolean = false,
    val viewOrder: String? = null,
    val viewPost: Int? = null,
    val stand: String? = null,
    val archiveId: Int? = null,
    val checkRush: Boolean? = null,
    val contentPart: Int? = null,
)

/** Navigatable screen for reading a novel thread in continuous mode. */
@RestorableScreenEntry
class IThreadReaderScreen(
    val tid: ThreadId,
    val title: String,
    val threadType: ReadHistoryRepository.ThreadEntryType = ReadHistoryRepository.ThreadEntryType.Normal,
    val authorId: UserId? = null,
    val initialPage: Int = 1,
    val targetPid: PostId? = null,
    val catalogCoverTargetType: ContentCoverRepository.TargetType? = null,
    val catalogCoverTargetId: Long? = null,
    val catalogTagId: TagId? = null,
    val catalogTagName: String? = null,
    val catalogTagPage: Int? = null,
    val catalogRssSubscriptionId: Long? = null,
    val catalogRssTitle: String? = null,
    val catalogRssQuery: String? = null,
    val catalogRssPage: Int? = null,
    val openingImage: ReadHistoryRepository.ImageReadingHistory? = null,
    val offlineOnly: Boolean = false,
    val offlinePage: ThreadPageDownloadKey? = null,
    val fromModeSwitch: Boolean = false,
    val viewQuery: ThreadQuery? = null,
    forPostReview: Boolean = false,
) : RestorableNavigatable {
    init {
        require(viewQuery == null || !offlineOnly && viewQuery.threadId == tid)
    }

    override val id = if (forPostReview) buildId("review", tid.value, targetPid?.value)
    else if (viewQuery != null) buildId("view", viewQuery, targetPid?.value)
    else if (offlineOnly) buildId("download", tid.value, threadType.name, authorId?.value, offlinePage?.stableId) else buildId(
        tid.value,
        threadType.name,
        authorId?.value ?: "all",
        catalogCoverTargetType?.name ?: "none",
        catalogCoverTargetId ?: "none",
    )
    override val restoreDecoder = Decoder

    override fun toRestoreSnapshot(): RestorableScreenSnapshot = restoreSnapshot(
        decoder = restoreDecoder,
        payload = ThreadReaderRestorePayload(
            tid = tid.value,
            title = title,
            threadTypeName = threadType.name,
            authorId = (viewQuery?.authorId ?: authorId)?.value,
            initialPage = viewQuery?.page ?: initialPage,
            targetPid = targetPid?.value,
            catalogCoverTargetTypeName = catalogCoverTargetType?.name,
            catalogCoverTargetId = catalogCoverTargetId,
            catalogTagId = catalogTagId?.value,
            catalogTagName = catalogTagName,
            catalogTagPage = catalogTagPage,
            catalogRssSubscriptionId = catalogRssSubscriptionId,
            catalogRssTitle = catalogRssTitle,
            catalogRssQuery = catalogRssQuery,
            catalogRssPage = catalogRssPage,
            offlineOnly = offlineOnly,
            offlinePage = offlinePage,
            fromModeSwitch = fromModeSwitch,
            viewOrder = viewQuery?.let { it.orderType ?: if (it.reverse) ThreadOrder.Descending else ThreadOrder.Ascending }?.name,
            viewPost = viewQuery?.postId?.value,
            stand = viewQuery?.stand?.name,
            archiveId = viewQuery?.archiveId,
            checkRush = viewQuery?.checkRush,
            contentPart = when (val part = viewQuery?.contentPage) {
                is ContentPage.Part -> part.number
                ContentPage.All -> -1
                null -> null
            },
        ),
    )

    @Composable
    override fun Content() {
        key(UserStore.accountRevisions.collectAsState().value) {
            ThreadReaderScreen(
                tid = tid,
                title = title,
                threadType = threadType,
                authorId = viewQuery?.authorId ?: authorId,
                initialPage = viewQuery?.page ?: initialPage,
                targetPid = targetPid,
                catalogCoverTargetType = catalogCoverTargetType,
                catalogCoverTargetId = catalogCoverTargetId,
                catalogTagId = catalogTagId,
                catalogTagName = catalogTagName,
                catalogTagPage = catalogTagPage,
                catalogRssSubscriptionId = catalogRssSubscriptionId,
                catalogRssTitle = catalogRssTitle,
                catalogRssQuery = catalogRssQuery,
                catalogRssPage = catalogRssPage,
                openingImage = openingImage,
                offlineOnly = offlineOnly,
                offlinePage = offlinePage,
                modeSwitchRequest = this.takeIf { fromModeSwitch },
                viewQuery = viewQuery,
            )
        }
    }

    companion object Decoder : TypedRestorableNavigatableDecoder<IThreadReaderScreen>(IThreadReaderScreen::class) {
        override fun decode(payload: String): RestorableNavigatable {
            val data = decodeRestorePayload<ThreadReaderRestorePayload>(payload)
            return IThreadReaderScreen(
                tid = ThreadId(data.tid),
                title = data.title,
                threadType = ReadHistoryRepository.ThreadEntryType.valueOf(data.threadTypeName),
                authorId = data.authorId?.let(::UserId),
                initialPage = data.initialPage,
                targetPid = data.targetPid?.let(::PostId),
                catalogCoverTargetType = data.catalogCoverTargetTypeName
                    ?.let(ContentCoverRepository.TargetType::valueOf),
                catalogCoverTargetId = data.catalogCoverTargetId,
                catalogTagId = data.catalogTagId?.let(::TagId),
                catalogTagName = data.catalogTagName,
                catalogTagPage = data.catalogTagPage,
                catalogRssSubscriptionId = data.catalogRssSubscriptionId,
                catalogRssTitle = data.catalogRssTitle,
                catalogRssQuery = data.catalogRssQuery,
                catalogRssPage = data.catalogRssPage,
                offlineOnly = data.offlineOnly,
                offlinePage = data.offlinePage,
                fromModeSwitch = data.fromModeSwitch,
                viewQuery = data.viewOrder?.let { order ->
                    ThreadQuery(
                        ThreadId(data.tid), data.initialPage, data.authorId?.let(::UserId),
                        postId = data.viewPost?.let(::PostId),
                        stand = data.stand?.let(DebateStand::valueOf),
                        archiveId = data.archiveId,
                        checkRush = data.checkRush,
                        contentPage = data.contentPart?.let { if (it == -1) ContentPage.All else ContentPage.Part(it) },
                        orderType = ThreadOrder.valueOf(order),
                    )
                },
            )
        }
    }
}
