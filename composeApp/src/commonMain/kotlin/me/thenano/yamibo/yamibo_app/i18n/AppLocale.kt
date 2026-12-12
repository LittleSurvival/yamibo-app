package me.thenano.yamibo.yamibo_app.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.runBlocking
import me.thenano.yamibo.yamibo_app.repository.settings.AppLanguage
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

private const val AppStringCacheMaxSize = 1024

private data class AppStringCacheKey(
    val resourceKey: String,
    val args: List<String>,
)

private var currentAppLanguageTag: String = AppLanguage.TRADITIONAL_CHINESE.languageTag
private val appStringLock = SynchronizedObject()
private var appStringCache = mutableMapOf<AppStringCacheKey, String>()

@Composable
fun AppLocaleProvider(
    language: AppLanguage,
    content: @Composable () -> Unit,
) {
    val localeKey = remember(language) {
        applyAppLanguage(language)
    }

    key(localeKey) {
        content()
    }
}

expect fun applyAppLocale(language: AppLanguage)

private fun applyAppLanguage(language: AppLanguage): String {
    applyAppLocale(language)
    synchronized(appStringLock) {
        if (currentAppLanguageTag != language.languageTag) {
            currentAppLanguageTag = language.languageTag
            appStringCache = mutableMapOf()
        }
    }
    return language.languageTag
}

fun appString(resource: StringResource, vararg formatArgs: Any): String {
    val args = if (formatArgs.isEmpty()) emptyList() else formatArgs.map { it.toString() }
    val key = AppStringCacheKey(resource.key, args)
    val cache = synchronized(appStringLock) {
        appStringCache[key]?.let { return it }
        appStringCache
    }

    val value = runBlocking {
        getString(resource, *formatArgs)
    }
    // Resolve resources outside the lock. A language change retires the whole map.
    synchronized(appStringLock) {
        if (cache === appStringCache) {
            if (cache.size >= AppStringCacheMaxSize) cache.clear()
            cache[key] = value
        }
    }
    return value
}
