package me.thenano.yamibo.yamibo_app.repository.shelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

internal class DatabaseShelfStore(
    private val db: Database,
    private val site: String,
    private val uid: Long,
) : ShelfStore {
    private val owner = ownerKey(site, uid)
    private val queries = db.shelfQueries
    private val generation = UserStore.accountRevision

    override suspend fun <T> transaction(block: ShelfTransaction.() -> T): T = withContext(Dispatchers.IO) {
        db.transactionWithResult {
            val session = queries.session().executeAsOne()
            check(session.uid == uid && session.site == site && session.owner == owner && generation == UserStore.accountRevision) {
                i18n("帳號已切換，書架同步已暫停")
            }
            val transaction = Transaction()
            val result = transaction.block()
            if (transaction.published) afterCommit { ShelfAccounts.published() }
            result
        }
    }

    private inner class Transaction : ShelfTransaction {
        var published = false

        override var state: String?
            get() = queries.checkpoint(owner).executeAsList().takeIf { it.isNotEmpty() }?.joinToString("")
            set(value) {
                queries.clearCheckpoint(owner)
                var start = 0
                var part = 0L
                while (value != null && start < value.length) {
                    var end = minOf(start + 256 * 1024, value.length)
                    if (end < value.length && value[end - 1].isHighSurrogate()) end--
                    queries.saveCheckpoint(owner, part++, value.substring(start, end))
                    start = end
                }
            }

        override val receipt get() = queries.receipt(owner).executeAsOneOrNull()
        override val dirty get() = queries.account(owner).executeAsOne().dirty != 0L
        override val hasLegacy get() = queries.hasLegacy().executeAsOne()

        override fun recordReceipt(revision: String) {
            queries.recordReceipt(owner, revision)
        }

        override fun clearDirty() {
            queries.clearDirty()
        }

        override fun read(): ShelfData = db.readShelf()

        override fun readLegacy(): ShelfData {
            // The account and the complete remote shelf have been verified before claiming these rows.
            queries.activate(site, uid, "")
            return try {
                db.readShelf()
            } finally {
                queries.activate(site, uid, owner)
            }
        }

        override fun claim() {
            queries.claim(owner)
        }

        override fun replace(data: ShelfData) {
            db.publishShelf(data)
            published = true
        }
    }
}
