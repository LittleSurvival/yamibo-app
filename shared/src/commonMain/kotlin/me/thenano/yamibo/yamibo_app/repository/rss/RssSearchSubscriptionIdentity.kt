package me.thenano.yamibo.yamibo_app.repository.rss

import me.thenano.yamibo.yamibo_app.repository.backup.backupFingerprint

private fun normalizeRssSearchKeyword(value: String): String =
    value.trim().replace(Regex("\\s+"), " ").lowercase()

internal fun rssSearchSubscriptionSyncId(
    query: String,
    forumId: Long?,
): String = "rss:${backupFingerprint("${normalizeRssSearchKeyword(query)}|${forumId ?: ""}")}"
