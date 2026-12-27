package me.thenano.yamibo.yamibo_app.userspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.page.ProfilePage
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlRenderer

@Composable
internal fun UserSpaceProfileHeader(
    profile: ProfilePage,
    isSelf: Boolean,
    onNavigateSection: (UserSpaceSection, UserSpaceSubPage) -> Unit,
    onOpenMessageCenter: () -> Unit,
    onOpenPrivateMessage: () -> Unit,
    onAddFriend: (ProfilePage) -> Unit,
    onOpenWebView: (String, String) -> Unit,
) {
    val colors = YamiboTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(174.dp)
                .background(colors.brownPrimary.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                UserAvatar(profile.user.avatarUrl, size = 64)
                Spacer(Modifier.height(10.dp))
                Text(
                    profile.user.name,
                    color = colors.textOnBackground,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        StatPanel(profile)
        ActionGrid(isSelf, profile, onNavigateSection, onOpenMessageCenter, onOpenPrivateMessage, onAddFriend)
        if (profile.profile.signatureHtml.isNotBlank()) {
            ProfileSignatureCard(profile.profile.signatureHtml)
        }
        ProfileInfoTable(profile, onOpenHomepage = { url -> onOpenWebView(i18n("個人主頁"), url) })
    }
}

@Composable
private fun StatPanel(profile: ProfilePage) {
    fun credit(vararg titles: String) = profile.profile.extendedCredits.firstOrNull { it.title.trim() in titles }?.value
    val points = credit("積分", "积分")
    val partner = credit("對象", "对象")
    val colors = YamiboTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).offset(y = (-24).dp),
        shape = RoundedCornerShape(5.dp),
        color = colors.creamSurface,
        border = BorderStroke(0.5.dp, colors.brownLight.copy(alpha = 0.45f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            ProfileStat(i18n("總積分"), profile.profile.credits.toString(), Modifier.weight(1f))
            ProfileStat(i18n("積分"), points?.let { i18n("{} 點", it.toString()) } ?: "-", Modifier.weight(1f))
            ProfileStat(i18n("對象"), partner?.toString() ?: "-", Modifier.weight(1f))
        }
    }
}

@Composable
private fun ProfileStat(label: String, value: String, modifier: Modifier) {
    val colors = YamiboTheme.colors
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = colors.textDark, fontSize = 18.sp)
        Text(label, color = colors.brownPrimary.copy(alpha = 0.55f), fontSize = 11.sp)
    }
}

private data class SpaceAction(
    val label: String,
    val onClick: () -> Unit,
)

@Composable
private fun ActionGrid(
    isSelf: Boolean,
    profile: ProfilePage,
    onNavigateSection: (UserSpaceSection, UserSpaceSubPage) -> Unit,
    onOpenMessageCenter: () -> Unit,
    onOpenPrivateMessage: () -> Unit,
    onAddFriend: (ProfilePage) -> Unit,
) {
    val canInteract = profile.viewer.isLoggedIn && !profile.permissions.isSelf
    val actions = if (isSelf) {
        listOf(
            SpaceAction(i18n("我的主題")) { onNavigateSection(UserSpaceSection.Threads, UserSpaceSubPage.Threads) },
            SpaceAction(i18n("我的日志")) { onNavigateSection(UserSpaceSection.Blogs, UserSpaceSubPage.FriendBlogs) },
            SpaceAction(i18n("我的好友")) { onNavigateSection(UserSpaceSection.Friends, UserSpaceSubPage.Friends) },
            SpaceAction(i18n("消息提醒"), onOpenMessageCenter),
        )
    } else {
        listOfNotNull(
            SpaceAction(i18n("Ta的主題")) { onNavigateSection(UserSpaceSection.Threads, UserSpaceSubPage.Threads) },
            SpaceAction(i18n("Ta的日志")) { onNavigateSection(UserSpaceSection.Blogs, UserSpaceSubPage.MyBlogs) },
            SpaceAction(i18n("Ta的回覆")) { onNavigateSection(UserSpaceSection.Threads, UserSpaceSubPage.Replies) },
            if (canInteract && !profile.permissions.isFriend) SpaceAction(i18n("加為好友")) { onAddFriend(profile) } else null,
            if (canInteract && profile.permissions.canSendPrivateMessage) SpaceAction(i18n("發消息"), onOpenPrivateMessage) else null,
        )
    }
    val colors = YamiboTheme.colors
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).offset(y = (-12).dp),
        shape = RoundedCornerShape(6.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
        border = BorderStroke(0.5.dp, colors.brownLight.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            actions.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { action ->
                        Surface(
                            onClick = action.onClick,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp),
                            color = colors.creamBackground,
                        ) {
                            Text(
                                text = action.label,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                color = colors.textOnBackground,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileSignatureCard(signatureHtml: String) {
    val colors = YamiboTheme.colors
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(6.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
        border = BorderStroke(0.5.dp, colors.brownLight.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(i18n("個人簽名"), color = colors.textStrong, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            HtmlRenderer(html = signatureHtml, modifier = Modifier.fillMaxWidth())
        }
    }
}

private data class ProfileInfoRow(
    val label: String,
    val value: String,
    val url: String? = null,
)

@Composable
private fun ProfileInfoTable(profile: ProfilePage, onOpenHomepage: (String) -> Unit) {
    val fields = profile.profileFields.associate { it.id to it.valueText.trim() }
    fun field(id: String) = fields[id]?.takeUnless { it.isBlank() || it == "-" }
    val birthplace = field("birthplace") ?: listOfNotNull(
        field("birthprovince"), field("birthcity"), field("birthdist"), field("birthcommunity"),
    ).joinToString(" ").ifBlank { null }
    val homepage = field("site")?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    val rows = listOfNotNull(
        ProfileInfoRow("UID", profile.user.uid.value.toString()),
        ProfileInfoRow(i18n("用戶組"), profile.profile.group.title),
        profile.profile.group.adminGroup.takeIf { it.isNotBlank() }?.let { ProfileInfoRow(i18n("管理組"), it) },
        ProfileInfoRow(i18n("性別"), field("gender") ?: "-"),
        ProfileInfoRow(i18n("生日"), field("birthday") ?: "-"),
        birthplace?.let { ProfileInfoRow(i18n("出生地"), it) },
        field("education")?.let { ProfileInfoRow(i18n("學歷"), it) },
        profile.profile.customTitle.takeIf { it.isNotBlank() }?.let { ProfileInfoRow(i18n("自定義頭銜"), it) },
        homepage?.let { ProfileInfoRow(i18n("個人主頁"), it, it) },
        ProfileInfoRow(i18n("在線時間"), i18n("{} 小時", profile.stats.onlineHours.toString())),
        ProfileInfoRow(i18n("注冊時間"), profile.activity.registered.text.ifBlank { "-" }),
        ProfileInfoRow(i18n("最後訪問"), profile.activity.lastVisit.text.ifBlank { "-" }),
    )
    val colors = YamiboTheme.colors
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(6.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
        border = BorderStroke(0.5.dp, colors.brownLight.copy(alpha = 0.4f)),
        elevation = CardDefaults.cardElevation(0.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(i18n("個人資料"), color = colors.textStrong, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            rows.forEach { row ->
                val url = row.url
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, modifier = Modifier.weight(1f), color = colors.textDark, fontSize = 14.sp)
                    Text(
                        text = row.value,
                        modifier = if (url == null) Modifier else Modifier.clickable { onOpenHomepage(url) },
                        color = if (url == null) colors.brownPrimary.copy(alpha = 0.75f) else colors.orangeAccent,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
            }
        }
    }
}
