package me.thenano.yamibo.yamibo_app.thread.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkContext
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.repository.thread.ChapterCommentIndex
import me.thenano.yamibo.yamibo_app.repository.thread.validatedThreadPage
import me.thenano.yamibo.yamibo_app.thread.detail.novel.components.ThreadErrorContent
import me.thenano.yamibo.yamibo_app.thread.detail.novel.components.ThreadLoadingSkeleton
import me.thenano.yamibo.yamibo_app.thread.detail.novel.components.ThreadTopBar
import me.thenano.yamibo.yamibo_app.thread.reader.components.CommentBanner
import me.thenano.yamibo.yamibo_app.thread.reader.components.overlay.ReaderBottomBar
import me.thenano.yamibo.yamibo_app.thread.reader.components.overlay.ReaderFloatButtons
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.PostRenderer
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.rememberPostEditor
import me.thenano.yamibo.yamibo_app.util.shareText
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView

private sealed interface CommentState {
    data object Loading : CommentState
    data object Success : CommentState
    data class Error(val message: String) : CommentState
}

/**
 * Comment reader screen — shows comments (non-author posts) for a specific author post.
 *
 * Resolves explicit same-thread references across incrementally scanned pages.
 * Unreferenced replies retain chronological placement. Completion requires every
 * full-thread page, since late references can appear after later author posts.
 */
@Composable
internal fun CommentReaderScreen(
    tid: ThreadId,
    postTitle: String,
    oPostId: PostId,
    authorId: UserId,
    targetCommentPid: PostId? = null,
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val threadRepository = LocalThreadRepository.current
    val authRepo = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current
    val platformContext = LocalPlatformContext.current
    val listState = rememberLazyListState()
    StatusBarScrollToTop { listState.scrollToItem(0) }
    val htmlLinkContext = remember(tid, postTitle, authorId) {
        InAppLinkContext(
            currentTid = tid,
            currentTitle = postTitle,
            currentAuthorId = authorId,
            currentThreadType = ReadHistoryRepository.ThreadEntryType.Novel,
        )
    }

    var state by remember { mutableStateOf<CommentState>(CommentState.Loading) }
    var commentPosts by remember { mutableStateOf<List<Post>>(emptyList()) }
    var isCommentComplete by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }

    var chapterPage by remember(tid, oPostId) { mutableStateOf<ThreadPage?>(null) }
    val currentFullPage = chapterPage?.pagination?.page ?: 1
    val commentIndex = remember(tid, authorId) { ChapterCommentIndex(tid, authorId) }
    val scanMutex = remember(tid, authorId) { Mutex() }
    var useCachedPages by remember(tid, authorId) { mutableStateOf(true) }
    var targetCommentHandled by remember(tid, oPostId, targetCommentPid) { mutableStateOf(false) }

    fun getFormHash(): FormHash? {
        return authRepo.currentFormHash()
    }

    val handleReply: (PostId?) -> Unit = { pid ->
        val replyPageUrl = if (pid == null) normalizeYamiboUrl("forum.php?mod=post&action=reply&tid=${tid.value}&reppost=0&page=$currentFullPage&mobile=2")
        else normalizeYamiboUrl("forum.php?mod=post&action=reply&tid=${tid.value}&repquote=${pid.value}&page=1&mobile=2")
        navigator.navigate(
            IActionWebView(
                title = i18n("發表回復"),
                initialUrl = replyPageUrl,
                successCondition = { url -> url.contains("mod=viewthread") && url.contains("tid=") },
                onSuccess = { feedbackController.post(i18n("回復已發表，請刷新頁面查看")) },
            )
        )
    }

    suspend fun publishComments() {
        commentPosts = withContext(Dispatchers.Default) { commentIndex.commentsFor(oPostId) }
        isCommentComplete = commentIndex.complete
        state = CommentState.Success
    }

    suspend fun reloadComments(refresh: Boolean = false, edited: PostId? = null) = scanMutex.withLock {
        val target = edited ?: oPostId
        when (val result = threadRepository.fetchFindPost(tid, target).validatedThreadPage(tid, target)) {
            is YamiboResult.Success -> {
                // Refresh just the edited page so earlier scans and the current position survive.
                if (edited == null) {
                    commentIndex.clear()
                    useCachedPages = !refresh
                }
                if (edited == null || result.value.pagination.page == currentFullPage) chapterPage = result.value
                withContext(Dispatchers.Default) { commentIndex.addPage(result.value) }
                threadRepository.setCachedThread(tid, null, result.value.pagination.page, result.value)
                publishComments()
            }
            else -> {
                val reason = i18n(errorMessages.resolve(result))
                if (edited == null) state = CommentState.Error(reason)
                else feedbackController.post(i18n("刷新失敗: {}", reason))
            }
        }
    }

    val handleEdit = rememberPostEditor(chapterPage) { reloadComments(edited = it) }

    suspend fun loadNextCommentPage() = scanMutex.withLock {
        val next = commentIndex.nextPage() ?: return@withLock
        isLoadingMore = true
        try {
            val cached = if (useCachedPages) threadRepository.getCachedThread(tid, null, next) else null
            val result = cached?.let { YamiboResult.Success(it) }
                ?: threadRepository.fetchThread(tid, null, next).validatedThreadPage(tid, page = next)
            when (result) {
                is YamiboResult.Success -> {
                    withContext(Dispatchers.Default) { commentIndex.addPage(result.value) }
                    publishComments()
                }
                else -> feedbackController.post(i18n("載入失敗: {}", i18n(errorMessages.resolve(result))))
            }
        } finally {
            isLoadingMore = false
        }
    }

    LaunchedEffect(tid, oPostId) { reloadComments() }

    LaunchedEffect(state, commentPosts, targetCommentPid) {
        val target = targetCommentPid ?: return@LaunchedEffect
        if (targetCommentHandled || state !is CommentState.Success) return@LaunchedEffect
        val index = commentPosts.indexOfFirst { it.pid == target }
        if (index >= 0) {
            listState.animateScrollToItem(index)
            targetCommentHandled = true
        } else if (isCommentComplete) {
            feedbackController.post(i18n("無法精準定位該評論"))
            targetCommentHandled = true
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            Column {
                ThreadTopBar(
                    title = postTitle,
                    onBack = { navigator.pop() }
                )
                Text(
                    i18n("明確引用會歸回對應章節；其餘按發文順序顯示，不代表所討論章節。尚未讀取的頁面可能有更多回覆。"),
                    color = colors.textDark.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                CommentBanner(text = i18n("查看完整帖子與所有回覆"), onClick = {
                    navigator.navigate(IThreadReaderScreen(
                        tid = tid, title = postTitle,
                        threadType = ReadHistoryRepository.ThreadEntryType.Normal,
                        targetPid = targetCommentPid ?: oPostId,
                    ))
                })
            }
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(colors.creamBackground)
        ) {
            when (val current = state) {
                is CommentState.Loading -> ThreadLoadingSkeleton()

                is CommentState.Error -> ThreadErrorContent(
                    message = current.message,
                    onRetry = {
                        state = CommentState.Loading
                        scope.launch {
                            reloadComments()
                        }
                    }
                )

                is CommentState.Success -> {
                    if (commentPosts.isEmpty() && isCommentComplete) {
                        // No comments
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = i18n("暫無評論"),
                                color = colors.textDark.copy(alpha = 0.5f),
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 120.dp)
                        ) {
                            itemsIndexed(
                                commentPosts,
                                key = { _, post -> post.pid.value }
                            ) { index, post ->
                                PostRenderer(
                                    post = post,
                                    viewer = chapterPage?.viewer,
                                    onEdit = handleEdit,
                                    threadTitle = postTitle,
                                    linkContext = htmlLinkContext,
                                    onLoadRateOptions = { threadRepository.fetchRatePopoutPage(tid, post.pid) },
                                    onLoadRateResults = { threadRepository.fetchRateResults(tid, post.pid) },
                                    onLoadVoters = { optionId, page -> threadRepository.fetchVoters(tid, optionId, page) },
                                    onRate = { scores, reason, noticeAuthor ->
                                        val formHash = getFormHash()
                                        if (formHash == null) {
                                            feedbackController.post(i18n("獲取登入資訊失敗，請重新登入"))
                                            return@PostRenderer
                                        }
                                        scope.launch {
                                            when (val res = threadRepository.ratePost(tid, post.pid, scores, reason, formHash, noticeAuthor)) {
                                                is YamiboResult.Success -> feedbackController.post(i18n("評分成功，刷新後更新評分/點評狀態"))
                                                else -> feedbackController.post(i18n("評分失敗: {}", i18n(errorMessages.resolve(res))))
                                            }
                                        }
                                    },
                                    onComment = { message ->
                                        val formHash = getFormHash()
                                        if (formHash == null) {
                                            feedbackController.post(i18n("獲取登入資訊失敗，請重新登入"))
                                            return@PostRenderer
                                        }
                                        scope.launch {
                                            when (val res = threadRepository.commentPost(tid, post.pid, message, formHash)) {
                                                is YamiboResult.Success -> feedbackController.post(i18n("點評成功，刷新後更新評分/點評狀態"))
                                                else -> feedbackController.post(i18n("點評失敗: {}", i18n(errorMessages.resolve(res))))
                                            }
                                        }
                                    },
                                    onReply = { handleReply(post.pid) }
                                )

                                if (index < commentPosts.size - 1) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                        color = colors.brownPrimary.copy(alpha = 0.15f)
                                    )
                                }
                            }

                            // Load more banner (if comments are incomplete)
                            if (!isCommentComplete) {
                                item {
                                    if (isLoadingMore) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                color = colors.brownPrimary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    } else {
                                        CommentBanner(
                                            text = i18n("讀取更多帖子頁面與引用回覆"),
                                            icon = "📖",
                                            onClick = {
                                                scope.launch {
                                                    loadNextCommentPage()
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            // End marker
                            if (isCommentComplete && commentPosts.isNotEmpty()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = i18n("- 評論區結束 -"),
                                            color = colors.textDark.copy(alpha = 0.5f),
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Always-visible float buttons (Refresh & Settings)
            ReaderFloatButtons(
                visible = true,
                onRefresh = {
                    scope.launch {
                        state = CommentState.Loading
                        reloadComments(refresh = true)
                    }
                },
                onSettings = {
                    scope.launch {
                        feedbackController.post(i18n("設定功能開發中"))
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 110.dp, end = 16.dp)
            )

            // Always-visible bottom bar (Reply, Favorite, Share)
            ReaderBottomBar(
                visible = true,
                isFavorited = false,
                onReply = if (chapterPage?.permissions?.canReplyThread == true) ({ handleReply(null) }) else null,
                onFavorite = {
                    scope.launch {
                        feedbackController.post(i18n("收藏功能開發中"))
                    }
                },
                onShare = {
                    val url = normalizeYamiboUrl("forum.php?mod=viewthread&tid=${tid.value}&mobile=2")
                    shareText(platformContext, url, postTitle)
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
