package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.AlbumPhoto
import io.github.littlesurvival.dto.model.AlbumSummary
import io.github.littlesurvival.dto.page.AlbumListPage
import io.github.littlesurvival.dto.page.AlbumPhotoPage
import io.github.littlesurvival.dto.query.AlbumPhotosQuery
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.hasHttpScheme
import me.thenano.yamibo.yamibo_app.util.rememberImageRequest

@Composable
private fun <T> PickerContent(key: Any?, fetch: suspend () -> YamiboResult<T>, content: @Composable (T) -> Unit) {
    val errors = LocalForumErrorMessageResolver.current
    var retry by remember(key) { mutableIntStateOf(0) }
    var result by remember(key, retry) { mutableStateOf<YamiboResult.Success<T>?>(null) }
    var failure by remember(key, retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(key, retry) {
        when (val response = fetch()) {
            is YamiboResult.Success -> result = response
            else -> failure = i18n(errors.resolve(response))
        }
    }
    val loaded = result
    when {
        loaded != null -> content(loaded.value)
        failure != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(failure.orEmpty(), color = YamiboTheme.colors.redAccent)
            YamiboActionChip(i18n("重試"), { retry++ })
        }
        else -> YamiboLoadingContent(Modifier.size(48.dp))
    }
}

@Composable
internal fun SmileyDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val threads = LocalThreadRepository.current
    val colors = YamiboTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(i18n("表情")) },
        text = {
            PickerContent(Unit, { threads.fetchSmileys() }) { catalogue ->
                val groups = catalogue.categories.filter { it.items.isNotEmpty() }
                if (groups.isEmpty()) {
                    Text(i18n("沒有可用的表情"))
                    return@PickerContent
                }
                var selected by remember { mutableStateOf(groups.first()) }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
                        EditorRow {
                            groups.forEach { group ->
                                YamiboActionChip(group.name, { selected = group }, group.id == selected.id)
                            }
                        }
                    }
                    LazyVerticalGrid(GridCells.Adaptive(60.dp), Modifier.heightIn(max = 340.dp)) {
                        items(selected.items) { item ->
                            Column(
                                modifier = Modifier.clickable {
                                    onPick(item.code)
                                    onDismiss()
                                }.padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (item.imageUrl.isNotBlank()) AsyncImage(
                                    model = rememberImageRequest(item.imageUrl),
                                    contentDescription = item.code,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(item.code, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { YamiboActionChip(i18n("關閉"), onDismiss) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}

@Composable
internal fun EditorAlbumDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val colors = YamiboTheme.colors
    val threads = LocalThreadRepository.current
    val albums = LocalBlogRepository.current.albums
    var albumPage by remember { mutableIntStateOf(1) }
    var photoPage by remember { mutableIntStateOf(1) }
    var album by remember { mutableStateOf<AlbumSummary?>(null) }
    var photo by remember { mutableStateOf<AlbumPhoto?>(null) }
    val current = album
    fun back() {
        when {
            photo != null -> photo = null
            album != null -> album = null
            else -> onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = ::back,
        title = { Text(current?.name?.ifBlank { i18n("預設相簿") } ?: i18n("相簿選圖")) },
        text = {
            val picked = photo
            when {
                current == null -> PickerContent<AlbumListPage>(albumPage, { albums.fetchAlbums(albumPage) }) { page ->
                    Column {
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(listOf(page.defaultAlbum) + page.albums) { choice ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        album = choice
                                        photoPage = 1
                                    }.padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(choice.name.ifBlank { i18n("預設相簿") }, Modifier.weight(1f))
                                    Text(choice.pictureCount.toString(), color = colors.brownPrimary)
                                }
                            }
                        }
                        YamiboPageNavigation(page.pagination) { albumPage = it }
                    }
                }
                picked == null -> PickerContent<AlbumPhotoPage>(current.albumId to photoPage, {
                    threads.fetchEditorPhotos(AlbumPhotosQuery(current.albumId, photoPage, 20))
                }) { page ->
                    val available = page.photos.filter { item ->
                        val url = item.url.orEmpty()
                        url.hasHttpScheme() &&
                            url.none { it == '[' || it == ']' || it.isISOControl() }
                    }
                    Column {
                        if (available.isEmpty()) Text(i18n("本頁沒有可用的照片"))
                        LazyVerticalGrid(GridCells.Adaptive(80.dp), Modifier.heightIn(max = 320.dp)) {
                            items(available) { item ->
                                AsyncImage(
                                    model = rememberImageRequest(item.thumbnailUrl?.takeIf { it.isNotBlank() } ?: item.url.orEmpty()),
                                    contentDescription = item.title.ifBlank { item.filename },
                                    modifier = Modifier.aspectRatio(1f).padding(3.dp).clickable { photo = item },
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                        YamiboPageNavigation(page.pagination) { photoPage = it }
                    }
                }
                else -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AsyncImage(
                        model = rememberImageRequest(picked.url.orEmpty()),
                        contentDescription = picked.title.ifBlank { picked.filename },
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                    )
                    Text(i18n("插入後，讀者可從帖子取得這張照片的網址。"))
                }
            }
        },
        confirmButton = {
            val url = photo?.url
            if (url != null) YamiboActionChip(i18n("插入圖片"), {
                onPick(url)
                onDismiss()
            }, selected = true)
        },
        dismissButton = { YamiboActionChip(if (current == null) i18n("關閉") else i18n("返回"), ::back) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
