package me.thenano.yamibo.yamibo_app.repository.download

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.hasHttpScheme
import me.thenano.yamibo.yamibo_app.repository.thread.lastEditedTime
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.Database
import io.github.littlesurvival.dto.page.ThreadPage
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrls
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import no.synth.kmpzip.crypto.Crypto
import no.synth.kmpzip.okio.ZipOutputStream
import no.synth.kmpzip.okio.asSource
import no.synth.kmpzip.zip.ZipConstants
import no.synth.kmpzip.zip.ZipEntry
import no.synth.kmpzip.zip.ZipFile
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.SYSTEM
import okio.Source
import okio.blackholeSink
import okio.buffer
import okio.use
import kotlin.uuid.Uuid

internal val DownloadTaskKey.pageKey: ThreadPageDownloadKey get() = when (this) {
    is ThreadPageDownloadKey -> this
    is TagMangaChapterDownloadKey -> ThreadPageDownloadKey(tid, 1, authorId)
    is RssMangaChapterDownloadKey -> ThreadPageDownloadKey(tid, 1, authorId)
}

internal val DownloadManifest.savedAt: Long get() = when (this) {
    is ThreadPageDownloadManifest -> downloadedAt
    is TagMangaChapterManifest -> downloadedAt
    is RssMangaChapterManifest -> downloadedAt
}

internal fun DownloadManifest.sharedCopy(images: List<DownloadedImage>, owner: Int, generation: String): DownloadManifest = when (this) {
    is ThreadPageDownloadManifest -> copy(images = images, owner = owner, archiveId = generation, shared = true)
    is TagMangaChapterManifest -> copy(images = images, owner = owner, archiveId = generation, shared = true)
    is RssMangaChapterManifest -> copy(images = images, owner = owner, archiveId = generation, shared = true)
}

@Serializable
private data class Floor(val pid: Int, val floor: Int, val pinned: Boolean, val number: Int? = null)

// Keep the stored header intact when a library mixes old and current downloads.
@Serializable
private data class Claim(val item: DownloadManifest, val header: JsonObject?, val floors: List<Floor>, val localOnly: Boolean = false)

private fun LibraryMembership.transferable(): Set<DownloadTaskKey> {
    // Claims in a thread share post batches. Do not expose a partially local thread.
    val excluded = localOnly.mapTo(mutableSetOf()) { it.pageKey.tid }
    return members.filterNotTo(mutableSetOf()) { it.pageKey.tid in excluded }
}

@Serializable
private data class ThreadFile(
    val version: Int = 1,
    val claims: List<Claim> = emptyList(),
    val hashes: Map<Int, String> = emptyMap(),
    val generation: String? = null,
    val batches: Map<Int, String> = emptyMap(),
    val edits: Map<Int, Long> = emptyMap(),
    val observations: Map<Int, Long> = emptyMap(),
)

private fun ByteArray.digest() = toByteString().sha256().hex()

/** Portable thread manifests are authoritative. SQL contains only rebuildable lookups. */
internal class OfflineLibrary(
    val legacy: DownloadStorageProvider,
    private val database: Database,
    private val cache: Path,
    private val json: Json,
    private val account: () -> Int,
    private val indexOwner: (Int) -> Long = { it.toLong() },
    private val accessRevision: () -> Long = { 0L },
) : DownloadStorageProvider by legacy {
    private val files get() = legacy.offlineFiles
    private val index get() = database.readerDownloadQueries
    private val writer = Mutex()
    private val digestPattern = Regex("[0-9a-f]{64}")
    private val generationPattern = Regex("[0-9a-f-]{36}")
    private class Session(val storage: String, val owner: Int, val signer: DownloadLibraryManifest, members: Set<DownloadTaskKey>,
                          val slot: String, var pending: ByteArray?, oldThreads: () -> MutableSet<Int>, val revision: Long,
                          val invalid: Boolean, var localOnly: Set<DownloadTaskKey>) {
        var members = members
        var grouped = members.groupBy { it.pageKey.tid }.mapValues { it.value.toSet() }
        val tids get() = grouped.keys
        val old by lazy(LazyThreadSafetyMode.NONE, oldThreads)
        val oldKeys = mutableMapOf<Int, Set<DownloadTaskKey>>()
        var collected = false
        var unknownLegacy = false
        fun requireValid() = apply { check(!invalid) { "無法驗證書庫，請檢查 library.json 與儲存資料夾" } }
    }
    private var opened: Session? = null

    suspend fun invalidate() = writer.withLock { opened = null }

    private fun OfflineFiles.text(storage: String, path: String) =
        open(storage, path)?.buffer()?.use { it.readUtf8() }

    private fun OfflineFiles.publish(storage: String, path: String, text: String) {
        val data = text.encodeToByteArray()
        install(storage, path, data.digest()) { Buffer().write(data) }
    }

    // All session and path access is serialized by writer.
    private fun session(storage: String, owner: Int): Session {
        check(account() == owner)
        val revision = accessRevision()
        opened?.takeIf { it.storage == storage && it.owner == owner && it.revision == revision }?.let { return it }
        opened = null
        files.resetHandles()
        val keys = legacy.libraryKeys
        val slot = "catalog-" + "${indexOwner(owner)}/$storage".encodeUtf8().sha256().hex()
        val prior = keys.read(slot)
        val raw = prior ?: keys.generate()
        val signer = DownloadLibraryManifest(owner, raw)
        val path = "${signer.id}/library.json"
        val members = if (prior != null) try {
            signer.verify(checkNotNull(files.text(storage, path)))
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        } else LibraryMembership(emptySet(), emptySet())
        val old = { files.names(storage, "$owner/threads").mapNotNullTo(mutableSetOf()) { it.toIntOrNull() } }
        return Session(storage, owner, signer, members?.members.orEmpty(), slot, raw.takeIf { prior == null }, old, revision,
            members == null, members?.localOnly.orEmpty()).also { opened = it }
    }

    private fun publish(s: Session, members: Set<DownloadTaskKey>, local: Set<DownloadTaskKey> = s.localOnly) {
        s.requireValid()
        check(account() == s.owner && accessRevision() == s.revision)
        if (members == s.members && local == s.localOnly && s.pending == null) return
        files.publish(s.storage, "${s.signer.id}/library.json", s.signer.encode(members, local))
        s.pending?.let { legacy.libraryKeys.write(s.slot, it) }
        s.pending = null
        s.members = members
        s.localOnly = local
        s.grouped = members.groupBy { it.pageKey.tid }.mapValues { it.value.toSet() }
    }

    private fun root(owner: Int) = checkNotNull(opened).also { check(it.owner == owner && it.revision == accessRevision()) }.signer.id
    private fun dir(owner: Int, tid: Int) = "${root(owner)}/threads/$tid"
    private fun imagePath(digest: String): String {
        require(digestPattern.matches(digest))
        return "images/${digest.take(2)}/$digest"
    }
    private fun blob(owner: Int, digest: String) = "${root(owner)}/${imagePath(digest)}"

    private fun ThreadFile.owned(owner: Int?, version: Int) = copy(version = version, claims = claims.map {
        it.copy(item = when (val m = it.item) {
            is ThreadPageDownloadManifest -> m.copy(owner = owner)
            is TagMangaChapterManifest -> m.copy(owner = owner)
            is RssMangaChapterManifest -> m.copy(owner = owner)
        })
    })

    private fun legacyState(storage: String, owner: Int, tid: Int): ThreadFile {
        val s = session(storage, owner)
        if (tid !in s.old) return ThreadFile()
        val bytes = files.text(storage, "$owner/threads/$tid/manifest.json")
        val parsed = bytes?.let { json.decodeFromString<ThreadFile>(it) }
        val result = parsed?.takeIf { state ->
            state.version == 1 && state.claims.all { it.item.shared && it.item.owner == owner && it.item.key.pageKey.tid == tid }
        } ?: ThreadFile()
        if (parsed != null && parsed !== result) s.unknownLegacy = true
        s.oldKeys[tid] = result.claims.mapTo(mutableSetOf()) { it.item.key }
        if (result.claims.isEmpty()) s.old.remove(tid)
        return result
    }

    private fun portable(source: OfflineFiles, storage: String, prefix: String, tid: Int, members: Set<DownloadTaskKey>): ThreadFile {
        fun read(name: String) = source.text(storage, "${prefix}threads/$tid/$name")?.let { json.decodeFromString<ThreadFile>(it) }
        fun ThreadFile.matches() = claims.size == members.size && claims.mapTo(mutableSetOf()) { it.item.key } == members
        val primary = read("manifest.json")
        // A crash between the thread write and catalog publication leaves the previous descriptor live.
        val state = primary?.takeIf { it.matches() } ?: read("rollback.json")?.takeIf { it.matches() }
            ?: checkNotNull(primary) { "書庫缺少主題 $tid" }
        require(state.version == 2)
        val claims = state.claims.filter { it.item.key in members && it.item.key.pageKey.tid == tid }
        require(claims.all { it.item.shared && it.item.owner == null && it.item.archiveId != null &&
            it.item.images.all { img -> img.digest?.matches(digestPattern) == true } })
        return state.copy(claims = claims)
    }

    private fun state(storage: String, owner: Int, tid: Int): ThreadFile {
        val s = session(storage, owner)
        if (tid !in s.tids) return legacyState(storage, owner, tid)
        val thread = portable(files, storage, "${s.signer.id}/", tid, s.grouped.getValue(tid)).owned(owner, 2)
        return if (s.localOnly.isEmpty()) thread else thread.copy(claims = thread.claims.map {
            if (it.item.key in s.localOnly) it.copy(localOnly = true) else it
        })
    }

    private fun oldTids(storage: String, owner: Int) = session(storage, owner).old.toList()
    private fun all(storage: String, owner: Int) = (session(storage, owner).requireValid().tids + oldTids(storage, owner))
        .flatMap { state(storage, owner, it).claims }

    suspend fun authorizedKeys(storage: String, owner: Int): Set<DownloadTaskKey> = writer.withLock {
        val s = session(storage, owner).requireValid()
        s.members + oldTids(storage, owner).filterNot { it in s.tids }.flatMap { legacyState(storage, owner, it).claims.map { c -> c.item.key } }
    }

    suspend fun libraryId(storage: String, owner: Int): String = writer.withLock { session(storage, owner).requireValid().signer.id }

    private fun copyThread(source: OfflineFiles, from: String, prefix: String, target: OfflineFiles, to: String,
                           dest: String, tid: Int, state: ThreadFile, copied: MutableSet<String>, staged: MutableList<String>? = null) {
        fun Source.checksum(): String {
            val hash = HashingSink.sha256(blackholeSink())
            hash.buffer().use { sink -> this.use(sink::writeAll) }
            return hash.hash.hex()
        }
        fun transfer(path: String, digest: String? = null) {
            if (!copied.add(path)) return
            fun input() = checkNotNull(source.open(from, prefix + path)) { "書庫缺少檔案 $path" }
            val existing = if (digest == null) null else target.open(to, dest + path)?.checksum()
            if (digest != null && existing == digest) return
            if (existing == null) staged?.add(dest + path)
            target.install(to, dest + path, digest ?: input().checksum(), ::input)
        }
        val locations = state.locations()
        require(state.claims.all { it.header == null || it.header["thread"]?.jsonObject?.get("tid")?.jsonPrimitive?.intOrNull == tid } &&
            state.claims.flatMap { it.floors }.mapTo(mutableSetOf()) { it.pid } == state.hashes.keys &&
            locations.keys == state.hashes.keys) { "主題 $tid 的樓層清單不符" }
        for ((generation, pids) in locations.keys.groupBy(locations::getValue)) {
            require(generation.matches(generationPattern))
            val path = "threads/$tid/posts-$generation.zip"
            transfer(path)
            val src = checkNotNull(target.seek(to, dest + path)) { "書庫缺少檔案 $path" }
            val zip = try { ZipFile(src) } catch (e: Throwable) { src.close(); throw e }
            try {
                for (pid in pids) {
                    check(zip.getInputStream("$pid.json").asSource().checksum() == state.hashes[pid]) {
                        "主題 $tid 的樓層 $pid 校驗失敗"
                    }
                }
            } finally { zip.close() }
        }
        for (digest in state.digests()) transfer(imagePath(digest), digest)
        staged?.add("${dest}threads/$tid/manifest.json")
        target.publish(to, "${dest}threads/$tid/manifest.json", json.encodeToString(state.owned(null, 2)))
    }

    private fun promote(storage: String, owner: Int, tids: List<Int>) {
        val s = session(storage, owner).requireValid()
        val added = mutableSetOf<DownloadTaskKey>()
        val promoted = mutableMapOf<Int, ThreadFile>()
        val copied = mutableSetOf<String>()
        for (tid in tids) {
            val old = legacyState(storage, owner, tid)
            if (old.claims.isEmpty()) continue
            // Finish cleanup if the process stopped after publishing the signed membership.
            if (tid in s.tids) {
                require(old.claims.all { it.item.key in s.members }) { "舊主題與書庫衝突" }
                promoted[tid] = old
                continue
            }
            copyThread(files, storage, "$owner/", files, storage, "${s.signer.id}/", tid, old, copied)
            added.addAll(old.claims.map { it.item.key })
            promoted[tid] = old
        }
        if (added.isNotEmpty()) publish(s, s.members + added)
        for ((tid, old) in promoted) {
            val path = "$owner/threads/$tid/manifest.json"
            files.remove(storage, path)
            check(files.open(storage, path)?.use { true } != true)
            s.old.remove(tid)
            old.locations().values.toSet().filter(generationPattern::matches).forEach {
                files.remove(storage, "$owner/threads/$tid/posts-$it.zip")
            }
        }
        if (promoted.isNotEmpty()) collectLegacyImages(s)
    }

    // Empty thread directories can survive removal on SAF. Check each old descriptor at most
    // once in the session and leave shared blobs in place until the last legacy claim is gone.
    private fun collectLegacyImages(s: Session) {
        if (s.collected || s.unknownLegacy) return
        while (s.old.isNotEmpty()) {
            val tid = s.old.first()
            if (tid !in s.oldKeys) legacyState(s.storage, s.owner, tid)
            if (!s.oldKeys[tid].isNullOrEmpty()) return
            s.old.remove(tid)
        }
        if (s.unknownLegacy) return
        val base = "${s.owner}/images"
        for (bucket in files.names(s.storage, base).filter { it.matches(Regex("[0-9a-f]{2}")) }) {
            for (digest in files.names(s.storage, "$base/$bucket")) {
                if (digestPattern.matches(digest) && digest.startsWith(bucket)) files.remove(s.storage, "$base/$bucket/$digest")
            }
        }
        s.collected = true
    }

    suspend fun recoveryCode(storage: String, owner: Int): String = writer.withLock {
        require(owner > 0 && getStorageKey() == storage)
        promote(storage, owner, oldTids(storage, owner))
        val s = session(storage, owner)
        publish(s, s.members)
        s.signer.code()
    }

    suspend fun exportLibrary(storage: String, owner: Int, folder: String): Int = writer.withLock {
        require(owner > 0 && getStorageKey() == storage)
        promote(storage, owner, oldTids(storage, owner))
        val s = session(storage, owner)
        legacy.withTransferFolder(folder, exporting = true) { target ->
            publish(s, s.members)
            val prefix = "${s.signer.id}/"
            require(target.open(folder, prefix + "library.json")?.use { true } != true) { "目標已有書庫，請選擇其他資料夾" }
            val copied = mutableSetOf<String>()
            val members = LibraryMembership(s.members, s.localOnly).transferable()
            for (tid in members.map { it.pageKey.tid }.distinct()) {
                val thread = state(storage, owner, tid)
                require(thread.claims.map { it.item.key }.toSet() == s.grouped[tid] && thread.claims.size == s.grouped.getValue(tid).size) { "主題 $tid 的下載清單不符" }
                require(thread.claims.none { it.localOnly })
                copyThread(files, storage, prefix, target, folder, prefix, tid, thread, copied)
            }
            check(account() == owner && accessRevision() == s.revision && getStorageKey() == storage)
            target.publish(folder, prefix + "library.json", s.signer.encode(members))
            members.size
        }
    }

    suspend fun importLibrary(storage: String, owner: Int, folder: String, code: String): Int = writer.withLock {
        require(owner > 0 && getStorageKey() == storage)
        val signer = DownloadLibraryManifest.recover(owner, code)
        legacy.withTransferFolder(folder, exporting = false) { source ->
            val direct = source.text(folder, "library.json")
            val prefix = if (direct != null) "" else "${signer.id}/"
            val members = signer.verify(direct ?: checkNotNull(source.text(folder, prefix + "library.json")) { "找不到符合復原碼的書庫" }).transferable()
            val s = session(storage, owner).requireValid()
            val existing = (legacy.listManifests() + legacy.listTagMangaManifests() + legacy.listRssMangaManifests())
                .filter { it.owner == null || it.owner == owner }.mapTo(mutableSetOf()) { it.key.pageKey.tid }
            val grouped = members.groupBy { it.pageKey.tid }
            for (tid in grouped.keys) {
                require(tid !in s.tids && tid !in existing && legacyState(storage, owner, tid).claims.isEmpty()) { "已下載主題 $tid，無法覆寫" }
            }
            // Persist the empty destination on first import so a process restart reuses its root.
            if (members.isNotEmpty()) publish(s, s.members)
            val staged = mutableListOf<String>()
            val copied = mutableSetOf<String>()
            try {
                for ((tid, group) in grouped) {
                    check(account() == owner && accessRevision() == s.revision && getStorageKey() == storage)
                    val keys = group.toSet()
                    val state = portable(source, folder, prefix, tid, keys)
                    require(state.claims.map { it.item.key }.toSet() == keys && state.claims.size == keys.size)
                    require(state.claims.none { it.localOnly })
                    copyThread(source, folder, prefix, files, storage, "${s.signer.id}/", tid, state, copied, staged)
                    index.markLibraryDirty(storage, indexOwner(owner), tid.toLong())
                }
                check(account() == owner && accessRevision() == s.revision && getStorageKey() == storage)
            } catch (failure: Throwable) {
                for (path in staged.asReversed()) {
                    try { files.remove(storage, path) }
                    catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
                }
                throw failure
            }
            // If the provider fails after replacing the catalog, keep its payloads for recovery.
            if (members.isNotEmpty()) publish(s, s.members + members)
            members.size
        }
    }

    suspend fun inventory(storage: String, owner: Int): List<DownloadManifest> =
        writer.withLock { all(storage, owner).map { it.item } }

    private fun indexUses(storage: String, owner: Int, tid: Int, digests: Set<String>) {
        index.clearThreadUses(storage, indexOwner(owner), tid.toLong())
        digests.forEach { index.putThreadUse(storage, indexOwner(owner), tid.toLong(), it) }
    }

    private fun ThreadFile.digests() = claims.flatMapTo(mutableSetOf()) { it.item.images.mapNotNull(DownloadedImage::digest) }

    private fun retireImages(storage: String, owner: Int, candidates: Set<String>) {
        if (candidates.isEmpty() || !index.inventoryReady(storage, indexOwner(owner)).executeAsOne() ||
            index.dirtyLibraryThreads(storage, indexOwner(owner)).executeAsList().isNotEmpty()) return
        for (digest in candidates) {
            if (!index.hasImageUse(storage, indexOwner(owner), digest).executeAsOne()) {
                files.remove(storage, blob(owner, digest))
                index.removeDigestAliases(storage, indexOwner(owner), digest)
            }
        }
    }

    private fun imageFile(storage: String, owner: Int, digest: String) = files.open(storage, blob(owner, digest))
    suspend fun openImage(storage: String, owner: Int, key: DownloadTaskKey, digest: String): Source? = writer.withLock {
        val s = session(storage, owner)
        if (key in s.members) return@withLock imageFile(storage, owner, digest)
        val tid = key.pageKey.tid
        if (tid in s.tids || tid !in s.old) return@withLock null
        if (tid !in s.oldKeys) legacyState(storage, owner, tid)
        if (key in s.oldKeys[tid].orEmpty()) files.open(storage, "$owner/${imagePath(digest)}") else null
    }
    suspend fun storeImage(storage: String, owner: Int, url: String, bytes: ByteArray, repair: Boolean = false, verifyExisting: Boolean = false): DownloadedImage {
        val digest = bytes.digest()
        writer.withLock {
            check(owner == account() && storage == getStorageKey())
            val s = session(storage, owner)
            publish(s, s.members)
            val path = blob(owner, digest)
            val exists = files.open(storage, path)?.use { input ->
                if (verifyExisting) runCatching { input.verifyDigest(digest) }.isSuccess else true
            } ?: false
            if (!exists || repair) files.install(storage, path, digest) { Buffer().write(bytes) }
        }
        return DownloadedImage(url, url.encodeUtf8().sha256().hex(), bytes.size.toLong(), digest = digest)
    }

    suspend fun knownImage(storage: String, owner: Int, url: String): DownloadedImage? = writer.withLock {
        session(storage, owner).requireValid()
        val hit = index.imageAlias(storage, indexOwner(owner), url).executeAsOneOrNull() ?: return@withLock null
        if (imageFile(storage, owner, hit.digest)?.use { true } != true) return@withLock null
        DownloadedImage(url, url.encodeUtf8().sha256().hex(), hit.bytes, digest = hit.digest)
    }

    private fun claim(state: ThreadFile, key: DownloadTaskKey) = state.claims.firstOrNull { it.item.key == key }

    private fun ThreadFile.locations() = batches.ifEmpty { hashes.mapValues { checkNotNull(generation) } }

    private fun bodyPath(owner: Int, tid: Int, generation: String): String {
        require(generationPattern.matches(generation))
        val s = checkNotNull(opened)
        val folder = if (tid !in s.tids && tid in s.old) "$owner/threads/$tid" else dir(owner, tid)
        return "$folder/posts-$generation.zip"
    }

    private inline fun <T> withPosts(storage: String, owner: Int, tid: Int, generation: String?, block: (ZipFile?) -> T): T {
        if (generation == null) return block(null)
        val src = checkNotNull(files.seek(storage, bodyPath(owner, tid, generation)))
        val zip = try { ZipFile(src) } catch (e: Throwable) { src.close(); throw e }
        return try { block(zip) } finally { zip.close() }
    }
    private fun ZipFile.bytes(pid: Int) = getInputStream("$pid.json").asSource().buffer().use { it.readByteArray() }

    private fun page(storage: String, owner: Int, state: ThreadFile, claim: Claim): ThreadPage? {
        val header = claim.header ?: return null
        val posts = mutableMapOf<Int, JsonObject>()
        val singleBatch = state.generation.takeIf { state.batches.isEmpty() }
        for ((batch, floors) in claim.floors.groupBy { singleBatch ?: state.batches.getValue(it.pid) }) {
            withPosts(storage, owner, claim.item.key.pageKey.tid, batch) { zip ->
                for (floor in floors.distinctBy { it.pid }) {
                    val post = json.parseToJsonElement(checkNotNull(zip).bytes(floor.pid).decodeToString()).jsonObject
                    require(post["pid"]?.jsonPrimitive?.intOrNull == floor.pid)
                    posts[floor.pid] = post
                }
            }
        }
        return json.decodeDownloadedPage(claim.item.key.pageKey, header, claim.floors.map { floor ->
            posts.getValue(floor.pid).atFloor(floor.floor, floor.number ?: floor.floor, floor.pinned)
        })
    }

    private suspend fun current(key: DownloadTaskKey): DownloadManifest? {
        val storage = getStorageKey() ?: return null
        return writer.withLock { claim(state(storage, account(), key.pageKey.tid), key)?.item }
    }

    override suspend fun readManifest(key: ThreadPageDownloadKey) =
        current(key) as? ThreadPageDownloadManifest ?: legacy.readManifest(key)
    override suspend fun readTagMangaManifest(key: TagMangaChapterDownloadKey) =
        current(key) as? TagMangaChapterManifest ?: legacy.readTagMangaManifest(key)
    override suspend fun readRssMangaManifest(key: RssMangaChapterDownloadKey) =
        current(key) as? RssMangaChapterManifest ?: legacy.readRssMangaManifest(key)
    override suspend fun readThreadPage(key: DownloadTaskKey): ByteArray? {
        val storage = getStorageKey() ?: return null
        return writer.withLock {
            val owner = account()
            val state = state(storage, owner, key.pageKey.tid)
            val saved = claim(state, key) ?: return@withLock legacy.readThreadPage(key)
            page(storage, owner, state, saved)?.let { json.encodeToString(it).encodeToByteArray() }
        }
    }

    suspend fun covered(key: ThreadPageDownloadKey): Pair<ThreadPage, DownloadManifest>? {
        val storage = getStorageKey() ?: return null
        return writer.withLock {
            val owner = account()
            val state = state(storage, owner, key.tid)
            val saved = state.claims.filter { it.header != null && it.item.key.pageKey == key }
                .maxWithOrNull(compareBy<Claim> { it.item.missingImageCount == 0 }.thenBy { it.item.savedAt }) ?: return@withLock null
            checkNotNull(page(storage, owner, state, saved)) to saved.item
        }
    }
    suspend fun imageInThread(storage: String, ref: ArchivedImage): Pair<DownloadManifest, DownloadedImage>? = writer.withLock {
        val owner = account()
        if (ref.owner != null && ref.owner != owner) return@withLock null
        state(storage, owner, ref.key.pageKey.tid).claims.firstNotNullOfOrNull { claim ->
            claim.item.images.firstOrNull { it.sourceUrl.encodeUtf8().sha256().hex() == ref.sourceId }?.let { claim.item to it }
        }
    }

    suspend fun pageForPost(storage: String, owner: Int, tid: Int, author: Int?, pid: Int): Int? = writer.withLock {
        state(storage, owner, tid).claims.firstOrNull { claim ->
            claim.item.key.pageKey.authorId == author && claim.floors.any { it.pid == pid }
        }?.item?.key?.pageKey?.page
    }

    override suspend fun readPageRecord(key: ThreadPageDownloadKey): Pair<ByteArray, ThreadPageDownloadManifest?>? {
        val saved = current(key) as? ThreadPageDownloadManifest ?: return legacy.readPageRecord(key)
        return readThreadPage(key)?.let { it to saved }
    }

    private suspend inline fun <reified T : DownloadManifest> list(old: List<T>): List<T> {
        val storage = getStorageKey() ?: return old
        return writer.withLock {
            (all(storage, account()).mapNotNull { it.item as? T } + old).distinctBy { it.owner to it.key }
        }
    }
    override suspend fun listManifests() = list(legacy.listManifests())
    override suspend fun listTagMangaManifests() = list(legacy.listTagMangaManifests())
    override suspend fun listRssMangaManifests() = list(legacy.listRssMangaManifests())

    // Pages added to a long thread get a new batch. Editing/removing a PID rewrites only its old batch.
    private fun stagePosts(storage: String, owner: Int, tid: Int, old: ThreadFile, next: ThreadFile,
                           changed: Map<Int, ByteArray>): ThreadFile {
        if (old.hashes == next.hashes) return next.copy(generation = old.generation, batches = old.batches)
        val locations = old.locations()
        val affected = (changed.keys + (old.hashes.keys - next.hashes.keys)).mapNotNullTo(mutableSetOf(), locations::get)
        val batches = mutableMapOf<Int, String>()
        for ((previous, pids) in next.hashes.keys.groupBy(locations::get)) {
            val batch = if (previous != null && previous !in affected) previous else {
                val id = Uuid.random().toString()
                writeBatch(storage, owner, tid, previous, id, pids.associateWith(next.hashes::getValue), changed)
                id
            }
            pids.forEach { batches[it] = batch }
        }
        val generation = batches.values.firstOrNull()
        return next.copy(generation = generation, batches = if (batches.values.all { it == generation }) emptyMap() else batches)
    }

    private fun retireBatches(storage: String, owner: Int, tid: Int, old: ThreadFile, next: ThreadFile) {
        for (batch in old.locations().values.toSet() - next.locations().values.toSet()) {
            files.remove(storage, bodyPath(owner, tid, batch))
        }
    }

    private fun writeBatch(storage: String, owner: Int, tid: Int, previousId: String?, id: String,
                           hashes: Map<Int, String>, changed: Map<Int, ByteArray>) {
        val fs = FileSystem.SYSTEM
        fs.createDirectories(cache)
        val tmp = cache / "posts-$id.tmp"
        try {
            withPosts(storage, owner, tid, previousId) { previous ->
                val zip = ZipOutputStream(fs.sink(tmp).buffer())
                try {
                    for ((pid, hash) in hashes) {
                        val data = changed[pid] ?: checkNotNull(previous).bytes(pid)
                        check(data.digest() == hash)
                        zip.putNextEntry(ZipEntry("$pid.json").apply {
                            method = ZipConstants.STORED
                            size = data.size.toLong()
                            crc = Crypto.crc32(data)
                        })
                        zip.write(data)
                        zip.closeEntry()
                    }
                } finally { zip.close() }
            }
            val hash = HashingSink.sha256(blackholeSink())
            hash.buffer().use { sink -> fs.source(tmp).use(sink::writeAll) }
            files.install(storage, bodyPath(owner, tid, id), hash.hash.hex()) { fs.source(tmp) }
        } finally { fs.delete(tmp) }
    }

    private fun writeState(storage: String, owner: Int, tid: Int, old: ThreadFile, next: ThreadFile) {
        check(account() == owner)
        val s = session(storage, owner).requireValid()
        val previous = s.grouped[tid].orEmpty()
        val updated = next.claims.mapTo(mutableSetOf()) { it.item.key }
        val rollback = previous.isNotEmpty() && previous != updated
        val folder = dir(owner, tid)
        if (rollback) files.publish(storage, "$folder/rollback.json", json.encodeToString(old.owned(null, 2)))
        files.publish(storage, "$folder/manifest.json", json.encodeToString(next.owned(null, 2)))
        val local = next.claims.filter { it.localOnly }.map { it.item.key }
        if (previous != updated || local.any { it !in s.localOnly }) publish(s, s.members - previous + updated, s.localOnly - previous + local)
        if (rollback) files.remove(storage, "$folder/rollback.json")
    }

    private fun indexClaim(storage: String, owner: Int, claim: Claim) {
        val manifest = claim.item
        val key = manifest.key
        val page = key.pageKey
        val encoded = json.encodeToString<DownloadTaskKey>(key)
        val generation = checkNotNull(manifest.archiveId)
        val indexId = "${indexOwner(owner)}/${key.stableId}"
        index.clearFloors(storage, indexId)
        index.clearPage(storage, indexId)
        index.clearImages(storage, indexId)
        if (claim.header != null) {
            index.putPage(storage, indexId, indexOwner(owner), page.tid.toLong(), page.authorId?.toLong() ?: 0L,
                page.page.toLong(), encoded, generation)
            claim.floors.forEach { index.putFloor(storage, indexId, it.pid.toLong()) }
        }
        for (image in manifest.images) {
            index.putAlias(storage, indexOwner(owner), image.sourceUrl, checkNotNull(image.digest), image.bytes)
        }
    }

    /** Call after the image payloads have been installed and validated. */
    suspend fun save(storage: String, item: DownloadManifest, source: ThreadPage?, migrating: Boolean = false, observedAt: Long = currentTimeMillis(), localOnly: Boolean = false): List<DownloadManifest> {
        val owner = checkNotNull(item.owner)
        val key = item.key
        val tid = key.pageKey.tid
        check(item.shared && item.images.all { it.digest?.matches(digestPattern) == true })
        return writer.withLock {
            check(owner == account() && getStorageKey() == storage)
            promote(storage, owner, listOf(tid))
            val old = state(storage, owner, tid)
            val incoming = source?.posts.orEmpty()
            require(source == null || source.thread.tid.value == tid)
            val changed = mutableMapOf<Int, ByteArray>()
            val hashes = old.hashes.toMutableMap()
            val edits = old.edits.toMutableMap()
            val observations = old.observations.toMutableMap()
            for (post in incoming) {
                val bytes = json.encodeToString(post.copy(floor = 0, isPinned = false, number = 0)).encodeToByteArray()
                val hash = bytes.digest()
                val id = post.pid.value
                val before = hashes.put(id, hash)
                val lastEdit = post.lastEditedTime()?.epoch ?: 0L
                if (before != null && before != hash) {
                    check(lastEdit >= (edits[id] ?: 0L) && (lastEdit > (edits[id] ?: 0L) ||
                        observedAt >= (observations[id] ?: 0L))) { "較新的樓層內容已儲存" }
                }
                if (lastEdit > (edits[id] ?: 0L)) edits[id] = lastEdit
                observations[id] = maxOf(observedAt, observations[id] ?: 0L)
                if (hash != before) {
                    check(!migrating || before == null) { "同一樓層的舊下載版本不同，已保留原檔" }
                    changed[post.pid.value] = bytes
                }
            }
            val incomingClaim = Claim(item, source?.let { json.storedHeader(it) }, incoming.map { Floor(it.pid.value, it.floor, it.isPinned, it.number) },
                localOnly || old.claims.any { it.item.key == key && it.localOnly })
            val available = (old.claims.flatMap { it.item.images } + item.images).associateBy { it.sourceUrl }
            val byPid = incoming.associateBy { it.pid.value }
            val claims = old.claims.filterNot { it.item.key == key }.map { other ->
                if (source == null || other.header == null) return@map other
                val samePage = other.item.key.pageKey == key.pageKey
                if (!samePage && other.floors.none { it.pid in changed }) return@map other
                val snapshot = if (samePage) source else {
                    val previous = checkNotNull(page(storage, owner, old, other))
                    previous.copy(posts = previous.posts.map { p -> byPid[p.pid.value]?.copy(floor = p.floor, isPinned = p.isPinned, number = p.number) ?: p })
                }
                val order = when (val otherKey = other.item.key) {
                    is ThreadPageDownloadKey -> snapshot.threadImageUrls().toList()
                    else -> snapshot.readerImageUrls(otherKey.pageKey.authorId?.let(::UserId)).toList()
                }
                val urls = order.distinct().filter(String::hasHttpScheme)
                val assets = urls.mapNotNull(available::get)
                val missing = urls.size - assets.size
                check(missing == 0 || other.item.missingImageCount > 0) { "更新缺少圖片，已保留完整下載" }
                val explicitOrder = order.takeUnless { it == assets.map(DownloadedImage::sourceUrl) }.orEmpty()
                val updated = when (val m = other.item) {
                    is ThreadPageDownloadManifest -> m.copy(title = snapshot.thread.title, images = assets, missingImageCount = missing)
                    is TagMangaChapterManifest -> m.copy(title = snapshot.thread.title, images = assets, missingImageCount = missing, imageCount = order.size, sourceOrder = explicitOrder)
                    is RssMangaChapterManifest -> m.copy(title = snapshot.thread.title, images = assets, missingImageCount = missing, imageCount = order.size, sourceOrder = explicitOrder)
                }
                Claim(updated, json.storedHeader(snapshot), snapshot.posts.map { Floor(it.pid.value, it.floor, it.isPinned, it.number) }, other.localOnly)
            } + incomingClaim
            val live = claims.flatMapTo(mutableSetOf()) { it.floors.map(Floor::pid) }
            hashes.keys.retainAll(live)
            val draft = ThreadFile(claims = claims, hashes = hashes, edits = edits.filterKeys(live::contains),
                observations = observations.filterKeys(live::contains))
            index.markLibraryDirty(storage, indexOwner(owner), tid.toLong())
            val next = stagePosts(storage, owner, tid, old, draft, changed)
            writeState(storage, owner, tid, old, next)
            val previous = old.claims.associateBy { it.item.key }
            val updated = claims.filter { it.item.key == key || it != previous[it.item.key] }
            index.transaction {
                updated.forEach { indexClaim(storage, owner, it) }
                indexUses(storage, owner, tid, next.digests())
                index.clearLibraryDirty(storage, indexOwner(owner), tid.toLong())
            }
            retireImages(storage, owner, old.digests() - next.digests())
            retireBatches(storage, owner, tid, old, next)
            updated.map { it.item }
        }
    }

    override suspend fun updateThreadPage(key: ThreadPageDownloadKey, manifestBytes: ByteArray, threadPageBytes: ByteArray) {
        val item = json.decodeFromString<ThreadPageDownloadManifest>(manifestBytes.decodeToString())
        if (!item.shared) return legacy.updateThreadPage(key, manifestBytes, threadPageBytes)
        save(checkNotNull(getStorageKey()), item, json.decodeDownloadedPage(key, threadPageBytes))
    }

    override suspend fun groupKeys(storageKey: String, group: DownloadTaskKey): Set<DownloadTaskKey> = writer.withLock {
        legacy.groupKeys(storageKey, group) + all(storageKey, account()).map { it.item.key }.filter { key ->
            when (group) {
                is ThreadPageDownloadKey -> key is ThreadPageDownloadKey && group.tid == key.tid && group.authorId == key.authorId
                is TagMangaChapterDownloadKey -> key is TagMangaChapterDownloadKey && group.tagId == key.tagId
                is RssMangaChapterDownloadKey -> key is RssMangaChapterDownloadKey && group.subscriptionId == key.subscriptionId
            }
        }
    }

    override suspend fun deleteItems(storageKey: String, keys: Set<DownloadTaskKey>, onProgress: (Int) -> Unit): Map<DownloadTaskKey, Throwable> {
        val owner = account()
        writer.withLock { session(storageKey, owner).requireValid() }
        val ownedLegacy = keys.filterTo(mutableSetOf()) { key ->
            val saved = when (key) {
                is ThreadPageDownloadKey -> legacy.readManifest(key) ?: legacy.recoverListing(key.stableId, json)
                is TagMangaChapterDownloadKey -> legacy.readTagMangaManifest(key)
                is RssMangaChapterDownloadKey -> legacy.readRssMangaManifest(key)
            }
            saved != null && (saved.owner == null || saved.owner == owner)
        }
        val errors = if (ownedLegacy.isEmpty()) mutableMapOf() else legacy.deleteItems(storageKey, ownedLegacy) {}.toMutableMap()
        writer.withLock {
            for ((tid, removed) in (keys - errors.keys).groupBy { it.pageKey.tid }) {
                try {
                    val s = session(storageKey, owner).requireValid()
                    if (tid in s.tids && tid in s.old) promote(storageKey, owner, listOf(tid))
                    val old = state(storageKey, owner, tid)
                    val claims = old.claims.filterNot { it.item.key in removed }
                    if (claims.size == old.claims.size) continue
                    val live = claims.flatMapTo(mutableSetOf()) { it.floors.map(Floor::pid) }
                    val hashes = old.hashes.filterKeys(live::contains)
                    index.markLibraryDirty(storageKey, indexOwner(owner), tid.toLong())
                    val draft = old.copy(claims = claims, hashes = hashes, edits = old.edits.filterKeys(live::contains),
                        observations = old.observations.filterKeys(live::contains))
                    val next = stagePosts(storageKey, owner, tid, old, draft, emptyMap())
                    if (old.version == 1) {
                        check(account() == owner)
                        files.publish(storageKey, "$owner/threads/$tid/manifest.json", json.encodeToString(next))
                        s.oldKeys[tid] = claims.mapTo(mutableSetOf()) { it.item.key }
                    } else writeState(storageKey, owner, tid, old, next)
                    index.transaction {
                        indexUses(storageKey, owner, tid, next.digests())
                        index.clearLibraryDirty(storageKey, indexOwner(owner), tid.toLong())
                        for (key in removed) {
                            val indexId = "${indexOwner(owner)}/${key.stableId}"
                            index.clearFloors(storageKey, indexId)
                            index.clearPage(storageKey, indexId)
                            index.clearImages(storageKey, indexId)
                        }
                    }
                    retireImages(storageKey, owner, old.digests() - next.digests())
                    retireBatches(storageKey, owner, tid, old, next)
                    if (old.version == 1 && claims.isEmpty()) {
                        s.old.remove(tid)
                        collectLegacyImages(s)
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { removed.forEach { errors[it] = e } }
            }
        }
        onProgress(keys.size)
        return errors
    }

    /** Run only with no download/repair/migration staging image files. A folder rescan repairs a lost index. */
    suspend fun reconcile(storage: String, owner: Int, collect: Boolean) = writer.withLock {
        val claims = all(storage, owner)
        index.transaction {
            for (item in index.canonicalPageItems(storage, indexOwner(owner)).executeAsList()) {
                index.clearFloors(storage, item)
                index.clearPage(storage, item)
            }
            index.clearAliases(storage, indexOwner(owner))
            index.clearStorageUses(storage, indexOwner(owner))
            claims.groupBy { it.item.key.pageKey.tid }.forEach { (tid, group) ->
                indexUses(storage, owner, tid, group.flatMapTo(mutableSetOf()) { it.item.images.mapNotNull(DownloadedImage::digest) })
            }
            index.setInventoryReady(storage, indexOwner(owner))
            claims.sortedBy { it.item.savedAt }.forEach { indexClaim(storage, owner, it) }
            index.dirtyLibraryThreads(storage, indexOwner(owner)).executeAsList().forEach { index.clearLibraryDirty(storage, indexOwner(owner), it) }
        }
        if (collect) {
            collectLegacyImages(session(storage, owner))
            for (name in files.names(storage, "${root(owner)}/threads")) {
                val tid = name.toIntOrNull() ?: continue
                val folder = dir(owner, tid)
                val liveBatches = state(storage, owner, tid).locations().values.toSet()
                for (file in files.names(storage, folder)) {
                    val batch = file.removePrefix("posts-").removeSuffix(".zip")
                    if (file == "posts-$batch.zip" && batch.matches(Regex("[0-9a-f-]{36}")) && batch !in liveBatches) {
                        files.remove(storage, "$folder/posts-$batch.zip")
                    }
                }
            }
            val live = claims.flatMapTo(mutableSetOf()) { c -> c.item.images.mapNotNull { it.digest } }
            for (bucket in files.names(storage, "${root(owner)}/images").filter { it.matches(Regex("[0-9a-f]{2}")) }) {
                for (digest in files.names(storage, "${root(owner)}/images/$bucket")) {
                    if (digest.matches(digestPattern) && digest !in live) files.remove(storage, blob(owner, digest))
                }
            }
        }
    }
}
