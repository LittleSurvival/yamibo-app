package me.thenano.yamibo.yamibo_app.userspace.album

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.AlbumPhoto
import io.github.littlesurvival.dto.model.AlbumSummary
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.page.AlbumPhotoPage
import io.github.littlesurvival.dto.value.AlbumId
import io.github.littlesurvival.dto.value.AlbumPictureId
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.favorite.WebsiteFavoriteButton
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.thread.image.LocalImageClickListener
import me.thenano.yamibo.yamibo_app.userspace.album.components.*
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceLoad
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpacePage
import me.thenano.yamibo.yamibo_app.userspace.blog.components.visibilityLabel

/** AlbumId(0) is the default album. A picture link always uses the owner-only picture lookup. */
class IAlbumScreen(
    private val albumId: AlbumId? = null,
    private val pictureId: AlbumPictureId? = null,
) : Navigatable {
    override val id = buildId(albumId?.value, pictureId?.value)

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.current
        SpacePage(when {
            pictureId != null -> i18n("照片")
            albumId != null -> i18n("相簿內容")
            else -> i18n("我的相簿")
        }) {
            val albums = LocalBlogRepository.current.albums
            val revision by albums.revision.collectAsState()
            val active = navigator.currentScreen === this@IAlbumScreen && navigator.poppingIndex.intValue < 0
            var seen by remember { mutableIntStateOf(revision) }
            LaunchedEffect(active, revision) { if (active) seen = revision }
            when {
                pictureId != null -> SpaceLoad(seen, request = { albums.fetchPhoto(pictureId) }) {
                    AlbumPhotoDetail(it)
                }
                albumId != null -> AlbumPhotos(albumId, seen)
                else -> AlbumList(seen)
            }
        }
    }
}

@Composable
private fun AlbumList(revision: Int) {
    val repository = LocalBlogRepository.current.albums
    val navigator = LocalNavigator.current
    var page by remember { mutableIntStateOf(1) }
    var adding by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        FlowRow(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YamiboActionChip(i18n("新增相簿"), { adding = true }, selected = true)
            YamiboActionChip(i18n("上傳照片"), { uploading = true })
            YamiboActionChip(i18n("重新整理"), { reload++ })
        }
        SpaceLoad(page, revision, reload, request = { repository.fetchAlbums(page) }) { data ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    AlbumRow(data.defaultAlbum) { navigator.navigate(IAlbumScreen(data.defaultAlbum.albumId)) }
                }
                items(data.albums, key = { it.albumId.value }) { album ->
                    AlbumRow(album) { navigator.navigate(IAlbumScreen(album.albumId)) }
                }
                item { YamiboPageNavigation(data.pagination) { page = it } }
            }
        }
    }
    if (adding) {
        AlbumEditorDialog(null, { adding = false }) { id ->
            adding = false
            navigator.navigate(IAlbumScreen(id))
        }
    }
    if (uploading) AlbumUploadDialog(null) { uploading = false }
}

@Composable
private fun AlbumRow(album: AlbumSummary, open: () -> Unit) {
    val colors = YamiboTheme.colors
    Surface(
        onClick = open, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        color = colors.creamSurface, contentColor = colors.textOnSurface,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            album.coverUrl?.takeIf { it.isNotBlank() && album.coverPictureId?.value != 0 }?.let {
                AlbumThumbnail(it, album.name, Modifier.size(80.dp).clip(RoundedCornerShape(10.dp)), open)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(album.name, color = colors.textStrong, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(i18n("{} 張照片 · {}", album.pictureCount, visibilityLabel(album.friend)), fontSize = 13.sp)
                album.description?.takeIf(String::isNotBlank)?.let {
                    Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun AlbumPhotos(albumId: AlbumId, revision: Int) {
    val repository = LocalBlogRepository.current.albums
    val navigator = LocalNavigator.current
    val viewer = LocalAuthRepository.current.currentUser()?.user?.uid
    var page by remember { mutableIntStateOf(1) }
    var managing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AlbumPhoto?>(null) }
    val colors = YamiboTheme.colors
    SpaceLoad(page, revision, managing, request = {
        if (managing) repository.photoManagement(albumId, page).mapSuccess {
            AlbumPhotoPage(it.album, it.photos, it.pagination)
        } else repository.fetchPhotos(albumId, page)
    }) { data ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(146.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(data.album.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(i18n("{} 張照片 · {}", data.album.pictureCount, visibilityLabel(data.album.friend)))
                    data.album.description?.takeIf(String::isNotBlank)?.let { Text(it) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        YamiboActionChip(i18n("上傳照片"), { uploading = true })
                        YamiboActionChip(
                            if (managing) i18n("完成管理") else i18n("管理照片"),
                            { managing = !managing }, selected = managing,
                        )
                        if (albumId.value > 0) {
                            YamiboActionChip(i18n("編輯相簿"), { editing = true })
                            YamiboActionChip(i18n("刪除相簿"), { deleting = true })
                            if (viewer != null) WebsiteFavoriteButton(FavoriteTarget.Album(albumId), viewer)
                        }
                    }
                }
            }
            if (data.photos.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                YamiboEmptyContent(i18n("這本相簿還沒有照片"))
            }
            items(data.photos, key = { it.pictureId.value }) { photo ->
                val canManage = photo.canEdit == true || photo.canMove == true ||
                    photo.canSetCover == true || photo.canDelete == true
                val open = {
                    if (managing && canManage) selected = photo
                    else navigator.navigate(IAlbumScreen(pictureId = photo.pictureId))
                }
                Surface(
                    onClick = open, shape = RoundedCornerShape(12.dp),
                    color = colors.creamSurface, contentColor = colors.textOnSurface,
                ) {
                    Column {
                        val src = photo.thumbnailUrl?.takeIf(String::isNotBlank) ?: photo.url
                        if (photo.status == 1 || src.isNullOrBlank()) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                                Text(if (photo.status == 1) i18n("待審核") else i18n("暫無預覽"))
                            }
                        } else {
                            AlbumThumbnail(src, photo.title, Modifier.fillMaxWidth().aspectRatio(1f), open)
                        }
                        Text(
                            photo.title.ifBlank { photo.filename }, modifier = Modifier.padding(8.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        )
                        if (managing) {
                            Text(
                                if (canManage) i18n("管理照片") else i18n("僅供查看"),
                                Modifier.padding(start = 8.dp, bottom = 8.dp), fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                YamiboPageNavigation(data.pagination) { page = it }
            }
        }
    }
    if (editing) AlbumEditorDialog(albumId, { editing = false }) { editing = false }
    if (uploading) AlbumUploadDialog(albumId) { uploading = false }
    if (deleting) DeleteAlbumDialog(albumId, { deleting = false }) {
        deleting = false
        navigator.pop()
    }
    selected?.let { photo ->
        PhotoManagementDialog(photo, onDismiss = { selected = null }, onRemoved = { selected = null })
    }
}

@Composable
private fun AlbumThumbnail(url: String, label: String, modifier: Modifier, open: () -> Unit) {
    CompositionLocalProvider(LocalImageClickListener provides open) {
        ImageViewer(
            url = url, modifier = modifier, contentDescription = label, contentScale = ContentScale.Crop,
            fillContainer = true, enableContextMenu = false, isDarkTheme = YamiboTheme.colors.creamSurface.luminance() < 0.5f,
        )
    }
}
