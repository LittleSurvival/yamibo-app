package me.thenano.yamibo.yamibo_app.favorite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.ShelfItem
import io.github.littlesurvival.dto.payload.EditFavoritePayload
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.payload.ShelfOperation
import io.github.littlesurvival.dto.payload.ShelfUpdate
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.UserId
import io.ktor.http.Url
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalFavoriteSyncRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalWebsiteFavoriteRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.hasHttpScheme
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash

@Composable
internal fun WebsiteFavoriteButton(
    target: FavoriteTarget.Writable,
    ownerId: UserId? = null,
    modifier: Modifier = Modifier,
) {
    val account by UserStore.accountRevisions.collectAsState()
    var open by remember(target, ownerId, account) { mutableStateOf(false) }
    Box(modifier) { YamiboActionChip(i18n("網站收藏"), { open = true }) }
    if (open) WebsiteFavoriteDialog(target, ownerId, onDismiss = { open = false })
}

/** A known row can be edited or removed by ID. Content screens can also remove by target directly. */
@Composable
internal fun WebsiteFavoriteDialog(
    target: FavoriteTarget.Writable,
    ownerId: UserId? = null,
    favoriteId: FavoriteId? = null,
    description: String? = null,
    title: String? = null,
    remove: Boolean = false,
    onChanged: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val repository = LocalWebsiteFavoriteRepository.current
    val sync = LocalFavoriteSyncRepository.current
    val feedback = LocalAppFeedbackController.current
    val errors = LocalForumErrorMessageResolver.current
    val auth = LocalAuthRepository.current
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    val revision by UserStore.accountRevisions.collectAsState()
    val started = remember { revision }
    val uid = auth.currentUser()?.user?.uid
    var text by remember(target, favoriteId) { mutableStateOf(description.orEmpty()) }
    var deleting by remember { mutableStateOf(remove) }
    var clear by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val editing = favoriteId != null
    val needsOwner = target is FavoriteTarget.Blog || target is FavoriteTarget.Album
    val validOwner = !needsOwner || (ownerId?.value ?: 0) > 0
    val validText = clear || ('\u0000' !in text && text.encodeToByteArray().size <= 65535 &&
        (text.isNotBlank() || (!editing && text.isEmpty())))
    val action = when {
        deleting -> i18n("取消網站收藏")
        editing -> i18n("修改收藏說明")
        else -> i18n("加入網站收藏")
    }
    if (revision != started) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    fun submit() {
        if (submitting || uid == null || started != UserStore.accountRevision) return
        submitting = true
        error = null
        scope.launch {
            try {
                val result = auth.refreshFormHash().flatMapSuccess { hash ->
                    when {
                        started != UserStore.accountRevision -> YamiboResult.Failure(i18n("登入帳號已變更"))
                        deleting -> repository.deleteFavorite(uid, target, favoriteId, hash)
                        favoriteId != null -> repository.editFavorite(favoriteId, EditFavoritePayload(hash, if (clear) "" else text))
                        else -> repository.addFavorite(uid, AddFavoriteQuery(target, ownerId), FavoritePayload(hash, text))
                    }
                }
                if (started != UserStore.accountRevision) return@launch
                if (result is YamiboResult.Success) {
                    if (target is FavoriteTarget.Thread && (deleting || !editing)) {
                        sync.updateWebsiteMapping(target.id, result.value.favoriteId, deleting)
                    }
                    feedback.post(result.value.message.ifBlank { i18n("網站收藏已更新") })
                    onChanged()
                    onDismiss()
                } else error = i18n(errors.resolve(result))
            } finally {
                submitting = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(action) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!title.isNullOrBlank()) Text(title)
                when {
                    uid == null -> Text(i18n("請先登入"))
                    deleting -> Text(i18n("從網站移除此收藏？本機書架會保留。"))
                    else -> {
                        YamiboTextField(
                            text, { text = it }, i18n("收藏說明"), Modifier.fillMaxWidth(),
                            enabled = !submitting && !clear, singleLine = false, minLines = 2, maxLines = 6,
                            isError = !validText,
                        )
                        if (editing) {
                            YamiboActionChip(i18n("清除說明"), { clear = !clear }, selected = clear, enabled = !submitting)
                        } else {
                            YamiboActionChip(i18n("取消網站收藏"), {
                                error = null
                                deleting = true
                            }, enabled = !submitting)
                        }
                        if (!validText) Text(i18n("請填寫有效的說明或選擇清除"), color = colors.redAccent)
                    }
                }
                error?.let { Text(it, color = colors.redAccent) }
            }
        },
        confirmButton = {
            if (uid != null) YamiboActionChip(
                if (submitting) i18n("處理中…") else action, { submit() }, selected = true,
                enabled = !submitting && (deleting || (validText && (editing || validOwner))),
            )
        },
        dismissButton = { YamiboActionChip(i18n("關閉"), onDismiss, enabled = !submitting) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
    )
}

@Composable
internal fun ShelfForm(
    title: String,
    busy: Boolean,
    failure: String?,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirm: String = i18n("儲存"),
    fields: @Composable () -> Unit,
) {
    val colors = YamiboTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                fields()
                failure?.let { Text(it, color = colors.redAccent) }
            }
        },
        confirmButton = {
            YamiboActionChip(if (busy) i18n("處理中…") else confirm, onConfirm, selected = true, enabled = enabled && !busy)
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss, enabled = !busy) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
    )
}

@Composable
internal fun ShelfConfirm(
    title: String,
    detail: String,
    busy: Boolean,
    failure: String?,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    onConfirm: () -> Unit,
) = ShelfForm(title, busy, failure, enabled, onDismiss, onConfirm, i18n("確定")) { Text(detail) }

@Composable
internal fun ShelfCardEditor(
    item: ShelfItem,
    names: Map<String, String>,
    busy: Boolean,
    failure: String?,
    onDismiss: () -> Unit,
    onSave: (List<ShelfOperation>) -> Unit,
) {
    val card = when (item) {
        is ShelfItem.Thread -> item.card
        is ShelfItem.Novel -> item.card
        else -> null
    }
    val placement = item.placement() ?: return
    var title by remember(item) { mutableStateOf(item.displayTitle()) }
    var cover by remember(item) { mutableStateOf(card?.cover.orEmpty()) }
    var manual by remember(item) { mutableStateOf(card?.coverManual == true) }
    var fid by remember(item) { mutableStateOf(card?.fid?.value?.toString().orEmpty()) }
    var locations by remember(item) { mutableStateOf(placement.containerIds.toSet()) }
    val validTitle = title.isNotBlank() && title.encodeToByteArray().size <= 512
    val validCover = cover.isEmpty() || cover.encodeToByteArray().size <= 2048 &&
        cover.none(Char::isWhitespace) && cover.hasHttpScheme() &&
        runCatching { Url(cover).let { it.host.isNotEmpty() && it.user == null && it.password == null } }.getOrDefault(false)
    val forum = fid.toIntOrNull()?.takeIf { it > 0 }?.let(::ForumId)
    val validForum = fid.isEmpty() || forum != null
    val changes = buildList {
        if (card == null) {
            if (title != item.displayTitle()) add(ShelfOperation.EditTitle(item.id, title))
        } else {
            val name = title.takeIf { it != card.name }
            val board = if (forum != card.fid) ShelfUpdate(forum) else null
            val image = if (cover != card.cover.orEmpty()) ShelfUpdate(cover.ifEmpty { null }) else null
            val lock = manual.takeIf { it != (card.coverManual == true) }
            if (name != null || board != null || image != null || lock != null) {
                add(ShelfOperation.EditCard(item.id, name, board, image, lock))
            }
        }
        if (locations != placement.containerIds.toSet()) {
            add(ShelfOperation.PlaceItem(item.id, locations.toList(), placement.favoriteAtMs))
        }
    }
    ShelfForm(
        i18n("編輯書架項目"), busy, failure,
        changes.isNotEmpty() && validTitle && validCover && validForum && locations.size in 1..64,
        onDismiss, { onSave(changes) },
    ) {
        YamiboTextField(title, { title = it }, i18n("標題"), Modifier.fillMaxWidth(), enabled = !busy, isError = !validTitle)
        if (card != null) {
            YamiboTextField(fid, { fid = it }, i18n("版面編號（選填）"), Modifier.fillMaxWidth(), enabled = !busy, isError = !validForum)
            YamiboTextField(cover, { cover = it; manual = it.isNotEmpty() }, i18n("封面網址（選填）"),
                Modifier.fillMaxWidth(), enabled = !busy, isError = !validCover)
            YamiboActionChip(i18n("更新卡片時保留封面"), { manual = !manual }, selected = manual, enabled = !busy)
        }
        Text(i18n("選擇分類或合集（1 至 64 個）"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, name) in names) {
                YamiboActionChip(name, {
                    locations = if (id in locations) locations - id else locations + id
                }, selected = id in locations, enabled = !busy && (id in locations || locations.size < 64))
            }
        }
    }
}

@Composable
internal fun ShelfDeleteContainer(
    name: String,
    category: Boolean,
    busy: Boolean,
    failure: String?,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    var move by remember { mutableStateOf(category) }
    ShelfForm(i18n("刪除「{}」？", name), busy, failure, true, onDismiss, { onConfirm(move) }, i18n("刪除")) {
        if (category) {
            YamiboActionChip(i18n("將書籍移至預設分類"), { move = !move }, selected = move, enabled = !busy)
        }
        when {
            move -> Text(i18n("分類和其中的合集會刪除，書籍會移至預設分類。"))
            category -> Text(
                i18n("分類和其中的合集會刪除。沒有其他分類或合集的書籍也會移除，並可能取消網站收藏。"),
                color = YamiboTheme.colors.redAccent,
            )
            else -> Text(i18n("只存在此合集的書籍會從雲端書架移除，並可能取消網站收藏。"), color = YamiboTheme.colors.redAccent)
        }
    }
}
