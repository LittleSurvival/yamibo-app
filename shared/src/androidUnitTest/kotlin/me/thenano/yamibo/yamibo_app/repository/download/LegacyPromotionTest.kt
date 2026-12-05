package me.thenano.yamibo.yamibo_app.repository.download

import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*
import me.thenano.yamibo.yamibo_app.Database
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.Source
import okio.ByteString.Companion.encodeUtf8
import okio.buffer
import okio.use

class LegacyPromotionTest {
    private val dir = Files.createTempDirectory("promotion").toString().toPath()
    private val fs = FileSystem.SYSTEM
    private val driver = readerDatabaseDriver()
    private val db = Database(driver)
    private val keys = object : LibraryKeys {
        val values = mutableMapOf<String,ByteArray>()
        override fun read(id:String)=values[id]
        override fun write(id:String,key:ByteArray) {values[id]=key}
        override fun generate()=ByteArray(32){it.toByte()}
    }
    private var fail = false
    private var scans = 0
    private val native = PathOfflineFiles(fs) { dir }
    private val files = object : OfflineFiles by native {
        override fun install(storage:String,path:String,checksum:String,source:()->Source) {
            check(!fail || !path.endsWith("/library.json")) { "injected catalog failure" }
            native.install(storage,path,checksum,source)
        }
        override fun names(storage:String,path:String):List<String> {
            if (path == "7/images") scans++
            return native.names(storage,path)
        }
    }
    private val storage = Proxy.newProxyInstance(DownloadStorageProvider::class.java.classLoader,arrayOf(DownloadStorageProvider::class.java)) { _, method, args ->
        when (method.name) {
            "getLibraryKeys" -> keys
            "getStorageKey" -> "x"
            "getOfflineFiles" -> files
            "listManifests", "listTagMangaManifests", "listRssMangaManifests" -> emptyList<Any>()
            "withTransferFolder" -> (args[2] as Function2<OfflineFiles,Any?,Any?>).invoke(PathOfflineFiles(fs){ (args[0] as String).toPath() },args[3])
            else -> null
        }
    } as DownloadStorageProvider
    private fun library() = OfflineLibrary(storage,db,dir/"cache",Json,{7})
    private val digest = "bytes".encodeUtf8().sha256().hex()
    private val oldBlob = dir/"7/images/${digest.take(2)}/$digest"
    private fun item(tid:Int,page:Int=1)=ThreadPageDownloadManifest(ThreadPageDownloadKey(tid,page),"t",1,1,
        DownloadPageKind.Normal, owner=7, shared=true, archiveId="id",
        images=listOf(DownloadedImage("uri","1.jpg",5,digest=digest)))
    private fun seed(tid:Int) {
        val text=Json.encodeToString<DownloadManifest>(item(tid))
        val p=dir/"7/threads/$tid/manifest.json"
        fs.createDirectories(p.parent!!)
        fs.write(p){writeUtf8("""{"claims":[{"item":$text,"header":null,"floors":[]}]}""")}
        fs.createDirectories(oldBlob.parent!!)
        fs.write(oldBlob){writeUtf8("bytes")}
    }
    @AfterTest fun cleanup(){driver.close();fs.deleteRecursively(dir)}
    @Test fun localOnlyIsSignedAndExcluded(): Unit=runBlocking {
        val l=library()
        l.save("x",item(11),null,localOnly=true)
        l.save("x",item(11,2),null)
        val id=l.libraryId("x",7)
        val p=dir/id/"threads/11/manifest.json"
        val text=fs.read(p){readUtf8()}.replace("\"localOnly\":true","\"localOnly\":false")
        fs.write(p){writeUtf8(text)}
        val fresh=library()
        fresh.save("x",item(11),null)
        assertEquals(2,fresh.inventory("x",7).size)
        assertEquals(0,fresh.exportLibrary("x",7,(dir/"export").toString()))
        assertFalse(fs.exists(dir/"export"/id/"threads"))
        assertEquals(0,fresh.importLibrary("x",7,(dir/id).toString(),fresh.recoveryCode("x",7)))
    }
    @Test fun sharedLegacyBlobUntilLastPromotion(): Unit=runBlocking {
        seed(11); seed(12)
        val l=library()
        assertEquals(2,l.inventory("x",7).size)
        assertTrue(keys.values.isEmpty())
        l.save("x",item(11),null)
        assertTrue(fs.exists(oldBlob))
        assertEquals(0,scans)
        l.recoveryCode("x",7)
        assertFalse(fs.exists(oldBlob))
        l.recoveryCode("x",7)
        assertEquals(1,scans)
        val reopened=library()
        for (tid in listOf(11,12)) {
            assertEquals("bytes", reopened.openImage("x",7,item(tid).key,digest)!!.buffer().use{it.readUtf8()})
        }
    }
    @Test fun sharedLegacyBlobUntilLastDeletion(): Unit=runBlocking {
        seed(11);seed(12)
        val l=library()
        for(tid in listOf(11,12)) {
            assertTrue(l.deleteItems("x",setOf(item(tid).key)){}.isEmpty())
            assertEquals(tid==11,fs.exists(oldBlob))
        }
        assertTrue(l.inventory("x",7).isEmpty());assertEquals(1,scans)
    }
    @Test fun catalogFailureAcrossRestart(): Unit=runBlocking {
        seed(11)
        var l=library()
        fail=true
        assertFails { l.recoveryCode("x",7) }
        assertTrue(fs.exists(oldBlob))
        fail=false
        l=library()
        l.recoveryCode("x",7)
        val before=l.inventory("x",7)
        fail=true
        assertFails { l.save("x",item(11,2),null) }
        l=library()
        assertEquals(before,l.inventory("x",7))
        fail=false
        l.save("x",item(11,2),null)
        val both=l.inventory("x",7)
        fail=true
        assertFalse(l.deleteItems("x",setOf(item(11).key)){}.isEmpty())
        l=library()
        assertEquals(both,l.inventory("x",7))
        fail=false
        assertTrue(l.deleteItems("x",setOf(item(11).key)){}.isEmpty())
        assertEquals(listOf(item(11,2)),library().inventory("x",7))
    }
}
