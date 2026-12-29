package me.thenano.yamibo.yamibo_app.forum

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalAppSettingsRepository
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalDiskCacheFactory
import me.thenano.yamibo.yamibo_app.LocalDownloadRepository
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumIndex
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.ComposableNavigator
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.forum.sourceForumId
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.repository.thread.getDownloadedReaderPage
import me.thenano.yamibo.yamibo_app.repository.thread.isValidThreadPage
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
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
    val forums = LocalDiskCacheFactory.current.threadForums
    val cookies = LocalAuthRepository.current.cookieStore
    return remember(navigator, scope, settings, threads, downloads, forums, cookies) {
        ForumThreadOpener(navigator, scope, settings, threads, downloads, forums, cookies)
    }
}

internal class ForumThreadOpener(
    private val navigator: ComposableNavigator,
    private val scope: CoroutineScope,
    private val settings: AppSettingsRepository,
    private val threads: ThreadRepository,
    private val downloads: DownloadRepository,
    private val forums: ThreadForumIndex,
    private val cookies: CookieStore,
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
        forumReader: IThreadReaderScreen? = null, listedIn: ForumId? = null,
    ) {
        lookup?.cancel()
        val listing = summary?.listing
        val movedFrom = listedIn?.takeIf { listing?.moved == true }
        val board = summary?.sourceForumId()?.takeUnless { it == movedFrom } ?: fid?.takeIf { it.value > 0 }
        val author = summary?.author?.uid?.takeIf { it.value > 0 && movedFrom == null } ?: authorId

        fun enter(boardId: ForumId?, name: String, owner: UserId?) {
            val destination: Navigatable = when (boardId?.let { settings.forumReadingMode(it).getValue() }) {
                ForumReadingMode.SmartComic -> IImageReaderScreen(
                    tid = tid, postId = null, fid = boardId, threadTitle = name,
                    authorId = owner, smartSeed = ComicChapter(tid, name, null, 0, 1),
                    smartNeighbors = neighbors.filter { it.fid == boardId && it.listing?.moved != true }, loadHistory = true,
                    offlineOnly = forumReader?.offlineOnly == true, offlinePage = forumReader?.offlinePage,
                )
                ForumReadingMode.Novel -> if (forumReader?.offlineOnly == true) {
                    IThreadReaderScreen(tid, name, ReadHistoryRepository.ThreadEntryType.Novel, owner,
                        initialPage = initialPage, offlineOnly = true, offlinePage = forumReader.offlinePage)
                } else INovelThreadDetailScreen(tid, name, owner)
                ForumReadingMode.Forum, null -> forumReader ?: IThreadReaderScreen(tid, name, initialPage = initialPage, targetPid = targetPid)
            }
            if (replace) navigator.replace(destination) else navigator.navigate(destination)
        }

        if (board != null && readyToOpen(tid, board, title, author)) {
            enter(board, title, author)
            return
        }

        val source = navigator.currentScreen
        val account = UserStore.accountRevision
        lookup = scope.launch {
            val resolved = resolveThread(tid, board, title, author, forumReader?.offlineOnly == true, account, listedIn, movedFrom)
            if (navigator.currentScreen !== source || navigator.poppingIndex.intValue >= 0 || UserStore.accountRevision != account) return@launch
            enter(resolved?.fid ?: board, resolved?.title?.ifBlank { title } ?: title, resolved?.authorId ?: author)
        }
    }

    private fun readyToOpen(tid: ThreadId, board: ForumId, title: String, author: UserId?): Boolean {
        if (settings.forumReadingMode(board).getValue() != ForumReadingMode.SmartComic) return true
        return author != null && title.isNotBlank() && title != "Thread ${tid.value}"
    }

    private suspend fun resolveThread(
        tid: ThreadId,
        board: ForumId?,
        title: String,
        author: UserId?,
        offlineOnly: Boolean,
        account: Long,
        listedIn: ForumId?,
        movedFrom: ForumId?,
    ): ThreadForumInfo? = withContext(Dispatchers.IO) {
        val scope = readerAccessScope(cookies.load().orEmpty())
        val cached = try {
            forums.get(scope, tid)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Logger.w("ForumThreadOpener", "Failed to read board for thread ${tid.value}", error)
            null
        }
        val oldBoard = movedFrom ?: cached?.takeIf { it.isRedirect }?.fid
        val known = cached?.takeIf { !it.isRedirect && it.fid != oldBoard && (board == null || board == it.fid) }
        val candidate = (board ?: known?.fid ?: listedIn?.takeUnless { it == oldBoard })?.let {
            ThreadForumInfo(it, author ?: known?.authorId, known?.title?.ifBlank { title } ?: title)
        }
        if (candidate != null && readyToOpen(tid, candidate.fid, candidate.title, candidate.authorId)) {
            return@withContext candidate
        }
        try {
            val saved = threads.getCachedThread(tid, null, 1)?.takeIf { it.isValidThreadPage(tid, page = 1) }
                ?: downloads.getDownloadedReaderPage(tid, candidate?.authorId ?: author, 1, allowFullView = true)?.page
            val usable = saved?.takeUnless { !offlineOnly && it.forum.fid == oldBoard }
            val first = usable ?: if (offlineOnly) null else
                (threads.fetchThread(tid, page = 1) as? YamiboResult.Success)?.value?.takeIf { it.isValidThreadPage(tid, page = 1) }
            if (first == null) return@withContext candidate
            val actual = first.forum.fid
            val resolved = ThreadForumInfo(
                fid = if (usable != null) candidate?.fid ?: actual else actual,
                authorId = first.thread.author.uid.takeIf { it.value > 0 } ?: candidate?.authorId ?: author,
                title = first.thread.title.ifBlank { title },
            )
            if (usable != null && actual == resolved.fid && actual != oldBoard && UserStore.accountRevision == account) {
                forums.remember(scope, tid, resolved)
            }
            resolved
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            candidate
        }
    }
}
