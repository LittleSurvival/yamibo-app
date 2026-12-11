@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package me.thenano.yamibo.yamibo_app.core.cache

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import io.ktor.util.date.getTimeMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.Database
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiskCacheNativeTest {
    private val namespace = "native_cache"

    private fun withDatabase(block: suspend (Database, Path) -> Unit) = runBlocking {
        val root = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        FileSystem.SYSTEM.createDirectories(root)
        try {
            val driver = NativeSqliteDriver(
                Database.Schema,
                "cache.db",
                onConfiguration = { it.copy(extendedConfig = it.extendedConfig.copy(basePath = root.toString())) },
            )
            try {
                withTimeout(60_000) { block(Database(driver), root) }
            } finally {
                driver.close()
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(root)
        }
    }

    private fun memoryCache(db: Database, root: Path, capacity: Int) = DiskCacheImpl<String>(
        namespace, capacity, null, db, Json, root, FileSystem.SYSTEM, serializer = null,
    )

    @Test
    fun readPromotesEntryBeforeEviction() = withDatabase { db, root ->
        val cache = memoryCache(db, root, 2)
        cache.set("a", "A")
        cache.set("b", "B")
        assertEquals("A", cache.get("a"))
        cache.set("c", "C")
        assertNull(cache.get("b"))
        assertEquals("A", cache.get("a"))
        assertEquals("C", cache.get("c"))
    }

    @Test
    fun overwritePromotesEntryBeforeEviction() = withDatabase { db, root ->
        val cache = memoryCache(db, root, 2)
        cache.set("a", "old")
        cache.set("b", "B")
        cache.set("a", "new")
        cache.set("c", "C")
        assertNull(cache.get("b"))
        assertEquals("new", cache.get("a"))
        assertEquals("C", cache.get("c"))
    }

    @Test
    fun concurrentMemoryOperationsPreserveCapacityAndValues() = withDatabase { db, root ->
        val capacity = 12
        val keys = List(48) { "group${it % 4}/$it" }
        val cache = memoryCache(db, root, capacity)
        val start = CompletableDeferred<Unit>()
        coroutineScope {
            val ready = List(8) { CompletableDeferred<Unit>() }
            ready.forEachIndexed { worker, signal ->
                launch(Dispatchers.Default) {
                    signal.complete(Unit)
                    start.await()
                    repeat(1_000) { step ->
                        val key = keys[(worker * 13 + step * 7) % keys.size]
                        when {
                            step % 211 == 0 -> cache.clear()
                            step % 31 == 0 -> cache.removeByPrefix("group${(step + worker) % 4}/")
                            step % 5 == 0 -> cache.remove(key)
                            step % 3 == 0 -> cache.get(key)?.let { assertEquals(key, it) }
                            else -> cache.set(key, key)
                        }
                        if (step % 32 == 0) yield()
                    }
                }
            }
            ready.forEach { it.await() }
            start.complete(Unit)
        }
        val survivors = keys.filter { cache.get(it) != null }
        assertTrue(survivors.size <= capacity, "Found ${survivors.size} keys after all workers joined")
        survivors.forEach { assertEquals(it, cache.get(it)) }
        repeat(capacity) { cache.set("fresh/$it", "value/$it") }
        keys.forEach { assertNull(cache.get(it)) }
        repeat(capacity) { assertEquals("value/$it", cache.get("fresh/$it")) }
    }

    @Test
    fun writeDuringDiskEvictionTriggersAnotherTrim() = withDatabase { db, root ->
        val system = FileSystem.SYSTEM
        val dir = root / namespace
        val deletingA = CompletableDeferred<Unit>()
        val resumeDeletion = CompletableDeferred<Unit>()
        val releasedInTime = CompletableDeferred<Boolean>()
        val gated = object : ForwardingFileSystem(system) {
            override fun delete(path: Path, mustExist: Boolean) {
                if (path == dir / "a.json") {
                    deletingA.complete(Unit)
                    val released = runBlocking {
                        withTimeoutOrNull(15_000) { resumeDeletion.await(); true } ?: false
                    }
                    releasedInTime.complete(released)
                }
                super.delete(path, mustExist)
            }
        }
        val cache = DiskCacheImpl(namespace, 1, null, db, Json, root, gated, String.serializer())
        val queries = db.diskCacheEntryQueries
        fun keys() = queries.getKeysByPrefix(namespace, "*").executeAsList().toSet()
        suspend fun advancePast(key: String) {
            val storedTime = queries.get(namespace, key).executeAsOne().lastAccessedAt
            withTimeout(5_000) { while (getTimeMillis() <= storedTime) delay(1) }
        }

        try {
            cache.set("a", "A")
            advancePast("a")
            cache.set("b", "B")
            withTimeout(10_000) { deletingA.await() }
            advancePast("b")
            cache.set("c", "C")
            assertEquals(setOf("b", "c"), keys())
            assertTrue(system.exists(dir / "a.json"))
        } finally {
            resumeDeletion.complete(Unit)
        }
        assertTrue(withTimeout(5_000) { releasedInTime.await() }, "Timed out waiting to resume a.json deletion")
        val converged = withTimeoutOrNull(10_000) {
            while (keys() != setOf("c") || system.list(dir).map { it.name } != listOf("c.json")) delay(5)
            true
        }
        assertTrue(converged == true, "Remaining rows=${keys()}, files=${system.list(dir)}")
        assertEquals("\"C\"", system.read(dir / "c.json") { readUtf8() })
    }
}
