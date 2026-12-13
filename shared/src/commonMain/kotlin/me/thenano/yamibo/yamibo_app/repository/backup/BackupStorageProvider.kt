package me.thenano.yamibo.yamibo_app.repository.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.repository.BackupRepository

interface BackupStorageProvider {
    suspend fun getSelectedFolderLabel(): String?
    suspend fun setSelectedFolder(uri: String): Result<Unit>
    suspend fun writeBackupFile(fileName: String, bytes: ByteArray): Result<BackupRepository.BackupFileInfo>
    suspend fun readBackupFile(sourceUri: String): Result<ByteArray>
    suspend fun listBackupFiles(): List<BackupRepository.BackupFileInfo>
    suspend fun getBackupStorageBytes(): Long
    suspend fun deleteBackupFile(fileInfo: BackupRepository.BackupFileInfo): Result<Unit>
}

/** Keep blocking provider calls off the caller's dispatcher, including opening and closing streams. */
internal suspend fun <T> runBackupIo(
    tag: String,
    operation: String,
    block: () -> T,
): Result<T> = withContext(Dispatchers.IO) {
    runCatching(block).onFailure { error ->
        if (error is CancellationException) throw error
        Logger.e(tag, "$operation failed", error)
    }
}
