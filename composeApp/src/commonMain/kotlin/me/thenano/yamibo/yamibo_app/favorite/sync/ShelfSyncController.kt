package me.thenano.yamibo.yamibo_app.favorite.sync

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.shelf.*
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal val LocalShelfSync = staticCompositionLocalOf<ShelfSyncController> { error("Missing shelf controller") }

@Composable
internal fun rememberShelfSync(auth: AuthRepository, db: Database): ShelfSyncController {
    val revision by UserStore.accountRevisions.collectAsState()
    return key(auth, db, revision) {
        val scope = rememberCoroutineScope()
        val shelf = remember { ShelfSyncController(auth, db, scope) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(shelf, lifecycle) {
            shelf.open()
            if (shelf.uid != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                shelf.synchronizeWhileActive()
            }
        }
        shelf
    }
}

internal enum class ShelfAction { Refresh, Metadata, PreviewReset, Reset, KeepLocal, UseRemote }

internal class ShelfSyncController(
    auth: AuthRepository,
    private val db: Database,
    private val scope: CoroutineScope,
) {
    private val client = auth.yamiboClient
    val site = client.appFavorites.site
    private val user = auth.currentUser()
    val uid = user?.uid?.value?.toLong()
    val username = user?.username
    private val repository = uid?.let { ShelfSyncRepository(client, db, site, it) }
    private val gate = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    var ready by mutableStateOf(false)
        private set
    var status by mutableStateOf(ShelfSyncStatus())
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var manual by mutableStateOf<ShelfAction?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var checked by mutableIntStateOf(0)
        private set
    var serials by mutableStateOf<Map<Long, String>>(emptyMap())
        private set
    private var retry = false
    private var deferred = false
    private val shouldResume get() = retry || status.pending > 0 && status.errors.isEmpty() && failure == null

    suspend fun open() {
        withContext(Dispatchers.IO) { ShelfAccounts.activate(db, site, uid) }
        repository?.let { accept(withContext(Dispatchers.Default) { it.status() }) }
        ready = true
    }

    /** Edits during a request stay queued. Returning to the foreground always pulls once. */
    suspend fun synchronizeWhileActive() = coroutineScope {
        val repo = repository ?: return@coroutineScope
        launch {
            ShelfAccounts.edits.drop(1).collectLatest {
                delay(350.milliseconds)
                wake.trySend(Unit)
            }
        }
        var failures = 0
        while (isActive) {
            gate.withLock {
                if (manual != null) {
                    deferred = true
                } else if (status.conflicts.isEmpty()) {
                    accept(withContext(Dispatchers.Default) { repo.sync() })
                }
            }
            failures = if (retry) (failures + 1).coerceAtMost(5) else 0
            val interval = if (failures == 0) 5.minutes else minOf(60, 5 shl (failures - 1)).seconds
            withTimeoutOrNull(interval) { wake.receive() }
        }
    }

    private fun accept(result: YamiboResult<ShelfSyncStatus>) {
        retry = false
        failure = null
        when (result) {
            is YamiboResult.Success -> {
                status = result.value
                if (status.revision != null) serials = status.serialStatus
            }
            else -> {
                retry = result is YamiboResult.Failure && result.reason == "REST request failed" ||
                    result is YamiboResult.ApiFailure && result.statusCode in 500..599
                failure = when {
                    result is YamiboResult.ApiFailure && result.statusCode == 401 || result is YamiboResult.NotLoggedIn ->
                        i18n("登入資訊過期，請重新登入")
                    result is YamiboResult.ApiFailure && result.code == "reset_rate_limited" ->
                        i18n("每 24 小時只能初始化一次，請稍後再試")
                    result is YamiboResult.ApiFailure && result.code == "revision_conflict" ->
                        i18n("書櫃已變更，請重新確認")
                    result is YamiboResult.ApiFailure && result.code == "favorite_not_allowed" ->
                        i18n("有帖子已無法收藏。本機變更已保留，請檢查帖子權限後再試。")
                    result is YamiboResult.Failure && result.reason == "REST request failed" ->
                        i18n("暫時無法連線，本機變更已保留。")
                    result is YamiboResult.Failure && result.reason.startsWith("Invalid REST") ||
                        result is YamiboResult.ApiFailure && result.statusCode in setOf(404, 503) ->
                        i18n("站點暫時無法提供書架同步，本機收藏已保留。")
                    else -> result.message().take(240)
                }
            }
        }
    }

    fun perform(action: ShelfAction) {
        val repo = repository ?: return
        if (busy) return
        val preview = status
        manual = action
        busy = true
        checked = 0
        scope.launch {
            try {
                gate.withLock {
                    accept(withContext(Dispatchers.Default) {
                        when (action) {
                            ShelfAction.Reset -> repo.reset(preview)
                            ShelfAction.Metadata -> repo.refreshAll { checked = it.checked }
                            ShelfAction.KeepLocal -> repo.sync(resolution = ShelfResolution.KeepLocal)
                            ShelfAction.UseRemote -> repo.sync(resolution = ShelfResolution.UseRemote)
                            else -> repo.sync()
                        }
                    })
                }
            } finally {
                busy = false
                if (manual == null && shouldResume) wake.trySend(Unit)
            }
        }
    }

    fun dismiss() {
        manual = null
        if (deferred || !busy && shouldResume) wake.trySend(Unit)
        deferred = false
    }
}
