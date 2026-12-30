package me.thenano.yamibo.yamibo_app.message.controller

import androidx.compose.runtime.*
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.PrivateMessagePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.task.AppTaskState

internal sealed interface PrivateMessageState {
    data object Loading : PrivateMessageState
    data class Success(val page: PrivateMessagePage) : PrivateMessageState
    data class Error(val message: String) : PrivateMessageState
}

/** Owned by one conversation composition; sending remains owned by AppTaskManager. */
internal class PrivateMessageController(
    private val cachedPage: (Int?) -> PrivateMessagePage?,
    private val fetchPage: suspend (Int?) -> YamiboResult<PrivateMessagePage>,
    private val onRefreshFailure: (afterSend: Boolean, reason: String) -> Unit,
    private val errorMessages: ForumErrorMessageResolver,
) {
    private val initialPage = cachedPage(null)
    var state by mutableStateOf(initialPage?.let(PrivateMessageState::Success) ?: PrivateMessageState.Loading)
        private set
    val currentPage get() = (state as? PrivateMessageState.Success)?.page?.pagination?.page
    var input by mutableStateOf("")
    var refreshing by mutableStateOf(false)
        private set
    private val accountRevision = UserStore.accountRevision
    private fun taskKey(page: PrivateMessagePage) = AppTaskKey("message-send:$accountRevision:${page.target.uid.value}")
    var sendTaskKey by mutableStateOf(initialPage?.let(::taskKey))
        private set
    private var handledSubmissionId: Long? = null
    private var requestId = 0L
    private var activeLoad: Job? = null

    suspend fun loadPage(page: Int? = null, preferCache: Boolean = true, afterSend: Boolean = false): Unit = coroutineScope {
        val id = ++requestId
        activeLoad?.cancel()
        activeLoad = coroutineContext[Job]
        val previous = state as? PrivateMessageState.Success
        refreshing = previous != null
        if (previous == null) state = PrivateMessageState.Loading
        try {
            val cached = if (preferCache) cachedPage(page) else null
            val result = if (cached != null) YamiboResult.Success(cached) else fetchPage(page)
            // Some API versions return canceled requests as Failure values.
            coroutineContext.ensureActive()
            if (id != requestId) return@coroutineScope
            when (result) {
                is YamiboResult.Success -> {
                    sendTaskKey = taskKey(result.value)
                    state = PrivateMessageState.Success(result.value)
                }
                else -> {
                    val cause = (result as? YamiboResult.Failure)?.exception
                    if (cause is CancellationException) throw cause
                    val message = errorMessages.resolve(result)
                    coroutineContext.ensureActive()
                    if (id != requestId) return@coroutineScope
                    if (previous != null) onRefreshFailure(afterSend, message)
                    else state = PrivateMessageState.Error(message)
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            coroutineContext.ensureActive()
            if (id == requestId) {
                val reason = error.message.orEmpty()
                if (previous != null) onRefreshFailure(afterSend, reason)
                else state = PrivateMessageState.Error(reason)
            }
        } finally {
            if (id == requestId) {
                activeLoad = null
                refreshing = false
            }
        }
    }

    suspend fun refreshAfterDelete() {
        // Never show a deleted message as a fallback when the subsequent read fails.
        state = PrivateMessageState.Loading
        loadPage(preferCache = false)
    }

    suspend fun handleSendSuccess(succeeded: AppTaskState.Succeeded) {
        if (succeeded.key != sendTaskKey || handledSubmissionId == succeeded.submissionId) return
        handledSubmissionId = succeeded.submissionId
        input = ""
        loadPage(preferCache = false, afterSend = true)
    }
}

@Composable
internal fun PrivateMessageSendEffect(controller: PrivateMessageController, task: AppTaskState?) {
    val succeeded = task as? AppTaskState.Succeeded
    LaunchedEffect(controller, succeeded?.submissionId) {
        if (succeeded != null) controller.handleSendSuccess(succeeded)
    }
}
