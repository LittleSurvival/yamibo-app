package me.thenano.yamibo.yamibo_app.repository.download

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.*
import io.github.littlesurvival.dto.page.*
import io.github.littlesurvival.dto.value.*
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.test.*
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import no.synth.kmpzip.io.SeekableSource
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.ByteString.Companion.encodeUtf8
import okio.buffer
import okio.use
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReaderDownloadLifecycleTest {
    private val devices = mutableListOf<ReaderDownloadLifecycleTest>()
    private fun newDevice() = ReaderDownloadLifecycleTest().also { devices += it }

    @AfterTest fun cleanDevice() {
        devices.forEach { it.cleanDevice() }
        driver.close()
        fs.deleteRecursively(directory)
    }

    private val fs = FileSystem.SYSTEM
    private val directory = Files.createTempDirectory("reader-download-test").toString().toPath()
    private val driver = readerDatabaseDriver()
    private val key = ThreadPageDownloadKey(140, 1, 7)
    private val first = "https://reader.invalid/first.jpg"
    private val second = "https://reader.invalid/second.jpg"
    private val requests = mutableListOf<String>()
    private var unavailable: String? = second
    private var librarySize = 0
    private var scans = 0
    private var pageOpens = 0
    private var owner = 7
    private var imageOnly: TagMangaChapterManifest? = null
    private val binaries = mutableMapOf<String, ByteArray>()
    private val loose = mutableMapOf<String, Path>()
    private var body = page("old", first, second)
    private var storedBytes: ByteArray? = null
    private var storedManifest: ThreadPageDownloadManifest? = null

    private inline fun <reified T> mock(crossinline answer: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name.substringBefore('-'), args ?: emptyArray())
        } as T

    private fun page(title: String, vararg urls: String): ThreadPage = ThreadPage(
        thread = ThreadInfo(ThreadId(140), title, ForumSummary(ForumId(30), "QA", "")),
        posts = listOf(Post(pid = PostId(1402), floor = 2, title = "", author = User(UserId(7), "A"),
            timeCreate = TimeInfo("", null, 0), contentHtml = urls.joinToString("") { "<img src='$it'>" },
            images = urls.map { PostImage(it, "") }, tags = Tags(), poll = null)))

    private val indexSlot = "device-download-index-v1"
    private val indexReads = AtomicInteger()
    private val generatedKeys = AtomicInteger()
    private var beforeIndexRead: () -> Unit = {}
    private val privateKeys = object : LibraryKeys {
        val values = ConcurrentHashMap<String, ByteArray>()
        override fun read(id: String): ByteArray? {
            if (id == indexSlot) {
                indexReads.incrementAndGet()
                beforeIndexRead()
            }
            return values[id]
        }
        override fun write(id:String,key:ByteArray){values[id]=key}
        override fun generate() = ByteArray(32).also {
            generatedKeys.incrementAndGet()
            java.security.SecureRandom().nextBytes(it)
        }
    }
    @Volatile private var queueEntries:List<DownloadQueueEntry> = emptyList()
    @Volatile private var failQueueWrite = false
    private val opens=java.util.concurrent.atomic.AtomicInteger()
    private val files=PathOfflineFiles(fs) { directory / "library" }
    private var afterInstall: (String)->Unit = {}
    private var interrupt = false
    private var failCatalog = false
    private var handlesReset = 0
    private var legacyScans = 0
    private val counted=object: OfflineFiles by files {
        override fun resetHandles() { handlesReset++ }
        override fun names(storage: String, path: String): List<String> {
            if (path == "7/threads") legacyScans++
            return files.names(storage, path)
        }
        override fun install(storage:String,path:String,checksum:String,source:()->okio.Source) {
            if(failCatalog && path.endsWith("/library.json")) throw java.io.IOException("catalog write failed")
            files.install(storage,path,checksum) {
                if (!interrupt || !path.contains("/images/")) source() else object:okio.ForwardingSource(source()) {
                    var started=false
                    override fun read(sink:okio.Buffer,byteCount:Long):Long {
                        if(started) throw java.io.IOException("provider disconnected")
                        started=true
                        return super.read(sink,1)
                    }
                }
            }
            afterInstall(path)
        }
        override fun open(storage:String,path:String):okio.Source? {
            if (path.endsWith("/library.json")) opens.incrementAndGet()
            return files.open(storage,path)
        }
    }
    private fun repository(readQueue: () -> List<DownloadQueueEntry> = { queueEntries }): DownloadRepositoryImpl {
        val storage = mock<DownloadStorageProvider> { name, args -> when (name) {
            "getStorageKey", "getSelectedFolderLabel" -> "fixture"
            "getLibraryKeys" -> privateKeys
            "getLibraryLocation" -> (directory / "library").toString()
            "withTransferFolder" -> {
                val block = args[2] as Function2<OfflineFiles, Any?,Any?>
                block.invoke(PathOfflineFiles(fs) { (args[0] as String).toPath() }, args[3])
            }
            "getOfflineFiles" -> counted
            "isReady", "getMayHaveDownloads" -> true
            "listManifests" -> {
                scans++
                List(librarySize) { index -> ThreadPageDownloadManifest(
                    key = ThreadPageDownloadKey(5000 + index, 1), title = "other", downloadedAt = 1,
                    sourceTotalPages = 1, pageKind = DownloadPageKind.LastAtDownloadTime) } + listOfNotNull(storedManifest)
            }
            "listTagMangaManifests" -> listOfNotNull(imageOnly)
            "listRssMangaManifests" -> emptyList<Any>()
            "readQueue" -> readQueue()
            "readThreadPage" -> storedBytes.takeIf { args[0] == key }
            "readPageRecord" -> {
                pageOpens++
                if (storedBytes != null) assertEquals(key, args[0])
                storedBytes?.let { it to storedManifest }
            }
            "readManifest" -> storedManifest?.takeIf { it.key == args[0] }
            "readTagMangaManifest" -> imageOnly?.takeIf { it.key == args[0] }
            "readRssMangaManifest" -> null
            "deleteItems" -> {
                val removed = args[1] as Set<*>
                if (key in removed) { storedBytes = null; storedManifest = null }
                if (imageOnly?.key in removed) imageOnly = null
                emptyMap<DownloadTaskKey, Throwable>()
            }
            "looseImages" -> loose.mapValues { it.value.toString() }
            "openLoose" -> fs.source((args[0] as String).toPath())
            "writeQueue" -> {
                if (failQueueWrite) throw java.io.IOException("queue write failed")
                queueEntries = args[0] as List<DownloadQueueEntry>
                Unit
            }
            "publishItem" -> {
                val manifest = Json.decodeFromString<ThreadPageDownloadManifest>((args[2] as ByteArray).decodeToString())
                (args[4] as? Path)?.let { fs.copy(it, directory / checkNotNull(manifest.archiveId)) }
                storedManifest = manifest
                storedBytes = args[3] as? ByteArray
                Unit
            }
            "openArchive" -> (args[1] as String).takeIf { it.isNotEmpty() }?.let { directory / it }?.takeIf(fs::exists)?.let { path ->
                val data = fs.read(path) { readByteArray() }
                object : SeekableSource {
                    override val size = data.size.toLong()
                    override fun read(position: Long, into: ByteArray, offset: Int, length: Int): Int {
                        if (position >= size) return -1
                        val count = minOf(length, data.size - position.toInt())
                        data.copyInto(into, offset, position.toInt(), position.toInt() + count)
                        return count
                    }
                    override fun close() = Unit
                }
            }
            else -> error("unexpected storage operation: $name")
        } }
        val thread = mock<ThreadRepository> { name, _ -> when (name) {
            "fetchThread" -> YamiboResult.Success(body)
            "setCachedThread", "getCachedThread" -> null
            else -> error("unexpected thread operation: $name")
        } }
        val fetcher = object : DownloadImageFetcher({ "" }, readFreshImage = null) {
            override suspend fun fetch(url: String): ByteArray {
                synchronized(requests) { requests += url; if (requests.size == 3) barrier?.complete(Unit) }; barrier?.let { kotlinx.coroutines.withTimeout(5000) { it.await() } }
                if (url == unavailable) error("HTTP 503")
                return binaries[url] ?: url.encodeToByteArray()
            }
        }
        return DownloadRepositoryImpl(thread, storageProvider = storage, imageFetcher = fetcher,
            cacheDirectory = directory / "cache", database = Database(driver), accountId = { owner }, settingsStore = settings)
    }

    private suspend fun refresh(repo: DownloadRepositoryImpl) = repo.refreshPage(ThreadId(140), body.thread.title, UserId(7), 1)

    private suspend fun DownloadRepositoryImpl.awaitQueue(predicate: (DownloadQueueEntry) -> Boolean) =
        kotlinx.coroutines.withTimeout(5000) { queue.first { it.singleOrNull()?.let(predicate) == true }.single() }

    @Test
    fun removedPartialStaysOutOfQueueAfterRescanAndRestart() = runBlocking<Unit> {
        val repo = repository()
        assertIs<YamiboResult.Failure>(refresh(repo))
        repo.awaitQueue { it.status == DownloadStatus.Failed }
        assertEquals(1, repo.getSummary().failed)
        repo.removeTask(key).getOrThrow()
        assertTrue(queueEntries.isEmpty())
        assertEquals(0, repo.getSummary().failed)

        val reopened = repository()
        assertEquals(0, reopened.getSummary().failed)
        assertEquals(1, reopened.getDownloadedContentGroups(forceRefresh = true).single().items.single().missingImageCount)
        assertEquals(0, reopened.getSummary().failed)
        assertEquals(DownloadStatus.Failed, reopened.getStatus(key))
        assertNotNull(reopened.getDownloadedPage(key))
        assertTrue(queueEntries.isEmpty())

        requests.clear()
        unavailable = null
        reopened.retry(key).getOrThrow()
        reopened.awaitQueue { it.status == DownloadStatus.Downloaded }
        assertEquals(listOf(second), requests)
        assertEquals(0, reopened.getManifest(key)?.missingImageCount)
    }

    @Test
    fun removingFailedBatchKeepsOtherFailuresPausedTasksAndCompletedCopies() = runBlocking<Unit> {
        val other = key.copy(tid = 141)
        val paused = key.copy(tid = 142)
        val failed = key.copy(tid = 143)
        val complete = key.copy(tid = 5000, authorId = null)
        val tag = TagMangaChapterDownloadKey(1, 144)
        val rss = RssMangaChapterDownloadKey(2, 145)
        val now = System.currentTimeMillis()
        librarySize = 1
        imageOnly = TagMangaChapterManifest(tag, "Tag", title = "Chapter", tagPage = 1,
            imageCount = 0, downloadedAt = now, missingImageCount = 2)
        queueEntries = listOf(
            DownloadQueueEntry(tag, "Tag", DownloadStatus.Failed, progressTotal = 2, updatedAt = now),
            DownloadQueueEntry(rss, "RSS", DownloadStatus.Failed, updatedAt = now),
            DownloadQueueEntry(failed, "Network", DownloadStatus.Failed, updatedAt = now),
            DownloadQueueEntry(other, "Keep", DownloadStatus.Failed, updatedAt = now),
            DownloadQueueEntry(paused, "Paused", DownloadStatus.Paused, updatedAt = now),
            DownloadQueueEntry(tag, "Other account", DownloadStatus.Failed, updatedAt = now, owner = 8),
        )
        val repo = repository()
        assertEquals(4, repo.getSummary().failed)
        val errors = repo.removeItems(setOf(tag, rss, failed, complete), tasksOnly = true)
        assertEquals(setOf<DownloadTaskKey>(complete), errors.keys)
        assertNotNull(imageOnly)
        assertTrue(queueEntries.any { it.title == "Other account" })
        val reopened = repository()
        reopened.getDownloadedContentGroups(forceRefresh = true)
        assertEquals(1, reopened.getSummary().failed)
        assertEquals(DownloadStatus.Failed, reopened.getStatus(other))
        assertEquals(DownloadStatus.Paused, reopened.getStatus(paused))
        assertEquals(DownloadStatus.Failed, reopened.getStatus(tag))
        val visible = kotlinx.coroutines.withTimeout(5000) {
            reopened.queue.first { entries -> entries.any { it.key == complete } }
        }
        assertEquals(setOf(other, paused, complete), visible.map { it.key }.toSet())
        assertEquals(DownloadStatus.Downloaded, visible.single { it.key == complete }.status)
    }

    @Test
    fun untouchedFailedTaskCanStillBeRetriedAndRepairedAfterRestart() = runBlocking<Unit> {
        val repo = repository()
        assertIs<YamiboResult.Failure>(refresh(repo))
        repo.awaitQueue { it.status == DownloadStatus.Failed }
        kotlinx.coroutines.withTimeout(5000) {
            while (queueEntries.singleOrNull()?.status != DownloadStatus.Failed) kotlinx.coroutines.yield()
        }
        val reopened = repository()
        assertEquals(1, reopened.getSummary().failed)
        reopened.awaitQueue { it.status == DownloadStatus.Failed }
        unavailable = null
        reopened.retry(key).getOrThrow()
        reopened.awaitQueue { it.status == DownloadStatus.Downloaded }
        reopened.getDownloadedContentGroups(forceRefresh = true)
        assertEquals(0, reopened.getSummary().failed)
        assertEquals(DownloadStatus.Downloaded, reopened.getStatus(key))
    }

    @Test
    fun aFailedQueueWriteKeepsTheTaskAvailableForRemoval() = runBlocking<Unit> {
        val entry = DownloadQueueEntry(key, "Failed", DownloadStatus.Failed, updatedAt = System.currentTimeMillis())
        queueEntries = listOf(entry)
        val repo = repository()
        assertEquals(1, repo.getSummary().failed)
        failQueueWrite = true
        assertTrue(repo.removeTask(key).isFailure)
        assertEquals(listOf(entry), queueEntries)
        assertEquals(1, repo.getSummary().failed)
        failQueueWrite = false
        repo.removeTask(key).getOrThrow()
        assertTrue(queueEntries.isEmpty())
        assertEquals(0, repository().getSummary().failed)
    }

    @Test
    fun storedCompleteTaskStillDetectsImageLossAndRepair() = runBlocking<Unit> {
        val now = System.currentTimeMillis()
        val manifest = ThreadPageDownloadManifest(key, "Saved", now, 1, DownloadPageKind.Normal)
        storedManifest = manifest.copy(missingImageCount = 1)
        queueEntries = listOf(DownloadQueueEntry(key, "Saved", DownloadStatus.Downloaded, updatedAt = now))
        val repo = repository()
        assertEquals(1, repo.getSummary().failed)
        repo.awaitQueue { it.status == DownloadStatus.Failed }
        storedManifest = manifest
        repo.getDownloadedContentGroups(forceRefresh = true)
        assertEquals(0, repo.getSummary().failed)
        repo.awaitQueue { it.status == DownloadStatus.Downloaded }
    }

    @Test fun firstPartialIsReadableAndRetryOnlyTransfersItsMissingImage() = runBlocking<Unit> {
        val repo = repository()
        assertIs<YamiboResult.Failure>(refresh(repo))
        val partial = repo.awaitQueue { it.status == DownloadStatus.Failed }
        assertEquals(DownloadStatus.Failed, partial.status)
        assertEquals(1 to 2, partial.progressCurrent to partial.progressTotal)
        assertEquals(1, repo.getManifest(key)!!.missingImageCount)
        val local = assertNotNull(repo.getDownloadedPage(key))
        assertTrue(local.posts.single().images.first().url.startsWith(ArchivedImage.PREFIX))
        assertTrue(MissingThreadImage.isReaderUri(local.posts.single().images.last().url))
        requests.clear()
        unavailable = null
        assertIs<YamiboResult.Success<ThreadPage>>(refresh(repo))
        assertEquals(listOf(second), requests)
        assertEquals(0, repo.getManifest(key)!!.missingImageCount)
        assertEquals(DownloadStatus.Downloaded, repo.getStatus(key))
        requests.clear()
        assertIs<YamiboResult.Success<ThreadPage>>(refresh(repo))
        assertTrue(requests.isEmpty())
    }

    @Test fun failedRefreshPreservesPreviousBodyAndArchiveGeneration() = runBlocking<Unit> {
        body = page("original", first)
        val repo = repository()
        assertIs<YamiboResult.Success<ThreadPage>>(refresh(repo))
        val old = assertNotNull(repo.getManifest(key))
        body = page("new revision", first, second)
        assertIs<YamiboResult.Failure>(refresh(repo))
        assertEquals(old, repo.getManifest(key))
        assertEquals("original", repo.getDownloadedPage(key)?.thread?.title)
        assertTrue(repo.awaitQueue { it.refreshSource }.refreshSource)
        owner = 8
        assertNull(repo.getDownloadedPage(key))
        assertEquals(DownloadStatus.NotDownloaded, repo.getStatus(key))
    }
    private var barrier: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private val values = ConcurrentHashMap<String, String>()
    private val settings = mock<me.thenano.yamibo.yamibo_app.store.settings.SettingsStore> { name, args ->
        when (name) {
            "getString" -> values[args[0] as String] ?: args[1]
            "putString" -> { values[args[0] as String] = args[1] as String; Unit }
            else -> error(name)
        }
    }

    @Test fun quotaCrossingPublishesPartialAndResumesOnlyMissingImages() = runBlocking<Unit> {
        val urls = (1..7).map { "https://reader.invalid/$it.jpg" }
        body = page("quota", *urls.toTypedArray())
        barrier = kotlinx.coroutines.CompletableDeferred()
        DownloadQuotaLedger(settings).charge(999_999_999L - body.posts.single().contentHtml.encodeToByteArray().size)
        val repo = repository()
        assertIs<YamiboResult.Failure>(refresh(repo))
        assertEquals(urls.take(3), requests.sorted())
        assertEquals(999_999_999L + urls.take(3).sumOf { it.length }, repo.dailyQuota.value.usedBytes)
        assertEquals(DownloadStatus.Paused, repo.awaitQueue { it.status == DownloadStatus.Paused }.status)
        assertEquals(4, repo.getManifest(key)!!.missingImageCount)
        val images = assertNotNull(repo.getDownloadedPage(key)).posts.single().images
        assertEquals(7, images.size)
        assertTrue(images.take(3).all { it.url.startsWith(ArchivedImage.PREFIX) })
        assertTrue(images.drop(3).all { MissingThreadImage.isReaderUri(it.url) })

        repo.resumeAll()
        kotlinx.coroutines.withTimeout(5000) { while (repo.queue.value.single().status != DownloadStatus.Paused) kotlinx.coroutines.delay(10) }
        assertEquals(urls.take(3), requests.sorted())
        requests.clear()
        values.replaceAll { _, record -> "${record.substringBefore(':').toLong()-1}:${record.substringAfter(':')}" }
        repo.refreshDailyQuota()
        assertEquals(0L, repo.dailyQuota.value.usedBytes)
        repo.resumeAll()
        kotlinx.coroutines.withTimeout(5000) { while (repo.getManifest(key)?.missingImageCount != 0) kotlinx.coroutines.delay(10) }
        assertEquals(urls.drop(3), requests.sorted())
        assertTrue(repo.getDownloadedPage(key)!!.posts.single().images.all { it.url.startsWith(ArchivedImage.PREFIX) })
    }

    @Test fun sameAccountTransferAndReaderRoundTrip() = runBlocking<Unit> {
        unavailable=null
        val source=repository()
        assertIs<YamiboResult.Success<*>>(refresh(source))
        val info=source.exportDownloadLibrary()
        val export=directory / "transfer"
        fs.createDirectories(export)
        assertEquals(1,source.copyDownloadLibrary(export.toString()))
        val fresh=newDevice()
        val dest=fresh.repository()
        fresh.owner=8
        assertFails { dest.importDownloadLibrary(export.toString(), info.recoveryCode) }
        assertNull(dest.getDownloadedPage(key))
        fresh.owner=7
        assertFails { dest.importDownloadLibrary(export.toString(),"bad") }
        assertEquals(1,dest.importDownloadLibrary(export.toString(),info.recoveryCode))
        assertEquals(1,dest.getDownloadedContentGroups().size)
        assertTrue(fresh.requests.isEmpty())
        val image=dest.getDownloadedPage(key)!!.posts.single().images.first()
        assertNull(ArchivedImage.parse(image.url)!!.owner)
        assertEquals(first,dest.openArchivedImage(image.url).buffer().use {it.readUtf8()})
        fresh.owner=8
        assertNull(dest.getDownloadedPage(key))
        assertFails { dest.openArchivedImage(image.url) }
        fresh.owner=7
        assertEquals(1,fresh.repository().getDownloadedContentGroups().size)
        assertEquals(0L,dest.dailyQuota.value.usedBytes)
    }
    @Test fun pastedThreadAndCatalogCorruption() = runBlocking<Unit> {
        val repo=repository()
        unavailable=null
        refresh(repo)
        val src=repo.exportDownloadLibrary().location!!
        owner=8
        refresh(repo)
        val dst=repo.exportDownloadLibrary().location!!
        val manifest=File(dst,"library.json")
        val before=manifest.readText()
        val tid=143
        val pasted=File(dst,"threads/$tid")
        File(src,"threads/140").copyRecursively(pasted)
        val item=File(pasted,"manifest.json")
        item.writeText(item.readText().replace("140",tid.toString()))
        assertNull(repo.getManifest(key.copy(tid=tid)))
        assertEquals(1,repo.getDownloadedContentGroups(true).size)
        manifest.writeText(File(src,"library.json").readText())
        // Same open session does not re-read library.json on ordinary page or image reads.
        assertNotNull(repo.getDownloadedPage(key))
        val cold=repository()
        assertTrue(runCatching { cold.getDownloadedPage(key) }.getOrNull()==null)
        assertTrue(File(dst,"threads/140/manifest.json").exists())
        manifest.writeText(before)
        assertNotNull(repository().getDownloadedPage(key))
    }
    @Test fun queueReloadAndAccountSwitch() = runBlocking<Unit> {
        unavailable=null
        val repo=repository()
        refresh(repo)
        kotlinx.coroutines.withTimeout(3000) { while(queueEntries.singleOrNull()?.status != DownloadStatus.Downloaded) kotlinx.coroutines.delay(5) }
        val entry=queueEntries.single()
        assertNull(entry.owner)
        assertNotNull(entry.accountTag)
        val reopened=repository()
        kotlinx.coroutines.withTimeout(3000) { while(reopened.queue.value.size!=1) kotlinx.coroutines.delay(5) }
        owner=8
        me.thenano.yamibo.yamibo_app.store.auth.UserStore.accountChanged()
        kotlinx.coroutines.withTimeout(3000) { while(reopened.queue.value.isNotEmpty()) kotlinx.coroutines.delay(5) }
        owner=7
        assertEquals(DownloadStatus.Downloaded,repository().getStatus(key))
    }

    @Test fun legacyIndexRekeyKeepsFloorLookup() = runBlocking<Unit> {
        val db=Database(driver).readerDownloadQueries
        db.putPage("fixture","7/legacy",7,140,7,3,"unused","v1")
        db.putFloor("fixture","7/legacy",1402)
        driver.execute(null,"DROP TABLE DownloadOwnerMigration",0)
        Database.Schema.migrate(driver,46,47)
        assertEquals(listOf(7L),db.pendingDownloadOwners().executeAsList())
        val repo=repository()
        assertEquals(3,repo.downloadedPageForPost(ThreadId(140),UserId(7),PostId(1402)))
        assertTrue(db.pendingDownloadOwners().executeAsList().isEmpty())
        assertNull(db.pageForPid("fixture",7,140,7,1402).executeAsOneOrNull())
        owner=8
        assertNull(repo.downloadedPageForPost(ThreadId(140),UserId(7),PostId(1402)))
    }

    private fun seedCbz(forOwner:Int?) {
        val entries=listOf(first,second).mapIndexed { n, url -> DownloadedImage(url,"$n.jpg",url.length.toLong(),true) }
        ZipOutputStream(File(directory.toString(),"chapter").outputStream()).use { zip ->
            entries.forEach { zip.putNextEntry(ZipEntry(it.fileName));zip.write(it.sourceUrl.encodeToByteArray());zip.closeEntry() }
        }
        storedManifest=ThreadPageDownloadManifest(key,"old",1,1,DownloadPageKind.LastAtDownloadTime,
            images=entries,archiveId="chapter",owner=forOwner)
        storedBytes=Json.encodeToString(body).encodeToByteArray()
    }

    @Test fun knownCbzConvertsOnExportOnly() = runBlocking<Unit> {
        seedCbz(owner)
        val src=repository()
        assertNotNull(src.getDownloadedPage(key))
        assertNotNull(storedManifest)
        val info=src.exportDownloadLibrary()
        assertNull(storedManifest)
        val dest=newDevice().repository()
        assertEquals(1,dest.importDownloadLibrary(info.location!!,info.recoveryCode))
        val image=dest.getDownloadedPage(key)!!.posts.single().images.first()
        assertEquals(first,dest.openArchivedImage(image.url).buffer().use {it.readUtf8()})
        assertEquals(0L,src.dailyQuota.value.usedBytes)
    }
    @Test fun unknownCbzNotAdoptedByExport() = runBlocking<Unit> {
        seedCbz(null)
        val repo=repository()
        val info=repo.exportDownloadLibrary()
        assertNotNull(storedManifest)
        assertNotNull(repo.getDownloadedPage(key))
        assertFalse(File(info.location!!,"threads/140/manifest.json").exists())
    }
    @Test fun corruptKnownCbzLeftAlone() = runBlocking<Unit> {
        seedCbz(owner)
        File(directory.toString(),"chapter").writeText("bad")
        val repo=repository()
        assertFails {repo.exportDownloadLibrary()}
        assertNotNull(storedManifest)
        assertEquals("bad",File(directory.toString(),"chapter").readText())
    }
    @Test fun quotaSurvivesAccountSwitchAndReopenWithoutBlockingReaderOrMove() = runBlocking<Unit> {
        unavailable=null
        val repo=repository()
        refresh(repo)
        val used=repo.dailyQuota.value.usedBytes
        DownloadQuotaLedger(settings).charge(1000000000L-used)
        val reopened=repository()
        assertTrue(reopened.dailyQuota.value.exhausted)
        requests.clear()
        assertNotNull(reopened.getDownloadedPage(key))
        reopened.exportDownloadLibrary()
        owner=8
        assertIs<YamiboResult.Failure>(refresh(reopened))
        assertTrue(requests.isEmpty())
    }

    @Test fun oneCatalogOpenAcrossRepeatedReads() = catalogLifecycle(false)

    @Test fun preloadingWithoutOfflineFolderSkipsDeviceKeyRead() = runBlocking<Unit> {
        val repo = repository()
        repo.preloadStoredIndexKey { false }
        assertEquals(0, indexReads.get())
        assertEquals(0, generatedKeys.get())
        assertTrue(privateKeys.values.isEmpty())
    }

    @Test fun preloadingMissingKeyLeavesCreationToFirstIndexUse() = runBlocking<Unit> {
        val repo = repository()
        repo.preloadStoredIndexKey { true }
        assertEquals(1, indexReads.get())
        assertEquals(0, generatedKeys.get())
        assertTrue(privateKeys.values.isEmpty())

        assertNull(repo.getDownloadedPage(key))
        assertNotNull(privateKeys.values[indexSlot])
        assertEquals(2, indexReads.get())
    }

    @Test fun foregroundReadUsesKeyProvisionedByAnotherRepositoryAfterPreloadMiss() = runBlocking<Unit> {
        val cold = repository { emptyList() }
        cold.preloadStoredIndexKey { true }
        assertTrue(privateKeys.values.isEmpty())

        populated()
        val provisioned = privateKeys.values.getValue(indexSlot).copyOf()
        val generations = generatedKeys.get()
        readable(cold)
        assertContentEquals(provisioned, privateKeys.values[indexSlot])
        assertEquals(generations, generatedKeys.get())
    }

    @Test fun firstReaderUseRetriesFailedKeyPreload() = runBlocking<Unit> {
        populated()
        val existing = privateKeys.values.getValue(indexSlot).copyOf()
        val cold = repository { emptyList() }
        indexReads.set(0)
        beforeIndexRead = { throw java.io.IOException("key store temporarily unavailable") }
        cold.preloadStoredIndexKey { true }
        assertEquals(1, indexReads.get())

        beforeIndexRead = {}
        readable(cold)
        assertEquals(2, indexReads.get())
        assertContentEquals(existing, privateKeys.values[indexSlot])
    }

    @Test fun activeReaderAndPreloadShareOneKeyReadAcrossAccountChanges() = runBlocking<Unit> {
        populated()
        val cold = repository { emptyList() }
        indexReads.set(0)
        val readStarted = CountDownLatch(1)
        val preloadStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        beforeIndexRead = {
            readStarted.countDown()
            check(releaseRead.await(10, TimeUnit.SECONDS))
        }
        val reader = async(Dispatchers.IO) { cold.getDownloadedPage(key) }
        val preload = try {
            assertTrue(readStarted.await(5, TimeUnit.SECONDS))
            launch(Dispatchers.IO) {
                cold.preloadStoredIndexKey {
                    preloadStarted.countDown()
                    true
                }
            }.also { assertTrue(preloadStarted.await(5, TimeUnit.SECONDS)) }
        } finally {
            releaseRead.countDown()
        }
        preload.join()
        val image = assertNotNull(reader.await()).posts.single().images.first()
        owner = 8
        assertNull(cold.getDownloadedPage(key))
        assertFails { cold.openArchivedImage(image.url) }
        owner = 7
        readable(cold)
        assertEquals(1, indexReads.get())
    }

    @Test fun preparingDuringFirstReadSharesCatalogAndRespectsAccountChanges() = catalogLifecycle(true)

    private fun catalogLifecycle(prepare: Boolean) = runBlocking<Unit> {
        unavailable=null
        refresh(repository())
        opens.set(0)
        handlesReset = 0
        legacyScans = 0
        val cold=repository()
        val preparation = if (prepare) launch { cold.prepareOfflineReader() } else null
        repeat(20) {
            val page=cold.getDownloadedPage(key)!!
            for(image in page.posts.single().images) cold.openArchivedImage(image.url).close()
        }
        preparation?.join()
        assertEquals(1,opens.get())
        assertEquals(0, legacyScans)
        assertEquals(1, handlesReset)
        owner = 8
        assertNull(cold.getDownloadedPage(key))
        assertEquals(2, handlesReset)
        owner = 7
        assertNotNull(cold.getDownloadedPage(key))
        assertEquals(3, handlesReset)
        assertEquals(2, opens.get())
        cold.getDownloadedContentGroups(forceRefresh = true)
        assertEquals(4, handlesReset)
        assertEquals(3, opens.get())
    }
    @Test fun duplicateImportKeepsDestination() = runBlocking<Unit> {
        unavailable=null
        val src=repository(); refresh(src)
        val info=src.exportDownloadLibrary()
        val fresh=newDevice()
        fresh.unavailable=null
        fresh.body=fresh.page("dest",second)
        val dest=fresh.repository()
        fresh.refresh(dest)
        assertFails { dest.importDownloadLibrary(info.location!!,info.recoveryCode) }
        val page=dest.getDownloadedPage(key)!!
        assertEquals("dest",page.thread.title)
        assertEquals(second,dest.openArchivedImage(page.posts.single().images.single().url).buffer().use { it.readUtf8() })
    }
    private suspend fun populated(tid:Int=140):DownloadRepositoryImpl {
        unavailable=null
        body=body.copy(thread=body.thread.copy(tid=ThreadId(tid)))
        return repository().also { assertIs<YamiboResult.Success<*>>(it.refreshPage(ThreadId(tid),body.thread.title,UserId(7),1)) }
    }
    private suspend fun readable(repo:DownloadRepositoryImpl,tid:Int=140){
        val p=assertNotNull(repo.getDownloadedPage(key.copy(tid=tid)))
        assertEquals(tid,p.thread.tid.value)
        assertEquals(listOf(first,second),p.posts.single().images.map {repo.openArchivedImage(it.url).buffer().use {it.readUtf8()}})
    }
    private fun broken(part:String,mutate:(File)->Unit)=runBlocking<Unit>{
        val src=populated()
        val info=src.exportDownloadLibrary()
        val root=File(info.location!!)
        val file=root.walk().first { it.isFile && (if(part=="image") it.name.length==64 else it.name.endsWith(part)) }
        val data=file.readBytes()
        mutate(file)
        val fresh=newDevice()
        assertFails {fresh.repository().importDownloadLibrary(root.path,info.recoveryCode)}
        assertNull(fresh.repository().getDownloadedPage(key))
        file.writeBytes(data)
        assertEquals(1,fresh.repository().importDownloadLibrary(root.path,info.recoveryCode))
        readable(fresh.repository())
    }
    @Test fun missingPosts()=broken(".zip"){assertTrue(it.delete())}
    @Test fun truncatedPosts()=broken(".zip"){it.writeText("PK")}
    @Test fun missingImage()=broken("image"){assertTrue(it.delete())}
    @Test fun wrongImage()=broken("image"){it.writeText("wrong")}
    @Test fun truncatedManifest()=broken("manifest.json"){it.writeText("{")}
    @Test fun wrongManifest()=broken("manifest.json"){it.writeText(it.readText().replace("140","141"))}
    @Test fun truncatedCatalog()=broken("library.json"){it.writeText("{")}
    @Test fun wrongPostBody()=broken(".zip"){file->
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("1402.json"))
            zip.write(Json.encodeToString(body.posts.single().copy(contentHtml="wrong")).encodeToByteArray())
            zip.closeEntry()
        }
    }
    @Test fun retryExportRepairsPartialBlob()=runBlocking<Unit>{
        val src=populated()
        val info=src.exportDownloadLibrary()
        val folder=File(directory.toString(),"retry")
        val original=File(info.location!!)
        val image=File(original,"images").walk().first {it.isFile}
        val partial=File(File(folder,original.name),image.relativeTo(original).path)
        partial.parentFile!!.mkdirs()
        partial.writeText("short")
        assertEquals(1,src.copyDownloadLibrary(folder.path))
        assertContentEquals(image.readBytes(),partial.readBytes())
        assertFails {src.copyDownloadLibrary(folder.path)}
        val fresh=newDevice()
        assertEquals(1,fresh.repository().importDownloadLibrary(folder.path,info.recoveryCode))
        readable(fresh.repository())
    }
    @Test fun mismatchedExportNeverPublishes()=runBlocking<Unit>{
        val src=populated()
        val info=src.exportDownloadLibrary()
        val manifest=File(info.location!!,"threads/140/manifest.json")
        manifest.writeText(manifest.readText().replace("140","141"))
        val folder=File(directory.toString(),"retry")
        assertFails {src.copyDownloadLibrary(folder.path)}
        assertTrue(folder.walk().none {it.name=="library.json"})
    }
    private fun midTransfer(mode:String)=runBlocking<Unit>{
        val src=populated()
        val info=src.exportDownloadLibrary()
        val fresh=newDevice()
        if(mode!="disconnect") fresh.populated(141)
        fresh.interrupt=mode=="disconnect"
        var reached=false
        fresh.afterInstall={path->
            if(path.endsWith(".zip")){
                reached=true
                when(mode){
                    "account" -> fresh.owner=8
                    "full" -> throw java.io.IOException("ENOSPC")
                }
            }
        }
        val location=info.location!!
        assertFails {fresh.repository().importDownloadLibrary(location,info.recoveryCode)}
        assertTrue(reached)
        assertNull(fresh.repository().getDownloadedPage(key))
        fresh.owner=7
        fresh.interrupt=false
        fresh.afterInstall={}
        assertNull(fresh.repository().getDownloadedPage(key))
        if(mode!="disconnect") readable(fresh.repository(),141)
        readable(src)
        assertEquals(1,fresh.repository().importDownloadLibrary(location,info.recoveryCode))
        readable(fresh.repository())
        if(mode!="disconnect") readable(fresh.repository(),141)
    }
    @Test fun accountDuringImport()=midTransfer("account")
    @Test fun storageFullDuringImport()=midTransfer("full")
    @Test fun streamDisconnectedDuringImport()=midTransfer("disconnect")
    @Test fun legacyCbzCatalogFailureAndRetry()=runBlocking<Unit>{
        seedCbz(owner)
        val archive=File(directory.toString(),"chapter")
        val bytes=archive.readBytes()
        failCatalog=true
        assertFails {repository().exportDownloadLibrary()}
        assertContentEquals(bytes,archive.readBytes())
        assertNotNull(storedManifest)
        assertNotNull(repository().getDownloadedPage(key))
        failCatalog=false
        val info=repository().exportDownloadLibrary()
        val dest=newDevice().repository()
        assertEquals(1,dest.importDownloadLibrary(info.location!!,info.recoveryCode))
        readable(dest)
    }
    @Test fun multithreadImportCatalogWriteFailureAndRetry()=runBlocking<Unit>{
        populated()
        val info=populated(141).exportDownloadLibrary()
        val fresh=newDevice()
        fresh.populated(142)
        val location=info.location!!
        fresh.failCatalog=true
        assertFails {fresh.repository().importDownloadLibrary(location,info.recoveryCode)}
        val cold=fresh.repository()
        assertNull(cold.getDownloadedPage(key))
        assertNull(cold.getDownloadedPage(key.copy(tid=141)))
        readable(cold,142)
        fresh.failCatalog=false
        assertEquals(2,cold.importDownloadLibrary(location,info.recoveryCode))
        for(t in 140..142) readable(fresh.repository(),t)
    }

    @Test fun interruptedFreshImportDoesNotLeakASecondLibrary() = runBlocking<Unit> {
        unavailable = null
        val src = repository()
        refresh(src)
        val info = src.exportDownloadLibrary()
        val fresh = newDevice()
        val root = File(fresh.directory.toString(), "library")
        fresh.afterInstall = { path ->
            if ("/images/" in path) throw java.io.IOException("ENOSPC after first image")
        }
        assertFails { fresh.repository().importDownloadLibrary(info.location!!, info.recoveryCode) }
        assertNull(fresh.repository().getDownloadedPage(key))
        assertFalse(root.walk().any { it.isFile && it.name != "library.json" })
        fresh.afterInstall = {}
        assertEquals(1, fresh.repository().importDownloadLibrary(info.location!!, info.recoveryCode))
        readable(fresh.repository())
        assertEquals(1, root.listFiles()!!.count { it.isDirectory })
    }
}
