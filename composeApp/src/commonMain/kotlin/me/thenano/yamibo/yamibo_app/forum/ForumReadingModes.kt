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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalDiskCacheFactory
import me.thenano.yamibo.yamibo_app.LocalDownloadRepository
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.Logger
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
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumIndex
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.repository.forum.hasMissingForumCounts
import me.thenano.yamibo.yamibo_app.repository.forum.sourceForumId
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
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
    ): Job? {
        lookup?.cancel()
        val board = summary?.sourceForumId()
            ?: fid?.takeIf { it.value > 0 } ?: summary?.tag?.takeIf { listedIn == null }?.let(YamiboForum::toForumId)
        val redirect = listedIn != null && board == null && summary?.hasMissingForumCounts() == true
        val topic = summary?.takeUnless { redirect }
        val author = topic?.author ?: authorId?.let { User(it, "") }

        fun enter(boardId: ForumId?, seed: ThreadSummary) {
            val destination: Navigatable = when (boardId?.let { settings.forumReadingMode(it).getValue() }) {
                ForumReadingMode.SmartComic -> IImageReaderScreen(
                    tid = tid, postId = null, fid = boardId, threadTitle = seed.title,
                    authorId = seed.author?.uid, smartSeed = seed,
                    smartNeighbors = if (listedIn == null || listedIn == boardId) neighbors else emptyList(), loadHistory = true,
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

        val seed = topic?.copy(fid = board, title = title, author = author)
            ?: ThreadSummary(tid, title, board, hasPoll = false, url = "", author = author)
        if (readyToOpen(seed)) {
            enter(board, seed)
            return null
        }

        val source = navigator.currentScreen
        val account = UserStore.accountRevision
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val resolved = withContext(Dispatchers.IO) {
                resolveSeed(seed, forumReader?.offlineOnly == true, account, listedIn, redirect)
            }
            if (navigator.currentScreen !== source || navigator.poppingIndex.intValue >= 0 || UserStore.accountRevision != account) return@launch
            enter(resolved.fid, resolved)
        }.also { lookup = it }
    }

    private fun readyToOpen(seed: ThreadSummary): Boolean {
        val board = seed.fid ?: return false
        if (settings.forumReadingMode(board).getValue() != ForumReadingMode.SmartComic) return true
        return hasReaderDetails(seed)
    }

    private fun hasReaderDetails(seed: ThreadSummary): Boolean =
        seed.author != null && seed.title.isNotBlank() && seed.title != "Thread ${seed.tid.value}"

    private suspend fun resolveSeed(seed: ThreadSummary, offlineOnly: Boolean, account: Long, listedIn: ForumId?, redirect: Boolean): ThreadSummary {
        val tid = seed.tid
        val (access, cached) = try {
            val scope = readerAccessScope(cookies.load().orEmpty())
            scope to forums.get(scope, tid)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w("ForumThreadOpener", "Failed to read board for thread ${tid.value}", error)
            null to null
        }
        val movedFrom = if (redirect) listedIn else cached?.takeIf { it.isRedirect }?.fid
        val known = cached?.takeIf { !it.isRedirect && it.fid != movedFrom && (seed.fid == null || seed.fid == it.fid) }
        val candidate = seed.copy(
            fid = seed.fid ?: known?.fid ?: listedIn?.takeUnless { it == movedFrom },
            author = seed.author ?: known?.authorId?.let { User(it, "") },
            title = known?.title?.ifBlank { seed.title } ?: seed.title,
        )
        // A missing board always needs a page. Keep the miss on the same I/O worker.
        if (candidate.fid != null && (hasReaderDetails(candidate) ||
                withContext(Dispatchers.Main.immediate) { readyToOpen(candidate) })) return candidate

        return try {
            val saved = threads.getCachedThread(tid, null, 1)?.takeIf { it.isValidThreadPage(tid, page = 1) }
                ?: downloads.getDownloadedReaderPage(tid, candidate.author?.uid, 1, allowFullView = true)?.page
            val usableSaved = saved?.takeUnless { !offlineOnly && it.thread.forum.fid == movedFrom }
            val first = usableSaved ?: if (offlineOnly) null else
                (threads.fetchThread(tid, page = 1) as? YamiboResult.Success)?.value?.takeIf { it.isValidThreadPage(tid, page = 1) }
            if (first == null) return candidate

            val actual = first.thread.forum.fid.takeIf { it.value > 0 }
            val author = first.posts.firstOrNull { it.floor == 1 }?.author
            // A saved page can predate a board move observed in the list.
            val board = if (usableSaved != null) candidate.fid ?: actual else actual ?: candidate.fid
            val resolved = candidate.copy(fid = board, author = author ?: candidate.author,
                title = first.thread.title.ifBlank { candidate.title })
            if (usableSaved != null && access != null && actual != null && actual == board &&
                actual != movedFrom && UserStore.accountRevision == account) {
                forums.remember(access, tid, ThreadForumInfo(actual, author?.uid, first.thread.title))
            }
            resolved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            candidate
        }
    }
}
