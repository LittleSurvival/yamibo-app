package me.thenano.yamibo.yamibo_app.repository

import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory

class AndroidReadHistoryRepository private constructor(
    delegate: SqlDelightReadHistoryRepository,
) : ReadHistoryRepository by delegate, SynchronousReaderPersistence by delegate {
    constructor(db: Database) : this(SqlDelightReadHistoryRepository(db))
    constructor(dbFactory: DatabaseFactory) : this(Database(dbFactory.createDriver()))
}
