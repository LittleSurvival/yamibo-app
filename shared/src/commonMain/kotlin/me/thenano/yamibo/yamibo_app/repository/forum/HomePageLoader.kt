package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.page.HomePage
import me.thenano.yamibo.yamibo_app.core.cache.DiskCache
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore

/** Reject empty SDK successes before they can replace cached content or favorite membership. */
internal class HomePageLoader(private val cache: DiskCache<HomePage>, private val cookies: CookieStore) {
    fun cached(): HomePage? {
        val key = readerAccessScope(cookies.load().orEmpty())
        val page = cache.get(key) ?: return null
        if (page.hasUsableForums()) return page
        cache.remove(key)
        return null
    }

    suspend fun fetch(
        session: String,
        request: suspend () -> YamiboResult<HomePage>,
        onValidated: suspend (HomePage) -> Unit,
    ): YamiboResult<HomePage> = request().flatMapSuccess { page ->
        if (!page.hasUsableForums()) {
            // Structural diagnostics only: never include response text, cookies or account data.
            return@flatMapSuccess YamiboResult.Failure(
                i18n("首頁資料不完整，請重試；若持續發生，請回報下方診斷代碼。") +
                    "\n[HOME_INVALID_CONTENT] categories=${page.categories.size}, " +
                    "forums=${page.categories.sumOf { it.forums.size }}, banners=${page.mobileSwiper.items.size}",
            )
        }
        val scope = readerAccessScope(session)
        if (scope != readerAccessScope(cookies.load().orEmpty())) return@flatMapSuccess loginRequired()
        cache.set(scope, page)
        onValidated(page)
        YamiboResult.Success(page)
    }
}

private fun HomePage.hasUsableForums(): Boolean = categories.any { category ->
    category.title.isNotBlank() && category.forums.any { it.fid.value > 0 && it.name.isNotBlank() }
}
