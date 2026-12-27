package me.thenano.yamibo.yamibo_app.store

import android.annotation.SuppressLint
import android.content.Context
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.auth.storedProfile

class AndroidUserStore(context: Context) : UserStore {
    private val prefs = context.encryptedSharedPreferences(prefName)

    @SuppressLint("UseKtx")
    override fun save(userInfo: ProfilePage, formHash: FormHash) {
        val uid = userInfo.user.uid.value
        val changed = currentUid() != uid
        val snapshot = UserStore.profileJson.encodeToString(ProfilePage.serializer(), userInfo)
        prefs.edit().apply {
            UserStore.legacyKeys.forEach { remove(it) }
            putInt("uid", uid)
            putString(UserStore.PROFILE_KEY, snapshot)
            putString("formHash", formHash.value)
            apply()
        }
        if (changed) UserStore.accountChanged()
    }

    override fun currentUid(): Int = prefs.getInt("uid", 0).coerceAtLeast(0)

    override fun currentFormHash(): FormHash? = prefs.getString("formHash", null)
        ?.takeIf { it.isNotBlank() && currentUid() > 0 }?.let(::FormHash)

    override fun load(): ProfilePage? = storedProfile(
        uid = currentUid(),
        snapshot = prefs.getString(UserStore.PROFILE_KEY, null),
        string = { prefs.getString(it, null) },
        number = { prefs.getInt(it, 0) },
    )

    @SuppressLint("UseKtx")
    override fun clear() {
        val changed = prefs.contains("uid")
        // Authentication cookies share this preference file and belong to CookieStore.
        prefs.edit().apply {
            UserStore.legacyKeys.forEach { remove(it) }
            remove(UserStore.PROFILE_KEY)
            remove("uid")
            remove("formHash")
            apply()
        }
        if (changed) UserStore.accountChanged()
    }
}
