package me.thenano.yamibo.yamibo_app.store.auth

import io.github.littlesurvival.dto.model.TimeInfo
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.model.Viewer
import io.github.littlesurvival.dto.page.ProfileActivity
import io.github.littlesurvival.dto.page.ProfileDetails
import io.github.littlesurvival.dto.page.ProfileGroup
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.page.ProfilePermissions
import io.github.littlesurvival.dto.page.ProfileStats
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json

interface UserStore {
    val prefName: String
        get() = "session_store"

    fun load(): ProfilePage?
    fun currentUid(): Int
    fun currentFormHash(): FormHash?
    fun save(userInfo: ProfilePage, formHash: FormHash)
    fun clear()

    companion object {
        private val changes = MutableStateFlow(0L)
        val accountRevisions = changes.asStateFlow()
        val accountRevision: Long get() = changes.value
        internal fun accountChanged() = changes.update { it + 1 }

        internal const val PROFILE_KEY = "session_profile_v2"
        internal val profileJson = Json { ignoreUnknownKeys = true }
        internal val legacyKeys = listOf(
            "username", "userGroup", "points", "partner", "totalPoints", "avatarUrl", "avatarBackgroundUrl",
            "gender", "birthday", "onlineHours", "registerTime", "lastVisit",
        )
    }
}

/** Read the SDK snapshot, or restore the account saved by tag 14 until the next successful refresh. */
internal fun storedProfile(
    uid: Int,
    snapshot: String?,
    string: (String) -> String?,
    number: (String) -> Int,
): ProfilePage? {
    if (uid <= 0) return null
    if (snapshot != null) {
        return try {
            UserStore.profileJson.decodeFromString(ProfilePage.serializer(), snapshot)
                .takeIf { it.user.uid.value == uid && it.viewer.uid == it.user.uid }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    // The old store only kept the values shown on the account card. Never grant permissions
    // from this local snapshot or clear the UID that owns existing offline downloads.
    val user = User(UserId(uid), string("username") ?: return null, string("avatarUrl"))
    return ProfilePage(
        viewer = Viewer(user.uid, user.name, groupId = 0, isLoggedIn = true),
        user = user,
        profile = ProfileDetails(
            customTitle = "",
            signatureHtml = "",
            credits = number("totalPoints"),
            extendedCredits = emptyList(),
            group = ProfileGroup(0, string("userGroup").orEmpty(), ""),
        ),
        stats = ProfileStats(0, 0, 0, 0, onlineHours = number("onlineHours")),
        activity = ProfileActivity(
            registered = TimeInfo(string("registerTime").orEmpty()),
            lastVisit = TimeInfo(string("lastVisit").orEmpty()),
            lastActivity = TimeInfo(""),
            lastPost = TimeInfo(""),
        ),
        permissions = ProfilePermissions(canSendPrivateMessage = false, isFriend = false, isSelf = true),
    )
}
