package me.thenano.yamibo.yamibo_app.thread.editor

import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.payload.EditPostPayload
import io.github.littlesurvival.dto.payload.NewThreadPayload
import io.github.littlesurvival.dto.payload.ReplyPayload
import io.github.littlesurvival.dto.query.EditPostQuery
import io.github.littlesurvival.dto.query.NewThreadQuery
import io.github.littlesurvival.dto.query.ReplyQuery
import io.github.littlesurvival.dto.response.EditPostComposeResponse
import io.github.littlesurvival.dto.response.EditPostSource
import io.github.littlesurvival.dto.response.NewThreadComposeResponse
import io.github.littlesurvival.dto.response.ReplyComposeResponse
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.thread.isReadable
import me.thenano.yamibo.yamibo_app.thread.editor.components.PostingVerification

internal fun String.postLength() = length - count { it.isLowSurrogate() }

/** Compose state for one in-memory editor. The SDK forms remain the authority for options and credentials. */
internal class ForumEditorState(val target: IForumEditorScreen, val uid: Int) {
    var fid by mutableStateOf(target.fid)
        private set
    var thread by mutableStateOf<NewThreadComposeResponse?>(null)
        private set
    var reply by mutableStateOf<ReplyComposeResponse?>(null)
        private set
    var edit by mutableStateOf<EditPostComposeResponse?>(null)
        private set
    var verification by mutableStateOf(PostingVerification(null))
        private set
    var poll by mutableStateOf(target.poll)
    var subject by mutableStateOf("")
    var message by mutableStateOf(TextFieldValue())
    var signature by mutableStateOf(false)
    var anonymous by mutableStateOf<Boolean?>(null)
    var bbCodeOff by mutableStateOf<Boolean?>(null)
    var smileyOff by mutableStateOf<Boolean?>(null)
    var parseUrlOff by mutableStateOf<Boolean?>(null)
    var busy by mutableStateOf(false)
    var newerSource by mutableStateOf<EditPostSource?>(null)
        private set
    val options = ThreadOptions()
    val files = EditorAttachments()
    val editor get() = requireNotNull(thread?.editor ?: reply?.editor ?: edit?.editor)
    val limits get() = requireNotNull(thread?.attachments ?: reply?.attachments ?: edit?.attachments)
    val hash get() = requireNotNull(thread?.formHash ?: reply?.formHash ?: edit?.formHash)
    val dirty get() = subject != edit?.post?.subject.orEmpty() || message.text != edit?.post?.message.orEmpty() ||
        signature || anonymous != null || bbCodeOff != null || smileyOff != null || parseUrlOff != null ||
        options.changed || files.changed
    val canInsertCode get() = editor.allowBbCode && edit?.post?.bbCodeOff != true && bbCodeOff != true
    val canInsertSmiley get() = editor.allowSmilies && edit?.post?.smileyOff != true && smileyOff != true

    fun insert(prefix: String, suffix: String = "") {
        val selection = message.selection
        val text = message.text
        val selected = if (suffix.isEmpty()) "" else text.substring(selection.min, selection.max)
        val updated = text.replaceRange(selection.min, selection.max, prefix + selected + suffix)
        message = TextFieldValue(updated, TextRange(selection.min + prefix.length + selected.length))
    }

    /** Deep links have no trusted floor permissions. Never request private source on canEdit alone. */
    suspend fun load(repository: ThreadRepository): YamiboResult<*> {
        val tid = target.tid
        val pid = target.editPid ?: target.quotePid
        var source = target.source
        if (uid <= 0) return YamiboResult.Failure(i18n("請先登入"))
        if (tid != null && (fid == null || pid != null && source == null)) {
            val result = if (pid != null) repository.fetchFindPost(tid, pid) else repository.fetchThread(tid)
            if (result !is YamiboResult.Success) return result
            val page = result.value
            if (page.viewer.uid.value != uid || fid != null && page.thread.fid != fid) return changedAccount()
            fid = page.thread.fid
            source = page.posts.find { it.pid == pid }
            if (target.editPid == null && !page.permissions.canReplyThread) return YamiboResult.Failure(i18n("目前無法回覆"))
        }
        val forumId = fid ?: return YamiboResult.Failure(i18n("請求參數無效"))
        if (pid != null && (source?.pid != pid || source.tid != tid)) return YamiboResult.Failure(i18n("請求參數無效"))
        val result = when {
            tid == null -> repository.fetchNewThreadForm(NewThreadQuery(forumId, poll))
            target.editPid != null -> {
                if (source?.permissions?.canEdit != true || source.permissions.canGetEditForm != true) {
                    return YamiboResult.Failure(i18n("此帖子需要使用網頁編輯器"))
                }
                repository.fetchEditForm(EditPostQuery(forumId, tid, target.editPid))
            }
            else -> {
                if (target.quotePid != null && (source == null || source.isFirst || !source.isReadable() || !source.permissions.canReply)) {
                    return YamiboResult.Failure(i18n("目前無法引用此樓層"))
                }
                repository.fetchReplyForm(ReplyQuery(forumId, tid, target.quotePid))
            }
        }
        if (result !is YamiboResult.Success) return result
        when (val form = result.value) {
            is NewThreadComposeResponse -> {
                if (!form.viewer.isLoggedIn || form.viewer.uid.value != uid) return changedAccount()
                thread = form
            }
            is ReplyComposeResponse -> {
                if (!form.viewer.isLoggedIn || form.viewer.uid.value != uid) return changedAccount()
                reply = form
            }
            is EditPostComposeResponse -> {
                if (form.viewer.uid.value != uid) return changedAccount()
                val previous = edit
                if (previous != null && previous.post != form.post) {
                    newerSource = form.post
                    return YamiboResult.Failure(i18n("原帖已變更，請確認最新內容後再編輯"))
                }
                if (previous == null) {
                    subject = form.post.subject
                    message = TextFieldValue(form.post.message)
                }
                edit = form
            }
            else -> return YamiboResult.Failure(i18n("請求參數無效"))
        }
        if (hash.value.isBlank()) return changedAccount()
        verification = PostingVerification(thread?.captcha ?: reply?.captcha)
        files.onForm(limits)
        return result
    }

    private fun changedAccount() = YamiboResult.Failure(i18n("登入帳號已變更，請重新整理"))

    fun validationError(): String? {
        if (anonymous == true && editor.allowAnonymous != true) return i18n("目前無法匿名發表，請確認是否以帳號發表")
        val newThread = thread
        if (newThread != null) {
            val rules = newThread.limits
            if (subject.isBlank() || subject.postLength() !in rules.minSubject..rules.maxSubject) {
                return i18n("標題長度須為 {} 至 {} 字", rules.minSubject, rules.maxSubject)
            }
            options.validate(newThread, poll)?.let { return it }
        } else if (edit?.post?.isFirst == true && subject.isBlank()) {
            return i18n("請輸入標題")
        }
        val minimum = newThread?.limits?.minPost ?: reply?.limits?.minPost ?: edit?.limits?.minPost ?: 0
        val maximum = newThread?.limits?.maxPost ?: reply?.limits?.maxPost ?: edit?.limits?.maxPost ?: 0
        val body = message.text.withoutFiles(files.removed)
        val length = body.postLength()
        if (!(poll || edit?.poll != null) || length > 0) {
            if (body.isBlank() || length < minimum) return i18n("正文至少需要 {} 字", minimum.coerceAtLeast(1))
        }
        if (maximum > 0 && length > maximum) return i18n("正文最多可輸入 {} 字", maximum)
        files.validationError(limits, body, editor)?.let { return it }
        if (!verification.ready) return i18n("請完成驗證後再發布")
        return null
    }

    suspend fun submit(repository: ThreadRepository, draft: Boolean): YamiboResult<*> {
        val text = message.text.withoutFiles(files.removed)
        val attachments = files.changes(text)
        val editing = edit
        if (editing != null) {
            return repository.editPost(
                EditPostQuery(editing.thread.fid, editing.thread.tid, editing.post.pid),
                EditPostPayload(
                    formHash = hash,
                    message = text,
                    subject = subject.takeIf { it != editing.post.subject },
                    attachments = attachments,
                    removeAids = files.removed.toList().ifEmpty { null },
                ),
            )
        }
        val answering = reply
        if (answering != null) {
            return repository.replyToThread(
                ReplyQuery(answering.thread.fid, answering.thread.tid, target.quotePid),
                ReplyPayload(
                    formHash = hash,
                    message = text,
                    useSignature = signature,
                    isAnonymous = anonymous.takeIf { editor.allowAnonymous == true },
                    bbCodeOff = bbCodeOff.takeIf { editor.allowBbCode },
                    smileyOff = smileyOff.takeIf { editor.allowSmilies },
                    parseUrlOff = parseUrlOff,
                    verification = verification.verification(),
                    attachments = attachments,
                ),
            )
        }
        val form = requireNotNull(thread)
        require(!draft || form.draft?.allowSave == true)
        return repository.createThread(
            NewThreadQuery(form.forum.fid, poll),
            NewThreadPayload(
                formHash = hash,
                subject = subject,
                message = text,
                typeId = options.typeId,
                readPermission = options.readPermission,
                useSignature = signature,
                isAnonymous = anonymous.takeIf { editor.allowAnonymous == true },
                hiddenReplies = options.hiddenReplies,
                reverseOrder = options.reverse,
                allowNoticeAuthor = options.notify,
                bbCodeOff = bbCodeOff.takeIf { editor.allowBbCode },
                smileyOff = smileyOff.takeIf { editor.allowSmilies },
                parseUrlOff = parseUrlOff,
                verification = verification.verification(),
                saveDraft = true.takeIf { draft },
                tags = options.tags.takeIf { form.allowPostTag == true && it.isNotBlank() },
                price = options.price.toIntOrNull()?.takeIf { !poll && (form.editor.maxPrice ?: 0) > 0 },
                poll = if (poll) options.poll() else null,
                threadSort = if (poll) null else options.sort(form),
                attachments = attachments,
            ),
        )
    }
}
