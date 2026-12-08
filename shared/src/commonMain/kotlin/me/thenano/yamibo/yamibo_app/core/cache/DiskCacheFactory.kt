package me.thenano.yamibo.yamibo_app.core.cache

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.ktor.util.date.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.buffer
import okio.use

data class CacheStorageUsage(
    val key: String,
    val label: String,
    val bytes: Long,
)

data class CacheStorageBreakdown(
    val rootPath: String,
    val usages: List<CacheStorageUsage>,
)

@Serializable
data class ThreadForumInfo(val fid: ForumId, val authorId: UserId? = null, val title: String = "", val isRedirect: Boolean = false) {
    internal fun withKnownDetails(previous: ThreadForumInfo?): ThreadForumInfo = when {
        previous == null || previous.isRedirect -> this
        // A redirect tells us the old board. Keep an already known destination.
        isRedirect -> if (previous.fid != fid) previous else this
        previous.fid == fid -> copy(authorId = authorId ?: previous.authorId, title = title.ifBlank { previous.title })
        else -> this
    }
}

private val threadForumLifetime = 24.hours

class ThreadForumIndex internal constructor(private val disk: DiskCache<ThreadForumInfo>) {
    private data class Listed(val info: ThreadForumInfo, val seenAt: Long, val restored: Boolean)
    private val lists = MutableStateFlow<Map<String, Map<ThreadId, Listed>>>(emptyMap())
    private val diskMutex = Mutex()

    fun rememberListed(scope: String, entries: Map<ThreadId, ThreadForumInfo>, restored: Boolean = false) {
        if (entries.isEmpty()) return
        val now = getTimeMillis()
        lists.update { current ->
            val topics = LinkedHashMap(current[scope].orEmpty())
            for ((tid, info) in entries) {
                if (tid.value <= 0 || info.fid.value <= 0) continue
                val previous = topics[tid]?.takeIf { now - it.seenAt <= threadForumLifetime.inWholeMilliseconds }
                if (restored && previous != null) continue
                topics.remove(tid)
                topics[tid] = Listed(info.withKnownDetails(previous?.info), now, restored)
            }
            while (topics.size > 256) topics.remove(topics.keys.first())
            val scopes = LinkedHashMap(current)
            scopes.remove(scope)
            scopes[scope] = topics
            if (scopes.size > 4) scopes.remove(scopes.keys.first())
            scopes
        }
    }

    private fun listed(scope: String, tid: ThreadId) = lists.value[scope]?.get(tid)
        ?.takeIf { getTimeMillis() - it.seenAt <= threadForumLifetime.inWholeMilliseconds }

    suspend fun get(scope: String, tid: ThreadId): ThreadForumInfo? {
        listed(scope, tid)?.takeUnless { it.restored }?.info
            ?.takeIf { it.authorId != null && it.title.isNotBlank() }?.let { return it }
        return withContext(Dispatchers.IO) {
            diskMutex.withLock {
                val saved = disk.get("${scope}_${tid.value}")
                val entry = listed(scope, tid) ?: return@withLock saved
                if (entry.restored && saved != null) saved.withKnownDetails(entry.info) else entry.info.withKnownDetails(saved)
            }
        }
    }

    suspend fun remember(scope: String, tid: ThreadId, info: ThreadForumInfo) {
        if (tid.value <= 0 || info.fid.value <= 0) return
        withContext(Dispatchers.IO) {
            diskMutex.withLock {
                val key = "${scope}_${tid.value}"
                val current = listed(scope, tid)
                var resolved = info.withKnownDetails(current?.info)
                try {
                    val previous = disk.get(key)
                    resolved = resolved.withKnownDetails(previous)
                    if (previous != resolved) disk.set(key, resolved)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w("ThreadForumIndex", "Failed to cache board for thread ${tid.value}", error)
                }
                if (current == null || current.info != resolved || current.restored) rememberListed(scope, mapOf(tid to resolved))
            }
        }
    }

    internal fun clearMemory() { lists.value = emptyMap() }
}

class DiskCacheFactory(
    dbFactory: DatabaseFactory,
    val json: Json = Json { ignoreUnknownKeys = true },
    val cacheDirPath: String, // Base cache directory from platform
    val database: Database = Database(dbFactory.createDriver()),
) {
    val fileSystem = FileSystem.SYSTEM
    val rootCacheDir = cacheDirPath.toPath() / "yamibo_cache"
    var backupStorageUsageProvider: (suspend () -> Long)? = null
    var imageCacheClearer: (suspend () -> okio.Path?)? = null
    @PublishedApi
    internal val memoryCacheClearers = mutableListOf<() -> Unit>()

    val threadForums = ThreadForumIndex(create("thread_forum", maxSize = 512, expiration = threadForumLifetime))
        .also { memoryCacheClearers += it::clearMemory }

    /**
     * Create a new DiskCache instance for a specific type <T>
     * @param namespace The separator name to prevent cache key collision
     * @param maxSize Maximum entries before LRU eviction triggers
     * @param expiration How much duration an entry lives (null for no time-based expiration, uses only LRU)
     */
    inline fun <reified T : Any> create(
        namespace: String,
        maxSize: Int = 100,
        expiration: Duration? = null,
        noinline removeIndex: ((String) -> Unit)? = null,
    ): DiskCache<T> {
        val serializer = try {
            kotlinx.serialization.serializer<T>()
        } catch (e: Exception) {
            Logger.e("", "DiskCacheFactory: Could not find serializer for ${T::class.simpleName}. Disk cache will be disabled, using L1 MemoryCache only.", e)
            null
        }

        return DiskCacheImpl(
            namespace = namespace,
            maxSize = maxSize,
            expirationMs = expiration?.inWholeMilliseconds,
            database = database,
            json = json,
            rootCacheDir = rootCacheDir,
            fileSystem = fileSystem,
            serializer = serializer,
            removeIndex = removeIndex,
        ).also { memoryCacheClearers += it::clearMemory }
    }

    suspend fun getCacheStorageBreakdown(): CacheStorageBreakdown = withContext(Dispatchers.IO) {
        val grouped = linkedMapOf(
            "images" to CacheStorageUsage("images", i18n("圖片"), 0L),
            "pages" to CacheStorageUsage("pages", i18n("帖子/論壇頁面"), 0L),
            "userspace" to CacheStorageUsage("userspace", i18n("用戶空間/日志"), 0L),
            "other" to CacheStorageUsage("other", i18n("其他"), 0L),
        )

        grouped["backup"] = CacheStorageUsage("backup", i18n("設定與收藏備份"), 0L)

        fun addUsage(key: String, bytes: Long) {
            if (bytes <= 0L) return
            val current = grouped[key] ?: grouped.getValue("other")
            grouped[current.key] = current.copy(bytes = current.bytes + bytes)
        }

        if (fileSystem.exists(rootCacheDir)) {
            fileSystem.list(rootCacheDir).forEach { child ->
                val key = child.name
                addUsage(cacheNamespaceGroup(key), calculateSize(child) ?: 0L)
            }
        }

        val cacheRoot = cacheDirPath.toPath()
        val coilDirs = listOf("image_cache", "coil_image_cache", "coil3_disk_cache")
        (coilDirs + listOf("images"))
            .map { cacheRoot / it }
            .filter { fileSystem.exists(it) }
            .forEach { addUsage("images", calculateSize(it) ?: 0L) }

        if (fileSystem.exists(cacheRoot)) {
            val knownTopLevel = (coilDirs + listOf("images", "yamibo_cache")).toSet()
            fileSystem.list(cacheRoot)
                .filter { it.name !in knownTopLevel }
                .forEach { addUsage("other", calculateSize(it) ?: 0L) }
        }

        backupStorageUsageProvider?.invoke()?.let { addUsage("backup", it) }

        CacheStorageBreakdown(
            rootPath = cacheDirPath,
            usages = grouped.values.filter { it.bytes > 0L },
        )
    }

    private fun calculateSize(path: okio.Path): Long? {
        if (!fileSystem.exists(path)) return 0L
        return try {
            val meta = fileSystem.metadata(path)
            when {
                meta.isRegularFile -> meta.size ?: 0L
                meta.isDirectory -> {
                    var total = 0L
                    for (child in fileSystem.listRecursively(path)) {
                        val childMeta = runCatching { fileSystem.metadata(child) }
                            .onFailure { Logger.d("DiskCacheFactory", "Failed to read cache child metadata path=$child", it) }
                            .getOrNull() ?: continue
                        if (childMeta.isRegularFile) {
                            total += childMeta.size ?: 0L
                        }
                    }
                    total
                }
                else -> 0L
            }
        } catch (error: Exception) {
            Logger.w("DiskCacheFactory", "Failed to calculate cache size path=$path", error)
            null
        }
    }

    private fun cacheNamespaceGroup(namespace: String): String {
        return when (namespace) {
            "forum_page",
            "thread_page",
            "thread_forum",
            "tag_page",
            "novel_thread_cache" -> "pages"
            "user_space",
            "blog_page" -> "userspace"
            else -> "other"
        }
    }

    /** Clears application caches, leaving downloaded content and backups untouched. */
    suspend fun clearAllCache() = withContext(Dispatchers.IO) {
        val imageCacheDirectory = imageCacheClearer?.invoke()
        memoryCacheClearers.forEach { it() }
        database.transaction {
            database.diskCacheEntryQueries.clearAll()
            database.readerFloorPageQueries.clearAll()
        }
        if (fileSystem.exists(rootCacheDir)) {
            // Keep namespace directories available to existing cache instances.
            fileSystem.list(rootCacheDir).forEach { namespace ->
                if (fileSystem.metadata(namespace).isDirectory) {
                    fileSystem.list(namespace).forEach { fileSystem.deleteRecursively(it) }
                } else {
                    fileSystem.delete(namespace)
                }
            }
        }
        val cacheRoot = cacheDirPath.toPath()
        if (fileSystem.exists(cacheRoot)) {
            fileSystem.list(cacheRoot)
                .filter { it != rootCacheDir && it != imageCacheDirectory }
                .forEach { fileSystem.deleteRecursively(it) }
        }
    }
}

class DiskCacheImpl<T : Any>(
    private val namespace: String,
    private val maxSize: Int,
    private val expirationMs: Long?,
    database: Database,
    private val json: Json,
    rootCacheDir: okio.Path,
    private val fileSystem: FileSystem,
    private val serializer: KSerializer<T>?,
    private val removeIndex: ((String) -> Unit)? = null,
) : DiskCache<T> {

    private val queries = database.diskCacheEntryQueries
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lruMutex = Mutex()
    private val namespaceDir = rootCacheDir / namespace
    
    private data class MemoryEntry<T>(val value: T, val createdAt: Long)
    private val memoryCache = MutableStateFlow<Map<String, MemoryEntry<T>>>(emptyMap())

    @PublishedApi
    internal fun clearMemory() {
        memoryCache.value = emptyMap()
    }

    private fun putMemoryEntry(key: String, entry: MemoryEntry<T>) {
        memoryCache.update { current ->
            val updated = LinkedHashMap(current)
            updated.remove(key)
            updated[key] = entry
            while (updated.size > maxSize) {
                updated.keys.firstOrNull()?.let { updated.remove(it) } ?: break
            }
            updated
        }
    }

    private fun removeMemoryEntry(key: String) {
        memoryCache.update { current ->
            if (key !in current) return@update current
            LinkedHashMap(current).apply { remove(key) }
        }
    }

    private fun removeMemoryEntriesByPrefix(prefix: String) {
        memoryCache.update { current ->
            if (current.keys.none { it.startsWith(prefix) }) return@update current
            LinkedHashMap(current).apply {
                keys.filter { it.startsWith(prefix) }.forEach { remove(it) }
            }
        }
    }

    init {
        if (serializer != null) {
            try {
                fileSystem.createDirectories(namespaceDir)
            } catch (e: Exception) {
                Logger.e("DiskCacheImpl", "Failed to create namespace directory namespace=$namespace", e)
            }
        }
    }

    private fun getFilePath(key: String) = namespaceDir / "$key.json"

    override fun set(key: String, value: T, writeIndex: (() -> Unit)?) {
        val now = getTimeMillis()
        
        // L1 Cache
        putMemoryEntry(key, MemoryEntry(value, now))

        if (serializer == null) return

        val serializedValue = try {
            json.encodeToString(serializer, value)
        } catch (e: Exception) {
            Logger.e("DiskCacheImpl", "Failed to serialize value for key $key", e)
            return
        }

        // Write to File System synchronously
        val file = getFilePath(key)
        try {
            fileSystem.createDirectories(namespaceDir)
            fileSystem.sink(file).buffer().use { sink ->
                sink.writeUtf8(serializedValue)
            }
        } catch (e: Exception) {
            Logger.e("DiskCacheImpl", "Failed to write value to file system for key $key", e)
            return
        }

        // Update DB Metadata
        try {
            if (writeIndex == null) {
                queries.upsert(namespace, key, now, now)
            } else {
                queries.transaction {
                    queries.upsert(namespace, key, now, now)
                    writeIndex()
                }
            }
            // Trigger LRU asynchronously
            maintainLRU()
        } catch (e: Exception) {
            Logger.e("DiskCacheImpl", "Failed to update DB metadata for namespace=$namespace key=$key", e)
            // Cleanup file if DB failed
            try {
                fileSystem.delete(file)
            } catch (cleanupError: Exception) {
                Logger.w("DiskCacheImpl", "Failed to cleanup cache file after DB failure namespace=$namespace key=$key", cleanupError)
            }
        }
    }

    override fun get(key: String): T? {
        val now = getTimeMillis()
        
        // Try L1 Memory Cache
        val memEntry = memoryCache.value[key]
        if (memEntry != null) {
            if (expirationMs != null && now - memEntry.createdAt > expirationMs) {
                remove(key) // clear from both mem and disk
                return null
            }
            // Update LRU position
            putMemoryEntry(key, memEntry)
            return memEntry.value
        }

        if (serializer == null) return null

        // 2. Try L2 Disk Cache
        val entry = try {
            queries.get(namespace, key).executeAsOneOrNull()
        } catch (error: Exception) {
            Logger.w("DiskCacheImpl", "Failed to read DB metadata namespace=$namespace key=$key", error)
            null
        } ?: return null

        // Check Expiration
        if (expirationMs != null && now - entry.createdAt > expirationMs) {
            remove(key)
            return null
        }

        // Update Access Time async
        scope.launch {
            try {
                queries.updateAccessTime(
                    lastAccessedAt = now,
                    namespace = namespace,
                    cacheKey = key
                )
            } catch (error: Exception) {
                Logger.w("DiskCacheImpl", "Failed to update access time namespace=$namespace key=$key", error)
            }
        }

        val file = getFilePath(key)
        val jsonString = try {
            if (fileSystem.exists(file)) {
                fileSystem.source(file).buffer().use { source ->
                    source.readUtf8()
                }
            } else null
        } catch (e: Exception) {
            Logger.w("DiskCacheImpl", "Failed to read cache file namespace=$namespace key=$key", e)
            null
        }

        if (jsonString == null) {
            remove(key) // File missing, clean up DB
            return null
        }

        return try {
            val decoded = json.decodeFromString(serializer, jsonString)
            // Populate L1 cache
            putMemoryEntry(key, MemoryEntry(decoded, entry.createdAt))
            decoded
        } catch (e: Exception) {
            Logger.w("DiskCacheImpl", "Failed to decode cache value namespace=$namespace key=$key", e)
            remove(key)
            null
        }
    }

    override fun remove(key: String) {
        removeMemoryEntry(key)
        if (serializer == null) return
        try {
            if (removeIndex == null) queries.delete(namespace, key)
            else queries.transaction {
                queries.delete(namespace, key)
                removeIndex.invoke(key)
            }
            fileSystem.delete(getFilePath(key))
        } catch (e: Exception) {
            Logger.w("DiskCacheImpl", "Failed to remove cache value namespace=$namespace key=$key", e)
        }
    }

    override fun removeByPrefix(prefix: String) {
        removeMemoryEntriesByPrefix(prefix)
        
        if (serializer == null) return
        try {
            // SQLite GLOB is case-sensitive like startsWith; quote its three wildcard characters.
            val pattern = prefix.replace("[", "[[]").replace("*", "[*]").replace("?", "[?]") + "*"
            val matchingKeys = queries.getKeysByPrefix(namespace, pattern).executeAsList()
            queries.transaction {
                queries.deleteByPrefix(namespace, pattern)
                if (removeIndex != null) matchingKeys.forEach(removeIndex)
            }
            matchingKeys.forEach { key ->
                try {
                    fileSystem.delete(getFilePath(key))
                } catch (error: Exception) {
                    Logger.w("DiskCacheImpl", "Failed to delete cache file by prefix namespace=$namespace key=$key", error)
                }
            }
        } catch (e: Exception) {
            Logger.w("DiskCacheImpl", "Failed to remove cache values by prefix namespace=$namespace prefix=$prefix", e)
        }
    }

    override fun clear() {
        clearMemory()
        if (serializer == null) return
        try {
            if (removeIndex == null) queries.clearNamespace(namespace)
            else queries.transaction {
                queries.getKeysByPrefix(namespace, "*").executeAsList().forEach(removeIndex)
                queries.clearNamespace(namespace)
            }
            if (fileSystem.exists(namespaceDir)) {
                fileSystem.deleteRecursively(namespaceDir)
                fileSystem.createDirectories(namespaceDir)
            }
        } catch (e: Exception) {
            Logger.e("DiskCacheImpl", "Failed to clear cache namespace=$namespace", e)
        }
    }

    private fun maintainLRU() {
        if (serializer == null) return
        scope.launch {
            if (!lruMutex.tryLock()) return@launch
            try {
                val targets = queries.getLRUTargets(namespace, maxSize.toLong()).executeAsList()
                if (targets.isNotEmpty()) {
                    // Start deleting excess entries from DB and file system
                    targets.forEach { targetKey ->
                        remove(targetKey)
                    }
                }
            } catch (e: Exception) {
                Logger.w("DiskCacheImpl", "Failed to maintain LRU namespace=$namespace", e)
            } finally {
                lruMutex.unlock()
            }
        }
    }
}
