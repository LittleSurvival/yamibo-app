package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.ktor.http.Url

const val YAMIBO_SITE = "https://bbs.yamibo.com/"

private val origin = Url(YAMIBO_SITE)
private val uriScheme = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
private val threadPath = Regex("""/thread-(\d+)(?:-(\d+))?(?:-\d+)*\.html""")

fun String.hasHttpScheme() = startsWith("https://", true) || startsWith("http://", true)

fun Url.isYamiboOrigin() = protocol == origin.protocol && port == origin.port &&
    host.equals(origin.host, ignoreCase = true) && user == null && password == null

fun normalizeYamiboUrl(raw: String): String = resolveYamiboUrl(raw.trim().replace("&amp;", "&"))

/** Resolve relative paths while preserving absolute URLs and local image URIs. */
internal fun resolveYamiboUrl(source: String): String = when {
    source.startsWith("//") -> "https:$source"
    uriScheme.containsMatchIn(source) -> source
    else -> YAMIBO_SITE + source.removePrefix("/")
}

fun yamiboLink(url: String): Url? = runCatching { Url(url) }.getOrNull()?.takeIf(Url::isYamiboOrigin)

fun threadLinkForumId(url: String): ForumId? {
    if ("fid=" !in url) return null
    return yamiboLink(normalizeYamiboUrl(url))?.parameters?.id("fid")?.let(::ForumId)
}

fun Url.threadId(): ThreadId? = when (encodedPath) {
    "/forum.php" -> parameters.id("tid")?.takeIf { parameters["mod"] == "viewthread" }
    else -> threadPath.matchEntire(encodedPath)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}?.let(::ThreadId)

internal fun Url.threadPage() = parameters.id("page")
    ?: threadPath.matchEntire(encodedPath)?.groupValues?.get(2)?.toIntOrNull() ?: 1

internal fun Url.linkAction(): String? = when {
    parameters["goto"] == "findpost" -> "findpost"
    encodedPath.startsWith("/thread-") -> "viewthread"
    encodedPath.startsWith("/forum-") -> "forumdisplay"
    encodedPath.startsWith("/space-uid-") -> "space"
    encodedPath.startsWith("/blog-") || parameters["do"] == "blog" -> "blog"
    else -> parameters["mod"]
}

fun looksLikeSupportedYamiboInAppLink(url: String): Boolean = when (yamiboLink(url)?.linkAction()) {
    "forumdisplay", "viewthread", "post", "findpost", "space", "spacecp", "blog", "tag" -> true
    else -> false
}
