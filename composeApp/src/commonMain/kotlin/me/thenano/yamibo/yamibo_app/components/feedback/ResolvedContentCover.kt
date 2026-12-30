package me.thenano.yamibo.yamibo_app.components.feedback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import me.thenano.yamibo.yamibo_app.LocalContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.ContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteStoreRepository

@Composable
fun resolvedContentCoverUrl(
    targetType: FavoriteStoreRepository.FavoriteTargetType,
    targetId: Long,
    fallback: String?,
    hasShelfCover: Boolean = false,
): String? {
    val coverTargetType = remember(targetType) {
        ContentCoverRepository.TargetType.entries.firstOrNull { it.name == targetType.name }
    } ?: return fallback
    val repository = LocalContentCoverRepository.current
    val key = remember(coverTargetType, targetId) {
        ContentCoverRepository.Key(
            targetType = coverTargetType,
            targetId = targetId,
        )
    }
    val cover by repository.observeCover(key).collectAsState(null)
    if (hasShelfCover) {
        // A device-local override never travels with the shelf. Remote covers (including
        // an explicit removal) belong to the author-specific item, not the thread ID.
        return cover?.takeIf { !it.dynamicEnabled }?.manualCoverUrl?.takeIf {
            it.startsWith("file://") || it.startsWith("content://") || it.startsWith("yamibo-image://")
        } ?: fallback
    }
    return cover?.resolvedUrl ?: fallback
}

