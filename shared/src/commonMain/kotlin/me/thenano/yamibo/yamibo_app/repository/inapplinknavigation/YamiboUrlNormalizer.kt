package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.value.ForumId

private val forumIdParameter = Regex("""(?:^|&)fid=(\d+)(?:&|$)""")

fun threadLinkForumId(url: String): ForumId? {
    if ("fid=" !in url) return null
    val query = url.substringBefore('#').substringAfter('?', "").replace("&amp;", "&")
    return forumIdParameter.find(query)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let(::ForumId)
}

fun normalizeYamiboUrl(raw: String): String {
    val cleaned = raw.trim().replace("&amp;", "&")
    return when {
        cleaned.startsWith("http://") || cleaned.startsWith("https://") -> cleaned
        cleaned.startsWith("//") -> "https:$cleaned"
        cleaned.startsWith("/") -> "https://bbs.yamibo.com$cleaned"
        else -> "https://bbs.yamibo.com/$cleaned"
    }
}
