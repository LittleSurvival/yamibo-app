package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.AlbumPhotoDestination
import io.github.littlesurvival.dto.payload.CreateAlbumPayload
import io.github.littlesurvival.dto.payload.DeleteAlbumPayload
import io.github.littlesurvival.dto.payload.DeleteAlbumPhotoPayload
import io.github.littlesurvival.dto.payload.MoveAlbumPhotoPayload
import io.github.littlesurvival.dto.payload.SetAlbumCoverPayload
import io.github.littlesurvival.dto.payload.UpdateAlbumPayload
import io.github.littlesurvival.dto.payload.UpdateAlbumPhotoPayload
import io.github.littlesurvival.dto.payload.UploadPayload
import io.github.littlesurvival.dto.query.AlbumListQuery
import io.github.littlesurvival.dto.query.AlbumPhotoQuery
import io.github.littlesurvival.dto.query.AlbumPhotosQuery
import io.github.littlesurvival.dto.query.DeleteAlbumQuery
import io.github.littlesurvival.dto.query.EditAlbumPhotoQuery
import io.github.littlesurvival.dto.query.EditAlbumQuery
import io.github.littlesurvival.dto.response.AlbumPhotoFormResponse
import io.github.littlesurvival.dto.value.AlbumId
import io.github.littlesurvival.dto.value.AlbumPictureId
import io.github.littlesurvival.dto.value.FormHash
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired

/** Discuz only exposes the signed-in user's albums. No album or upload forms go to disk. */
class AlbumRepository internal constructor(private val session: UserSpaceSession) {
    private val changes = MutableStateFlow(0)
    val revision = changes.asStateFlow()

    suspend fun fetchAlbums(page: Int = 1) = session.request {
        home.space.album.get(AlbumListQuery(page))
    }

    suspend fun fetchPhotos(albumId: AlbumId, page: Int) = session.request {
        home.space.album.get(AlbumPhotosQuery(albumId, page))
    }

    suspend fun fetchPhoto(pictureId: AlbumPictureId) = session.request {
        home.space.album.get(AlbumPhotoQuery(pictureId))
    }

    suspend fun albumForm(albumId: AlbumId?) = session.request {
        if (albumId == null) home.spacecp.album.get() else home.spacecp.album.get(EditAlbumQuery(albumId))
    }

    suspend fun create(payload: CreateAlbumPayload) = session.request { home.spacecp.album.post(payload) }.changed()

    suspend fun update(albumId: AlbumId, payload: UpdateAlbumPayload) = session.request {
        home.spacecp.album.post(EditAlbumQuery(albumId), payload)
    }.changed()

    suspend fun delete(
        albumId: AlbumId,
        hash: FormHash,
        destination: AlbumPhotoDestination,
        allowVisibilityChange: Boolean,
    ) = session.request {
        home.spacecp.album.delete(DeleteAlbumQuery(albumId), DeleteAlbumPayload(hash, destination, allowVisibilityChange))
    }.changed()

    suspend fun photoManagement(albumId: AlbumId, page: Int) = session.request {
        home.spacecp.album.get(AlbumPhotosQuery(albumId, page))
    }

    suspend fun photoForm(albumId: AlbumId, pictureId: AlbumPictureId) = session.request {
        home.spacecp.album.get(EditAlbumPhotoQuery(albumId, pictureId))
    }

    suspend fun renamePhoto(form: AlbumPhotoFormResponse, title: String) = session.request {
        val photo = form.photos.singleOrNull()?.takeIf { it.canEdit == true } ?: return@request invalidRequest()
        home.spacecp.album.post(
            EditAlbumPhotoQuery(form.album.albumId, photo.pictureId),
            UpdateAlbumPhotoPayload(form.formHash, title),
        )
    }.changed()

    suspend fun setCover(form: AlbumPhotoFormResponse) = session.request {
        val photo = form.photos.singleOrNull()?.takeIf { it.canSetCover == true } ?: return@request invalidRequest()
        home.spacecp.album.setCover(EditAlbumPhotoQuery(form.album.albumId, photo.pictureId), SetAlbumCoverPayload(form.formHash))
    }.changed()

    suspend fun movePhoto(form: AlbumPhotoFormResponse, destination: AlbumId, allowVisibilityChange: Boolean) = session.request {
        val photo = form.photos.singleOrNull()?.takeIf { it.canMove == true } ?: return@request invalidRequest()
        home.spacecp.album.move(
            EditAlbumPhotoQuery(form.album.albumId, photo.pictureId),
            MoveAlbumPhotoPayload(form.formHash, destination, allowVisibilityChange),
        )
    }.changed()

    suspend fun deletePhoto(form: AlbumPhotoFormResponse) = session.request {
        val photo = form.photos.singleOrNull()?.takeIf { it.canDelete == true } ?: return@request invalidRequest()
        home.spacecp.album.delete(
            EditAlbumPhotoQuery(form.album.albumId, photo.pictureId),
            DeleteAlbumPhotoPayload(form.formHash),
        )
    }.changed()

    /** Each entry point needs one configuration request, never a probe of both aliases. */
    suspend fun uploadConfig(fromAlbum: Boolean) = session.request {
        if (fromAlbum) home.spacecp.swfupload.get() else home.spacecp.upload.get()
    }.flatMapSuccess { response ->
        if (response.viewer.isLoggedIn && response.viewer.uid.value == session.currentUid()) {
            YamiboResult.Success(response.config)
        } else loginRequired()
    }

    suspend fun upload(payload: UploadPayload) = session.request {
        home.spacecp.swfupload.post(payload)
    }.flatMapSuccess { result ->
        val matches = if (payload.newAlbumName == null) result.albumId == (payload.albumId ?: AlbumId(0))
            else result.albumId.value > 0
        if (result.operation == "swfupload" && result.pictureId.value > 0 && matches) YamiboResult.Success(result)
        else invalidRequest()
    }.changed()

    private fun <T> YamiboResult<T>.changed() = mapSuccess {
        changes.update { previous -> previous + 1 }
        it
    }
}
