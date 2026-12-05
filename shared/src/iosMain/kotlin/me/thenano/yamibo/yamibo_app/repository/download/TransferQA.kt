package me.thenano.yamibo.yamibo_app.repository.download

import io.github.littlesurvival.dto.model.*
import io.github.littlesurvival.dto.page.*
import io.github.littlesurvival.dto.value.*
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.store.settings.IOSSettingsStore
import okio.*
import okio.Path.Companion.toPath
import platform.Foundation.*

private var done = false
fun runTransferQA() {
    if (done) return
    done = true
    val fs = FileSystem.SYSTEM
    val docs = NSHomeDirectory().toPath() / "Documents"
    val phase = fs.read(docs / "phase") { readUtf8().trim() }
    val result = runCatching { runBlocking {
        val driver = NativeSqliteDriver(Database.Schema, "qa.db")
        val settings = IOSSettingsStore()
        val native = IOSDownloadStorageProvider(AppSettingsRepository(settings))
        val storage = if (phase == "kill") object : DownloadStorageProvider by native {
            override val offlineFiles = object : OfflineFiles by native.offlineFiles {
                override fun install(storage: String, path: String, checksum: String, source: () -> Source) {
                    native.offlineFiles.install(storage, path, checksum, source)
                    if ("/images/" in path) {
                        fs.write(docs / "partial") { writeUtf8(path) }
                        fs.write(docs / "marker.tmp") { writeUtf8("STAGED image\n") }
                        fs.atomicMove(docs / "marker.tmp", docs / "kill.result")
                        platform.posix.sleep(60u)
                        error("Timed out waiting for termination")
                    }
                }
            }
        } else native
        var owner = 7
        val lib = OfflineLibrary(storage, Database(driver), docs / "cache", Json, { owner })
        check(storage.isReady())
        val s = native.getStorageKey()
        var day = "2026-12-06"
        val quota = DownloadQuotaLedger(settings) { day }
        val pack = docs / "package"
        val folder = pack / "export"
        fs.createDirectories(folder)
        val token = retainLibraryTransferFolder(NSURL.fileURLWithPath(folder.toString()))
        val url = "https://example.invalid/img"
        val payload = ByteArray(17001) { it.toByte() }
        val key = ThreadPageDownloadKey(140, 1)
        val page = ThreadPage(
            thread = ThreadInfo(ThreadId(140), "qa", ForumSummary(ForumId(30), "QA", "")),
            posts = listOf(Post(pid = PostId(1402), floor = 2, title = "", author = User(UserId(7), "A"),
                timeCreate = TimeInfo("", null, 0), contentHtml = "<img src='$url'>",
                images = listOf(PostImage(url, "")), tags = Tags(), poll = null)))
        fun code() = fs.read(pack / "code") { readUtf8() }
        if (phase == "source") {
            quota.charge(999999999)
            quota.requireAvailable()
            quota.charge(2)
            val image = lib.storeImage(s, owner, url, payload)
            val item = ThreadPageDownloadManifest(key,"qa",1,1,DownloadPageKind.Normal,images=listOf(image),archiveId=kotlin.uuid.Uuid.random().toString(),shared=true,owner=owner)
            lib.save(s,item,page)
            val recovery = lib.recoveryCode(s,owner)
            fs.write(pack / "code") { writeUtf8(recovery) }
            check(lib.exportLibrary(s,owner,token)==1)
            check(runCatching { lib.exportLibrary(s,owner,token) }.isFailure)
        }
        if (phase.startsWith("source")) {
            check(lib.recoveryCode(s,owner)==code())
            check(quota.state.value.usedBytes==1000000001L)
            check(runCatching { quota.requireAvailable() }.exceptionOrNull() is DownloadQuotaExceededException)
            day="2026-12-07"
            quota.requireAvailable()
            check(quota.state.value.usedBytes==0L)
        }
        if (phase == "kill") {
            lib.importLibrary(s, owner, token, code())
            error("Image install hook missed")
        }
        if (phase=="recover") {
            val partial = fs.read(docs / "partial") { readUtf8() }
            check(native.offlineFiles.open(s,partial)!!.buffer().use { it.readByteArray() }.contentEquals(payload))
            check(lib.authorizedKeys(s,owner).isEmpty())
            check(lib.libraryId(s,owner)==partial.substringBefore('/'))
            check(lib.readThreadPage(key)==null)
            check(lib.importLibrary(s,owner,token,code())==1)
            check(lib.libraryId(s,owner)==partial.substringBefore('/'))
        }
        if (phase=="destination") {
            owner=8
            check(runCatching { lib.importLibrary(s,owner,token,code()) }.isFailure)
            owner=7
            check(runCatching { lib.importLibrary(s,owner,token,"invalid") }.isFailure)
            val record=fs.list(folder).single() / "library.json"
            val bytes=fs.read(record){readByteArray()}
            fs.write(record){writeUtf8("{}")}
            check(runCatching { lib.importLibrary(s,owner,token,code()) }.isFailure)
            check(lib.authorizedKeys(s,owner).isEmpty())
            fs.write(record){write(bytes)}
            val base = record.parent!!
            val posts = fs.list(base / "threads" / "140").single { it.name.endsWith(".zip") }
            val image = fs.list(fs.list(base / "images").single()).single()
            for (path in listOf(posts, image)) {
                val original = fs.read(path) { readByteArray() }
                fs.delete(path)
                check(runCatching { lib.importLibrary(s,owner,token,code()) }.isFailure)
                check(lib.authorizedKeys(s,owner).isEmpty())
                fs.write(path) { writeUtf8("broken file") }
                check(runCatching { lib.importLibrary(s,owner,token,code()) }.isFailure)
                check(lib.authorizedKeys(s,owner).isEmpty())
                fs.write(path) { write(original) }
            }
            check(lib.importLibrary(s,owner,token,code())==1)
            check(runCatching { lib.importLibrary(s,owner,token,code()) }.isFailure)
        }
        if (phase.startsWith("destination")) {
            check(lib.recoveryCode(s,owner)!=code())
            check(quota.state.value.usedBytes==0L)
        }
        check(Json.decodeFromString<ThreadPage>(lib.readThreadPage(key)!!.decodeToString()).posts.single().contentHtml==page.posts.single().contentHtml)
        val digest=lib.readManifest(key)!!.images.single().digest!!
        check(lib.openImage(s,owner,key,digest)!!.buffer().use{it.readByteArray()}.contentEquals(payload))
        owner=8
        check(lib.readThreadPage(key)==null)
        driver.close()
        "PASS $phase"
    } }.getOrElse { it.stackTraceToString() }
    fs.write(docs / "result.tmp") { writeUtf8(result+"\n") }
    fs.atomicMove(docs / "result.tmp",docs / "$phase.result")
}
