package me.thenano.yamibo.yamibo_app.store.settings

interface SettingsStore {
    fun getInt(key: String, defaultValue: Int): Int
    fun putInt(key: String, value: Int)

    fun getFloat(key: String, defaultValue: Float): Float
    fun putFloat(key: String, value: Float)

    fun getString(key: String, defaultValue: String): String
    fun putString(key: String, value: String)

    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)

    fun remove(key: String)
    fun hasKey(key: String): Boolean
}

internal const val JOURNAL_RETIRED_KEY = "migration.journalRetired"

/** Remove only retired journal settings, after the platform has cancelled its jobs. */
suspend fun SettingsStore.retireJournalSync(cancelScheduledWork: suspend () -> Unit) {
    if (getBoolean(JOURNAL_RETIRED_KEY, false)) return
    cancelScheduledWork()
    listOf(
        "appsync.database_generation",
        "appsync.journal_retirement_delete_enabled",
        "appsync.cloudBlog.name",
        "appsync.cloudBlog.id",
        "appsync.cloudBlog.classId",
        "appsync.cloudBlog.cloudUpdatedAt",
        "appsync.cloudBlog.validatedAt",
        "appsync.cloudBlog.schemaVersion",
        "appsync.cloudBlog.fingerprint",
        "appSyncCapacityV2ReadsEnabled",
        "appSyncCapacityV2WritesEnabled",
        "appSyncCapacityAutomaticLegacyRecoveryEnabled",
        "appSyncCapacityCleanupDryRun",
        "appSyncCapacityCleanupDeletionEnabled",
    ).filter(::hasKey).forEach(::remove)
    putBoolean(JOURNAL_RETIRED_KEY, true)
}
