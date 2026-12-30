package me.thenano.yamibo.yamibo_app.userspace.blog.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

/** Private forms and unsaved text live only inside the active account's composition. */
@Composable
internal fun SpacePage(title: String, content: @Composable () -> Unit) {
    val navigator = LocalNavigator.current
    val revision by UserStore.accountRevisions.collectAsState()
    key(revision) {
        Scaffold(
            containerColor = YamiboTheme.colors.creamBackground,
            contentColor = YamiboTheme.colors.textOnBackground,
            topBar = { YamiboTopBar(title, onBack = { navigator.pop() }) },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
                content()
            }
        }
    }
}

@Composable
internal fun <T : Any> SpaceLoad(
    vararg keys: Any?,
    request: suspend () -> YamiboResult<T>,
    content: @Composable (T) -> Unit,
) {
    key(keys.toList()) {
        val errors = LocalForumErrorMessageResolver.current
        var value by remember { mutableStateOf<T?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(retry) {
            error = null
            when (val result = request()) {
                is YamiboResult.Success -> value = result.value
                else -> error = i18n(errors.resolve(result))
            }
        }
        val current = value
        when {
            current != null -> content(current)
            error != null -> YamiboErrorContent(message = error.orEmpty(), onRetry = { retry++ })
            else -> YamiboLoadingContent()
        }
    }
}

/** One explicit submission per click. Rejections leave the current draft intact. */
internal class SpaceSubmission(
    private val scope: CoroutineScope,
    private val errors: ForumErrorMessageResolver,
) {
    private val revision = UserStore.accountRevision
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun <T> submit(
        request: suspend () -> YamiboResult<T>,
        onRejected: (YamiboResult.ApiFailure) -> Boolean = { false },
        onSuccess: (T) -> Unit,
    ) {
        if (busy || revision != UserStore.accountRevision) return
        busy = true
        error = null
        scope.launch {
            try {
                if (revision != UserStore.accountRevision) return@launch
                val result = try {
                    request()
                } catch (_: IllegalArgumentException) {
                    error = i18n("請檢查輸入的內容與格式。")
                    return@launch
                }
                if (revision != UserStore.accountRevision) return@launch
                when {
                    result is YamiboResult.Success -> onSuccess(result.value)
                    result is YamiboResult.ApiFailure && onRejected(result) -> Unit
                    else -> error = i18n(errors.resolve(result))
                }
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberSpaceSubmission(): SpaceSubmission {
    val scope = rememberCoroutineScope()
    val errors = LocalForumErrorMessageResolver.current
    return remember(scope, errors) { SpaceSubmission(scope, errors) }
}

@Composable
internal fun SpaceDialog(
    title: String,
    onDismiss: () -> Unit,
    action: SpaceSubmission,
    confirm: String? = null,
    enabled: Boolean = true,
    onConfirm: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YamiboTheme.colors
    AlertDialog(
        onDismissRequest = { if (!action.busy) onDismiss() },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
                action.error?.let { Text(it, color = colors.redAccent) }
            }
        },
        confirmButton = {
            if (confirm != null) {
                YamiboPrimaryButton(
                    text = confirm,
                    busyText = i18n("處理中…"),
                    enabled = enabled,
                    busy = action.busy,
                    onClick = afterKeyboardDismiss(onConfirm),
                )
            }
        },
        dismissButton = { YamiboActionChip(i18n("關閉"), onDismiss, enabled = !action.busy) },
    )
}

@Composable
internal fun SpaceInput(
    label: String,
    value: String,
    enabled: Boolean = true,
    lines: Int = 1,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    YamiboTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = label,
        enabled = enabled,
        singleLine = lines == 1,
        minLines = lines,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
    )
}

@Composable
internal fun <T> SpaceChoice(
    title: String,
    options: List<T>,
    selected: T,
    enabled: Boolean = true,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f))
        YamiboActionChip(label(selected), { open = true }, enabled = enabled && options.isNotEmpty())
    }
    if (open) {
        YamiboSingleSelectDialog(
            title = title,
            options = options,
            selected = selected,
            onDismiss = { open = false },
            onSelect = onSelect,
            label = { label(it) },
            dismissOnSelect = true,
        )
    }
}

internal fun String.readerNames() = split(Regex("[,，\\s]+")).filter(String::isNotBlank).distinct()

/** Allow closing a form while it is being fetched; writes are guarded separately. */
@Composable
internal fun <T : Any> SpaceDialogForm(
    title: String,
    onDismiss: () -> Unit,
    fetch: suspend () -> YamiboResult<T>,
    content: @Composable (T) -> Unit,
) {
    val errors = LocalForumErrorMessageResolver.current
    var form by remember { mutableStateOf<T?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        when (val result = fetch()) {
            is YamiboResult.Success -> form = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }
    val loaded = form
    if (loaded != null) {
        content(loaded)
    } else {
        SpaceDialog(title, onDismiss, rememberSpaceSubmission()) {
            Text(error ?: i18n("載入中…"))
            if (error != null) YamiboActionChip(i18n("重試"), { attempt++ })
        }
    }
}
