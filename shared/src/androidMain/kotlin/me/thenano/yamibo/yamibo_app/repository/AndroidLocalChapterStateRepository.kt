package me.thenano.yamibo.yamibo_app.repository

import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.repository.chapterstate.ChapterStateRepositoryImpl

class AndroidLocalChapterStateRepository(
    db: Database,
) : ChapterStateRepository by ChapterStateRepositoryImpl(
    db = db,
) {
    constructor(dbFactory: DatabaseFactory) : this(Database(dbFactory.createDriver()))
}
