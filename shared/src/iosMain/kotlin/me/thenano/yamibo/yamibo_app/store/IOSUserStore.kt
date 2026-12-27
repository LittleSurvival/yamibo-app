package me.thenano.yamibo.yamibo_app.store

import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.auth.storedProfile
import platform.Foundation.NSUserDefaults

class IOSUserStore : UserStore {
    private val defaults = NSUserDefaults.standardUserDefaults

    override fun save(userInfo: ProfilePage, formHash: FormHash) {
        val uid = userInfo.user.uid.value
        val changed = currentUid() != uid
        val snapshot = UserStore.profileJson.encodeToString(ProfilePage.serializer(), userInfo)
        defaults.removeObjectForKey("formHash")
        defaults.setObject(snapshot, forKey = UserStore.PROFILE_KEY)
        defaults.setInteger(uid.toLong(), forKey = "uid")
        defaults.setObject(formHash.value, forKey = "formHash")
        UserStore.legacyKeys.forEach { defaults.removeObjectForKey(it) }
        if (changed) UserStore.accountChanged()
    }

    override fun currentUid(): Int = defaults.integerForKey("uid").toInt().coerceAtLeast(0)

    override fun currentFormHash(): FormHash? = defaults.stringForKey("formHash")
        ?.takeIf { it.isNotBlank() && currentUid() > 0 }?.let(::FormHash)

    override fun load(): ProfilePage? = storedProfile(
        uid = currentUid(),
        snapshot = defaults.stringForKey(UserStore.PROFILE_KEY),
        string = { defaults.stringForKey(it) },
        number = { defaults.integerForKey(it).toInt() },
    )

    override fun clear() {
        val changed = defaults.objectForKey("uid") != null
        defaults.removeObjectForKey("formHash")
        defaults.removeObjectForKey("uid")
        defaults.removeObjectForKey(UserStore.PROFILE_KEY)
        UserStore.legacyKeys.forEach { defaults.removeObjectForKey(it) }
        if (changed) UserStore.accountChanged()
    }
}
