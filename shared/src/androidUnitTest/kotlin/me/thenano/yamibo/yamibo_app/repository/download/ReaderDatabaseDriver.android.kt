package me.thenano.yamibo.yamibo_app.repository.download

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import me.thenano.yamibo.yamibo_app.Database

internal fun readerDatabaseDriver(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { Database.Schema.create(it) }
