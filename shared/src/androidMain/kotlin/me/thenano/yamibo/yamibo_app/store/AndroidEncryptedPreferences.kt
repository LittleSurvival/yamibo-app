package me.thenano.yamibo.yamibo_app.store

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

// CookieStore and UserStore open the same encrypted session file. Share its keysets only
// for the application context, without retaining activities or mixing storage contexts.
private val appPreferences = mutableMapOf<Pair<Context, String>, SharedPreferences>()

internal fun Context.encryptedSharedPreferences(prefName: String): SharedPreferences {
    if (this !== applicationContext) return openEncryptedPreferences(prefName)
    return synchronized(appPreferences) {
        appPreferences.getOrPut(this to prefName) { openEncryptedPreferences(prefName) }
    }
}

private fun Context.openEncryptedPreferences(prefName: String): SharedPreferences =
    EncryptedSharedPreferences.create(
        this,
        prefName,
        MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
