package me.thenano.yamibo.yamibo_app.userspace.blog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.dto.model.BlogClassSelection
import io.github.littlesurvival.dto.model.BlogPrivacy
import io.github.littlesurvival.dto.payload.CreateBlogPayload
import io.github.littlesurvival.dto.payload.UpdateBlogPayload
import io.github.littlesurvival.dto.response.BlogFormResponse
import io.github.littlesurvival.dto.value.BlogCategoryId
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.userspace.blog.components.*
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView

/** The source, readers, password and form hash must not be restored into another session. */
class IBlogEditorScreen(
    private val blogId: BlogId? = null,
    private val initialClass: BlogClassId? = null,
    private val onSaved: () -> Unit = {},
) : Navigatable {
    override val id = buildId(blogId?.value)

    @Composable
    override fun Content() {
        val repository = LocalBlogRepository.current
        val navigator = LocalNavigator.current
        SpacePage(if (blogId == null) i18n("寫日誌") else i18n("編輯日誌")) {
            SpaceLoad(request = { repository.fetchBlogForm(blogId) }) { form ->
                BlogEditor(form, initialClass) {
                    onSaved()
                    if (navigator.currentScreen === this@IBlogEditorScreen) navigator.pop()
                }
            }
        }
    }
}

@Composable
private fun BlogEditor(form: BlogFormResponse, initialClass: BlogClassId?, onSaved: () -> Unit) {
    val repository = LocalBlogRepository.current
    val userSpace = LocalUserSpaceRepository.current
    val feedback = LocalAppFeedbackController.current
    val navigator = LocalNavigator.current
    val action = rememberSpaceSubmission()
    val source = form.blog
    val editing = source.blogId.value > 0
    var subject by remember { mutableStateOf(source.subject) }
    var message by remember { mutableStateOf(source.message) }
    var tags by remember { mutableStateOf(source.tags.joinToString("，")) }
    var classId by remember {
        mutableStateOf(initialClass?.takeIf { id ->
            !editing && id.value in 1..65535 && form.classes.any { it.classId == id }
        } ?: source.classId)
    }
    var categoryId by remember { mutableStateOf(source.categoryId) }
    var privacy by remember { mutableStateOf<Int?>(null) }
    var readers by remember { mutableStateOf(source.targetNames.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var noReply by remember { mutableStateOf(source.noReply) }
    var plainText by remember { mutableStateOf<Boolean?>(null) }
    var makeFeed by remember { mutableStateOf<Boolean?>(null) }
    var hot by remember { mutableStateOf("") }
    val challenge = form.verification?.let { it.requiresCaptcha == true || it.requiresQuestion == true } == true
    val needsWebsite = challenge || !editing && form.canChangePrivacy != true
    val allowed = !action.busy && !needsWebsite
    val changedTags = tags.takeIf { it != source.tags.joinToString("，") }
        ?.split(',', '，')?.map(String::trim)?.filter(String::isNotEmpty)?.distinct()
    val changedClass = classId.takeIf { !editing || it != source.classId }?.let { BlogClassSelection.Existing(it) }
    val changedCategory = categoryId.takeIf { it != source.categoryId || !editing && it.value > 0 }
    val changedTitle = subject.takeIf { it != source.subject }
    val changedText = message.takeIf { it != source.message || plainText == true }
    val changedReplies = noReply.takeIf { it != source.noReply }
    val changed = changedClass != null || changedCategory != null || changedTags != null ||
        changedTitle != null || changedText != null || changedReplies != null || privacy != null ||
        plainText != null || makeFeed != null || hot.isNotEmpty()
    val invalid = when {
        !editing && privacy == null -> i18n("請先選擇可見範圍。")
        privacy == 2 && readers.readerNames().isEmpty() -> i18n("請填寫讀者帳號。")
        privacy == 4 && (password.isBlank() || password == "0" || password.trim() != password ||
            password.count { !it.isLowSurrogate() } > 10) -> i18n("密碼限 1 至 10 字，首尾不能有空格，也不能只填 0。")
        message.isBlank() && (!editing || changedText != null) -> i18n("請填寫日誌內容。")
        changedTags != null && changedTags.size > 5 -> i18n("標籤最多 5 個。")
        form.maxSubject > 0 && subject.count { !it.isLowSurrogate() } > form.maxSubject ->
            i18n("標題最多 {} 字。", form.maxSubject)
        form.categoryRequired == true && categoryId.value == 0 -> i18n("請選擇站方分類。")
        hot.isNotEmpty() && hot.toIntOrNull()?.let { it in 0..16_777_215 } != true -> i18n("請輸入有效的熱度。")
        else -> null
    }
    fun save() {
        action.submit(request = {
            val audience = when (privacy) {
                0 -> BlogPrivacy.Public
                1 -> BlogPrivacy.Friends
                2 -> BlogPrivacy.Readers(readers.readerNames())
                3 -> BlogPrivacy.Private
                4 -> BlogPrivacy.Password(password)
                else -> null
            }
            if (editing) {
                repository.updateBlog(
                    source.blogId,
                    UpdateBlogPayload(
                        form.formHash, subject = changedTitle, message = changedText, privacy = audience,
                        classSelection = changedClass, categoryId = changedCategory, noReply = changedReplies,
                        tags = changedTags, plainText = plainText, makeFeed = makeFeed, hot = hot.toIntOrNull(),
                    ),
                )
            } else {
                repository.createBlog(
                    CreateBlogPayload(
                        form.formHash, message, requireNotNull(audience), subject = subject.takeIf { it.isNotBlank() },
                        classSelection = changedClass, categoryId = changedCategory, noReply = noReply,
                        tags = changedTags, plainText = plainText, makeFeed = makeFeed, hot = hot.toIntOrNull(),
                    ),
                )
            }
        }) {
            userSpace.clearBlogPages()
            feedback.post(when {
                it.moderated == true -> i18n("日誌已送出，等待審核。")
                !editing && it.blogId == null -> i18n("已送出，請在日誌清單確認。")
                else -> i18n("日誌已儲存")
            })
            onSaved()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (needsWebsite) {
            Text(
                if (challenge) i18n("此日誌需要網站驗證，請到網頁完成。返回時會保留本頁草稿。")
                else i18n("目前無法選擇日誌的可見範圍，請到網站發表。"),
            )
            YamiboActionChip(i18n("開啟網站編輯器"), {
                val suffix = if (editing) "&blogid=${source.blogId.value}" else ""
                navigator.navigate(IPlatformWebView(normalizeYamiboUrl("home.php?mod=spacecp&ac=blog$suffix"), i18n("日誌")))
            })
        }
        SpaceInput(i18n("標題"), subject, !action.busy) { subject = it }
        SpaceInput(i18n("日誌原文"), message, !action.busy, lines = 8) { message = it }
        SpaceInput(i18n("標籤，以逗號分隔，最多 5 個"), tags, !action.busy) { tags = it }
        Text(i18n("分類與顯示"), fontWeight = FontWeight.SemiBold)
        SpaceChoice(
            i18n("個人分類"),
            (listOf(BlogClassId(0)) + form.classes.map { it.classId }.filter { it.value in 1..65535 }).distinct(),
            classId, allowed,
            label = { id -> form.classes.firstOrNull { it.classId == id }?.name ?: i18n("未分類") },
        ) { classId = it }
        if (form.categoryEnabled == true || form.categories.isNotEmpty()) {
            val options = form.categories.map { it.categoryId }
            SpaceChoice(
                i18n("站方分類"),
                if (form.categoryRequired == true) options else (listOf(BlogCategoryId(0)) + options).distinct(),
                categoryId, allowed,
                label = { id -> form.categories.firstOrNull { it.categoryId == id }?.name ?: i18n("未分類") },
            ) { categoryId = it }
        }
        if (form.canChangePrivacy == true) {
            SpacePrivacy(
                editing, source.friend, privacy, { privacy = it }, readers, { readers = it },
                password, { password = it }, allowed,
            )
        }
        SpaceChoice(
            i18n("留言"), listOf(false, true), noReply, allowed,
            label = { if (it) i18n("關閉") else i18n("開放") },
        ) { noReply = it }
        SpaceChoice(
            i18n("內文格式"),
            if (form.allowHtml == true) listOf(null, true, false) else listOf(null, true),
            plainText, allowed,
            label = { when (it) {
                true -> i18n("純文字")
                false -> i18n("HTML")
                null -> i18n("沿用預設")
            } },
        ) { plainText = it }
        SpaceChoice(
            i18n("發佈動態"), listOf(null, true, false), makeFeed, allowed,
            label = { when (it) {
                true -> i18n("發佈")
                false -> i18n("不發佈")
                null -> i18n("沿用預設")
            } },
        ) { makeFeed = it }
        if (form.viewer.isAdmin == true) {
            SpaceInput(i18n("熱度（選填）"), hot, allowed) { hot = it }
        }
        if (!needsWebsite && invalid != null) Text(invalid, color = YamiboTheme.colors.textOnBackground)
        action.error?.let { Text(it, color = YamiboTheme.colors.redAccent) }
        YamiboPrimaryButton(
            if (editing) i18n("儲存變更") else i18n("發表日誌"),
            i18n("儲存中…"), allowed && invalid == null && changed, action.busy, afterKeyboardDismiss { save() },
            modifier = Modifier.fillMaxWidth(), fillContentWidth = true,
        )
    }
}
