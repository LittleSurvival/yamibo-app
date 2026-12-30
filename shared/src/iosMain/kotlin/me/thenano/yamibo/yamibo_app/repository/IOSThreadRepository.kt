package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.rest.ReaderRepository
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

class IOSThreadRepository(
    cookieStore: CookieStore,
    yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
) : ThreadRepository by ReaderRepository(cookieStore, yamiboClient, diskCacheFactory, { setNativeCookies(it) })
