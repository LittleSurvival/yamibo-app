package me.thenano.yamibo.yamibo_app.thread.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.response.EditPostResponse
import io.github.littlesurvival.dto.response.NewThreadResponse
import io.github.littlesurvival.dto.response.ReplyResponse
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalForumRepository
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.threadId
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.yamiboLink
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.thread.editor.components.EditorFields
import me.thenano.yamibo.yamibo_app.thread.editor.components.EditorReview
import me.thenano.yamibo.yamibo_app.thread.editor.components.EditorRow
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView

@Composable
internal fun ForumEditorScreen(target: IForumEditorScreen, sameAccount: Boolean) {
    val colors = YamiboTheme.colors
    val navigator = LocalNavigator.current
    val auth = LocalAuthRepository.current
    val forums = LocalForumRepository.current
    val threads = LocalThreadRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    var reset by remember { mutableIntStateOf(0) }
    val state = remember(reset) { ForumEditorState(target, auth.userStore.currentUid()) }
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember(state, state.poll, reload) { mutableStateOf(true) }
    var failure by remember(state, state.poll, reload) { mutableStateOf<String?>(null) }
    var submitError by remember(state) { mutableStateOf<String?>(null) }
    var review by remember(state) { mutableStateOf<PostReview?>(null) }
    var discard by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun active() = target.account == UserStore.accountRevision && auth.userStore.currentUid() == state.uid

    LaunchedEffect(state, state.poll, reload) {
        if (!sameAccount) {
            failure = i18n("登入帳號已變更，請重新整理")
        } else {
            submitError = null
            val response = try {
                state.load(threads)
            } catch (_: IllegalArgumentException) {
                YamiboResult.Failure(i18n("請求參數無效"))
            }
            if (response !is YamiboResult.Success) failure = i18n(errors.resolve(response))
        }
        loading = false
    }

    fun leave(action: () -> Unit) {
        if (!state.busy) {
            if (state.dirty) discard = action else action()
        }
    }
    val back by rememberUpdatedState { leave { navigator.pop() } }
    DisposableEffect(navigator, target) {
        val handler: () -> Boolean = {
            if (navigator.currentScreen !== target) false else {
                back()
                true
            }
        }
        navigator.backHandlers.add(handler)
        onDispose { navigator.backHandlers.remove(handler) }
    }

    fun invalidate() {
        state.fid?.let { forums.invalidateForum(it) }
        target.tid?.let { threads.clearCachedThread(it) }
    }

    fun website() {
        val path = target.website(state.fid, state.poll, state.edit?.thread?.sortId?.value)
        navigator.replace(IActionWebView(
            title = target.title,
            initialUrl = path,
            successCondition = { url ->
                val link = yamiboLink(url)
                val tid = link?.threadId()
                if (target.tid == null) tid != null || link?.parameters?.get("mod") == "forumdisplay"
                else tid == target.tid
            },
            onSuccess = {
                if (active()) {
                    invalidate()
                    target.onPublished?.invoke()
                }
            },
        ))
    }

    fun finish(thread: ThreadId?, post: PostId?, moderated: Boolean, draft: Boolean) {
        if (!active()) return
        val message = when {
            draft -> i18n("已儲存為私人草稿")
            moderated -> i18n("已送出，等待審核")
            target.editPid != null -> i18n("帖子已更新")
            target.tid != null -> i18n("回覆已發表")
            else -> i18n("帖子已發表")
        }
        feedback.post(message)
        if (!draft) {
            invalidate()
            target.onPublished?.invoke()
        }
        if (navigator.currentScreen !== target) return
        if (!draft && !moderated && thread != null && target.onPublished == null) {
            val title = state.reply?.thread?.title ?: state.edit?.thread?.subject ?: state.subject
            navigator.replace(IThreadReaderScreen(thread, title, targetPid = post))
        } else navigator.pop()
    }

    fun submit(draft: Boolean) {
        if (state.busy || loading || review != null || failure != null || !active()) return
        submitError = state.validationError()
        if (submitError != null) return
        state.busy = true
        scope.launch {
            try {
                val result = try {
                    state.submit(threads, draft)
                } catch (_: IllegalArgumentException) {
                    submitError = i18n("請求參數無效")
                    return@launch
                }
                if (!active()) return@launch
                when (result) {
                    is YamiboResult.Success -> when (val response = result.value) {
                        is EditPostResponse -> finish(
                            response.threadId, response.postId, response.messageCode != "post_edit_succeed", false,
                        )
                        is ReplyResponse if response.forumId == state.fid && response.threadId == target.tid &&
                            response.operation == "post_reply" ->
                            finish(response.threadId, response.postId, response.moderated, false)
                        is NewThreadResponse if response.forumId == state.fid && response.operation == "post_newthread" &&
                            draft == (response.draft == true) && (response.moderated || response.threadId != null) ->
                            finish(response.threadId, response.postId, response.moderated, draft)
                        else -> review = state.postReview(draft)
                    }
                    is YamiboResult.ApiFailure -> when {
                        state.verification.requestImage(result) -> submitError = i18n("請完成驗證後再發布")
                        result.code == "attachment_changed" || result.statusCode >= 500 -> review = state.postReview(draft)
                        else -> submitError = i18n(errors.resolve(result))
                    }
                    is YamiboResult.Failure -> review = state.postReview(draft)
                    is YamiboResult.WafChallenge -> submitError = i18n(errors.resolve(result))
                }
                if (review != null) invalidate()
            } finally {
                state.busy = false
            }
        }
    }

    Scaffold(
        containerColor = colors.creamBackground,
        contentColor = colors.textDark,
        modifier = Modifier.fillMaxSize().imePadding(),
        topBar = {
            YamiboTopBar(
                title = target.title, onBack = back,
                subtitle = state.thread?.forum?.name ?: state.reply?.thread?.title ?: state.edit?.thread?.subject,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (loading) {
                YamiboLoadingContent()
                return@Box
            }
            Column(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val reason = failure
                if (reason != null) {
                    Text(reason, color = colors.redAccent)
                    if (sameAccount) {
                        if (state.newerSource != null) {
                            EditorReview(state)
                            YamiboActionChip(i18n("載入最新原文"), { leave { reset++ } })
                        } else {
                            YamiboActionChip(i18n("重試"), { reload++ })
                        }
                        if (state.poll) YamiboActionChip(i18n("一般主題"), { state.poll = false })
                    }
                } else {
                    EditorFields(state)
                    submitError?.let { Text(it, color = colors.redAccent) }
                    val pending = review
                    if (pending != null) {
                        Text(i18n("無法確認送出結果。請先核對帖子或草稿，避免重複送出。"), color = colors.redAccent)
                        EditorRow {
                            if (state.edit != null) EditorReview(state)
                            pending.native?.let { screen ->
                                YamiboActionChip(i18n("核對狀態"), { navigator.navigate(screen) })
                            }
                            YamiboActionChip(i18n("到網站核對"), {
                                navigator.navigate(IPlatformWebView(link = pending.website, title = target.title))
                            })
                            YamiboActionChip(i18n("已核對，重新載入表單"), {
                                review = null
                                reload++
                            })
                        }
                    } else {
                        YamiboPrimaryButton(
                            text = if (state.edit != null) i18n("儲存") else i18n("發布"),
                            busyText = i18n("提交中..."),
                            enabled = state.edit == null || state.dirty,
                            busy = state.busy, onClick = afterKeyboardDismiss { submit(false) },
                            modifier = Modifier.fillMaxWidth(), fillContentWidth = true,
                        )
                    }
                }
                if (sameAccount) EditorRow {
                    if (review == null && reason == null) {
                        if (state.thread?.draft?.allowSave == true) {
                            YamiboActionChip(i18n("儲存草稿"), afterKeyboardDismiss { submit(true) }, enabled = !state.busy)
                        }
                        YamiboActionChip(i18n("重新載入表單"), afterKeyboardDismiss { reload++ }, enabled = !state.busy)
                    }
                    YamiboActionChip(i18n("進階網頁編輯器"), { leave { website() } }, enabled = !state.busy)
                }
            }
        }
    }

    discard?.let { action ->
        AlertDialog(
            onDismissRequest = { discard = null },
            title = { Text(i18n("捨棄未儲存的變更？")) },
            text = { Text(i18n("尚未送出的內容將會清除。")) },
            confirmButton = { YamiboActionChip(i18n("捨棄"), { discard = null; action() }) },
            dismissButton = { YamiboActionChip(i18n("取消"), { discard = null }) },
            containerColor = colors.creamSurface,
            titleContentColor = colors.brownPrimary,
            textContentColor = colors.textDark,
        )
    }
}
