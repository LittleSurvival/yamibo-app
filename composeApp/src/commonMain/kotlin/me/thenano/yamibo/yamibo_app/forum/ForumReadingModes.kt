package me.thenano.yamibo.yamibo_app.forum

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.littlesurvival.YamiboForum
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalDownloadRepository
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.navigation.ComposableNavigator
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.thread.getDownloadedReaderPage
import me.thenano.yamibo.yamibo_app.repository.thread.isValidThreadPage
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.value.ForumId
import me.thenano.yamibo.yamibo_app.LocalAppSettingsRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.thread.detail.novel.INovelThreadDetailScreen
import me.thenano.yamibo.yamibo_app.thread.reader.IImageReaderScreen
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.util.state

internal fun ForumReadingMode.label() = when (this) {
    ForumReadingMode.SmartComic -> i18n("智能漫畫")
    ForumReadingMode.Novel -> i18n("小說閱讀")
    ForumReadingMode.Forum -> i18n("論壇模式")
}

@Composable
internal fun ForumReadingDialog(fid: ForumId, onDismiss: () -> Unit) {
    val setting = LocalAppSettingsRepository.current.forumReadingMode(fid)
    ReaderModeDialog(i18n("板塊閱讀模式"), setting.state(), onDismiss) { setting.setValue(it) }
}

@Composable
internal fun ReaderModeDialog(title: String, current: ForumReadingMode, onDismiss: () -> Unit,
                             onSelect: (ForumReadingMode) -> Unit) {
    YamiboSingleSelectDialog(
        title = title, options = ForumReadingMode.entries,
        selected = current, onDismiss = onDismiss, onSelect = onSelect,
        label = { it.label() }, dismissOnSelect = true, footer = null,
    )
}

@Composable
internal fun rememberForumThreadOpener(): ForumThreadOpener {
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings = LocalAppSettingsRepository.current
    val threads = LocalThreadRepository.current
    val downloads = LocalDownloadRepository.current
    return remember(navigator, scope, settings, threads, downloads) {
        ForumThreadOpener(navigator, scope, settings, threads, downloads)
    }
}

internal class ForumThreadOpener(
    private val navigator: ComposableNavigator,
    private val scope: CoroutineScope,
    private val settings: AppSettingsRepository,
    private val threads: ThreadRepository,
    private val downloads: DownloadRepository,
) {
    private var lookup: Job? = null

    fun openHistory(history: ReadHistoryRepository.ThreadReadingHistory) {
        val novel = history.threadType == ReadHistoryRepository.ThreadEntryType.Novel
        val forumReader = if (novel) null else IThreadReaderScreen(
            history.threadId, history.threadName, authorId = history.authorId, initialPage = history.page,
        )
        open(history.threadId, history.threadName, history.forumId, history.authorId.takeIf { novel },
            initialPage = if (novel) 1 else history.page, forumReader = forumReader)
    }

    fun openCatalog(screen: IThreadReaderScreen, summary: ThreadSummary? = null) {
        open(screen.tid, screen.title, initialPage = screen.initialPage,
            targetPid = screen.targetPid, summary = summary, forumReader = screen)
    }

    fun open(
        tid: ThreadId, title: String, fid: ForumId? = null, authorId: UserId? = null,
        initialPage: Int = 1, targetPid: PostId? = null, summary: ThreadSummary? = null,
        neighbors: List<ThreadSummary> = emptyList(), replace: Boolean = false,
        forumReader: IThreadReaderScreen? = null,
    ) {
        lookup?.cancel()
        val board = summary?.fid ?: fid ?: summary?.tag?.let(YamiboForum::toForumId)
        val author = summary?.author ?: authorId?.let { User(it, "") }

        fun enter(boardId: ForumId?, seed: ThreadSummary) {
            val destination: Navigatable = when (boardId?.let { settings.forumReadingMode(it).getValue() }) {
                ForumReadingMode.SmartComic -> IImageReaderScreen(
                    tid = tid, postId = null, fid = boardId, threadTitle = seed.title,
                    authorId = seed.author?.uid, smartSeed = seed, smartNeighbors = neighbors, loadHistory = true,
                    offlineOnly = forumReader?.offlineOnly == true, offlinePage = forumReader?.offlinePage,
                )
                ForumReadingMode.Novel -> if (forumReader?.offlineOnly == true) {
                    IThreadReaderScreen(tid, seed.title, ReadHistoryRepository.ThreadEntryType.Novel, seed.author?.uid,
                        initialPage = initialPage, offlineOnly = true, offlinePage = forumReader.offlinePage)
                } else INovelThreadDetailScreen(tid, seed.title, seed.author?.uid)
                ForumReadingMode.Forum, null -> forumReader ?: IThreadReaderScreen(tid, seed.title, initialPage = initialPage, targetPid = targetPid)
            }
            if (replace) navigator.replace(destination) else navigator.navigate(destination)
        }

        fun seed(boardId: ForumId?, name: String, poster: User?) =
            summary?.copy(fid = boardId, title = name, author = poster)
                ?: ThreadSummary(tid, name, boardId, hasPoll = false, url = "", author = poster)

        if (board != null && (author != null || settings.forumReadingMode(board).getValue() != ForumReadingMode.SmartComic)) {
            enter(board, seed(board, title, author))
            return
        }

        // Legacy bookmarks and bare thread links can lack the board or original poster.
        val source = navigator.currentScreen
        val account = UserStore.accountRevision
        lookup = scope.launch {
            val first = try {
                withContext(Dispatchers.Default) {
                    threads.getCachedThread(tid, null, 1)?.takeIf { it.isValidThreadPage(tid, page = 1) }
                        ?: downloads.getDownloadedReaderPage(tid, author?.uid, 1, allowFullView = true)?.page
                        ?: if (forumReader?.offlineOnly == true) null else (threads.fetchThread(tid, page = 1) as? YamiboResult.Success)?.value
                            ?.takeIf { it.isValidThreadPage(tid, page = 1) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (navigator.currentScreen !== source || navigator.poppingIndex.intValue >= 0 || UserStore.accountRevision != account) return@launch
            val resolved = first?.thread?.forum?.fid ?: board
            val poster = first?.posts?.firstOrNull { it.floor == 1 }?.author ?: author
            enter(resolved, seed(resolved, first?.thread?.title?.ifBlank { title } ?: title, poster))
        }
    }
}
