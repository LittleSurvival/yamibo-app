package me.thenano.yamibo.yamibo_app.userspace.blog

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.BlogComment
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.response.requiresBlogPassword
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAppTaskManager
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSmallActionButton
import me.thenano.yamibo.yamibo_app.components.controls.YamiboStatBadge
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.components.user.UserIdentityRow
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackDuration
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackEvent
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.task.AppTaskResult
import me.thenano.yamibo.yamibo_app.task.AppTaskState
import me.thenano.yamibo.yamibo_app.task.isActive
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlRenderer
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.components.BlogActions
import me.thenano.yamibo.yamibo_app.userspace.blog.components.BlogCommentActions
import me.thenano.yamibo.yamibo_app.userspace.blog.components.BlogPasswordPrompt
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView

private sealed interface BlogReaderState {
    data object Loading : BlogReaderState
    data object Locked : BlogReaderState
    data class Success(val page: BlogPage) : BlogReaderState
    data class Error(val message: String) : BlogReaderState
}

@Composable
fun BlogReaderScreen(
    blogId: BlogId,
    userId: UserId? = null,
    titleHint: String? = null,
) {
    val accountRevision by UserStore.accountRevisions.collectAsState()
    key(accountRevision, blogId, userId) {
        BlogReaderContent(blogId, userId, titleHint)
    }
}

@Composable
private fun BlogReaderContent(
    blogId: BlogId,
    userId: UserId?,
    titleHint: String?,
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val repository = LocalBlogRepository.current
    val userSpace = LocalUserSpaceRepository.current
    val authRepository = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current
    val appTaskManager = LocalAppTaskManager.current
    val appTasks by appTaskManager.tasks.collectAsState()
    val revision = remember { UserStore.accountRevision }
    val commentTaskKey = remember(blogId) {
        AppTaskKey("blog-comment:$revision:$blogId")
    }
    var currentPage by remember(blogId, userId) { mutableIntStateOf(1) }
    var state by remember(blogId, userId) {
        mutableStateOf(
            repository.getCachedBlogPage(blogId, userId, 1)?.let { BlogReaderState.Success(it) }
                ?: BlogReaderState.Loading
        )
    }
    var commentText by remember(blogId) { mutableStateOf("") }
    var handledCommentSubmissionId by remember(blogId) { mutableStateOf<Long?>(null) }

    suspend fun loadPage(page: Int, preferCache: Boolean = true) {
        if (preferCache) {
            repository.getCachedBlogPage(blogId, userId, page)?.let {
                currentPage = it.pagination.page
                state = BlogReaderState.Success(it)
                return
            }
        }
        currentPage = page
        state = BlogReaderState.Loading
        state = when (val result = repository.fetchBlogPage(blogId, userId, page)) {
            is YamiboResult.Success -> {
                currentPage = result.value.pagination.page
                BlogReaderState.Success(result.value)
            }
            is YamiboResult.ApiFailure -> if (result.requiresBlogPassword) BlogReaderState.Locked
                else BlogReaderState.Error(i18n(errorMessages.resolve(result)))
            else -> BlogReaderState.Error(i18n(errorMessages.resolve(result)))
        }
    }

    fun refresh() {
        scope.launch { loadPage(currentPage, preferCache = false) }
    }

    LaunchedEffect(blogId, userId) {
        if (state is BlogReaderState.Loading) loadPage(1)
    }

    val commentTaskState = appTasks[commentTaskKey]
    val submitting = commentTaskState?.isActive == true
    LaunchedEffect(commentTaskState) {
        val succeeded = commentTaskState as? AppTaskState.Succeeded
            ?: return@LaunchedEffect
        if (handledCommentSubmissionId == succeeded.submissionId) return@LaunchedEffect
        handledCommentSubmissionId = succeeded.submissionId
        commentText = ""
        loadPage(currentPage, preferCache = false)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            BlogReaderTopBar(
                title = i18n("日志"),
                onBack = { navigator.pop() },
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(colors.creamBackground),
        ) {
            when (val current = state) {
                BlogReaderState.Loading -> BlogReaderLoading()
                BlogReaderState.Locked -> BlogPasswordPrompt(blogId, ::refresh)
                is BlogReaderState.Error -> BlogReaderError(current.message) {
                    scope.launch { loadPage(currentPage, preferCache = false) }
                }
                is BlogReaderState.Success -> {
                    val page = current.page
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item {
                            RootBlogCard(
                                page = page,
                                titleHint = titleHint,
                                onUserClick = { user -> navigator.navigate(IUserSpaceScreen(user.uid, user.name)) },
                                onUrlClick = { title, url ->
                                    navigator.navigate(IPlatformWebView(normalizeYamiboUrl(url), title = title))
                                },
                            )
                        }
                        item { BlogActions(page, ::refresh) }
                        item { BlogCommentSectionTitle() }
                        if (page.comments.isEmpty()) {
                            item { BlogEmptyComments() }
                        } else {
                            items(page.comments, key = { it.commentId.value }) { comment ->
                                BlogCommentCard(
                                    comment = comment,
                                    actions = { BlogCommentActions(page, comment, ::refresh) },
                                    onUserClick = { user -> navigator.navigate(IUserSpaceScreen(user.uid, user.name)) },
                                )
                            }
                        }
                        item {
                            YamiboPageNavigation(pageNav = page.pagination) { target ->
                                scope.launch { loadPage(target) }
                            }
                        }
                        if (page.permissions.canComment) item {
                            BlogCommentEditor(
                                value = commentText,
                                enabled = !submitting,
                                submitting = submitting,
                                onValueChange = { commentText = it },
                                onSubmit = {
                                    val message = commentText.trim()
                                    when {
                                        !page.viewer.isLoggedIn -> {
                                            feedbackController.post(i18n("請先登入後再評論"), duration = AppFeedbackDuration.Short)
                                        }
                                        message.isBlank() -> {
                                            feedbackController.post(i18n("請輸入評論內容"), duration = AppFeedbackDuration.Short)
                                        }
                                        else -> appTaskManager.submit(
                                            key = commentTaskKey,
                                        ) {
                                            if (revision != UserStore.accountRevision) return@submit AppTaskResult.Failure()
                                            val result = authRepository.refreshFormHash().flatMapSuccess { hash ->
                                                if (revision == UserStore.accountRevision) {
                                                    repository.postBlogComment(blogId, message, hash)
                                                } else YamiboResult.Failure(i18n("登入帳號已變更"))
                                            }
                                            when (result) {
                                                is YamiboResult.Success -> {
                                                    userSpace.clearBlogPages()
                                                    AppTaskResult.Success(
                                                        feedback = AppFeedbackEvent(
                                                            if (result.value.moderated == true) i18n("留言已送出，等待審核")
                                                            else result.value.message,
                                                        ),
                                                    )
                                                }
                                                else -> {
                                                    val reason = i18n(errorMessages.resolve(result))
                                                    AppTaskResult.Failure(
                                                        message = reason,
                                                        feedback = AppFeedbackEvent(reason),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlogReaderTopBar(title: String, onBack: () -> Unit) {
    YamiboTopBar(title = title, onBack = onBack)
}

@Composable
private fun RootBlogCard(
    page: BlogPage,
    titleHint: String?,
    onUserClick: (User) -> Unit,
    onUrlClick: (String, String) -> Unit,
) {
    val colors = YamiboTheme.colors
    val blog = page.blog
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
        Text(
            text = blog.title.ifBlank { titleHint ?: i18n("日志") },
            color = colors.textOnBackground,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 28.sp,
        )
        Spacer(Modifier.height(12.dp))
        UserIdentityRow(user = blog.author, time = blog.timeCreate.text, avatarSize = 42, onUserClick = onUserClick)
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            YamiboStatBadge(icon = YamiboIcons.Views, value = blog.viewCount.toString())
            Spacer(Modifier.width(10.dp))
            YamiboStatBadge(icon = YamiboIcons.Comment, value = blog.replyCount.toString())
        }
        Spacer(Modifier.height(12.dp))
        HtmlRenderer(html = blog.contentHtml, modifier = Modifier.fillMaxWidth())
        if (blog.url.isNotBlank()) {
            Spacer(Modifier.height(14.dp))
            YamiboSmallActionButton(
                text = i18n("在瀏覽器開啟"),
                onClick = { onUrlClick(blog.title, blog.url) },
            )
        }
    }
}

@Composable
private fun BlogCommentSectionTitle() {
    val colors = YamiboTheme.colors
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = colors.brownLight.copy(alpha = 0.45f))
        Text(
            text = i18n("日志評論"),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
            color = colors.textOnBackground,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
        HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
    }
}

@Composable
private fun BlogCommentCard(
    comment: BlogComment,
    actions: @Composable () -> Unit,
    onUserClick: (User) -> Unit,
) {
    val colors = YamiboTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            UserAvatar(
                comment.author.avatarUrl,
                size = 38,
                modifier = Modifier.clickable { onUserClick(comment.author) })
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = comment.author.name,
                    modifier = Modifier.clickable { onUserClick(comment.author) },
                    color = colors.textOnBackground,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(comment.timeCreate.text, color = colors.textOnBackground.copy(alpha = 0.75f), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (comment.contentVisible == false) {
            Text(i18n("沒有權限存取此內容。"), color = colors.textOnBackground.copy(alpha = 0.8f))
        } else {
            HtmlRenderer(html = comment.contentHtml, modifier = Modifier.fillMaxWidth())
        }
        actions()
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
}

@Composable
private fun BlogCommentEditor(
    value: String,
    enabled: Boolean,
    submitting: Boolean,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
        YamiboTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().height(142.dp),
            enabled = enabled,
            label = i18n("內容區"),
            singleLine = false,
        )
        Spacer(Modifier.height(12.dp))
        YamiboPrimaryButton(
            text = i18n("評論"),
            busyText = i18n("評論中..."),
            enabled = enabled,
            busy = submitting,
            onClick = afterKeyboardDismiss(onSubmit),
            modifier = Modifier.fillMaxWidth(),
            fillContentWidth = true,
        )
    }
}

@Composable
private fun BlogEmptyComments() {
    YamiboEmptyContent(
        message = i18n("沒有找到評論"),
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 48.dp)
    )
}

@Composable
private fun BlogReaderLoading() {
    YamiboLoadingContent()
}

@Composable
private fun BlogReaderError(message: String, onRetry: () -> Unit) {
    YamiboErrorContent(message = message, onRetry = onRetry)
}
