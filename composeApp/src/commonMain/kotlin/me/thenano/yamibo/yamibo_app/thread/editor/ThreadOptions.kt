package me.thenano.yamibo.yamibo_app.thread.editor

import androidx.compose.runtime.*
import io.github.littlesurvival.dto.payload.TextPoll
import io.github.littlesurvival.dto.payload.ThreadSortSelection
import io.github.littlesurvival.dto.payload.ThreadSortValue
import io.github.littlesurvival.dto.response.NewThreadComposeResponse
import io.github.littlesurvival.dto.value.ForumFilterTypeId
import io.github.littlesurvival.dto.value.ThreadSortId
import me.thenano.yamibo.yamibo_app.i18n.i18n

internal val NewThreadComposeResponse.availableTypes get() = threadTypes.filter {
    !it.moderatorOnly || viewer.isModerator == true || viewer.isAdmin == true
}

internal val NewThreadComposeResponse.availableSorts get() =
    if (modes.sorted?.allowed == true) threadSorts.orEmpty().filter { it.supported == true } else emptyList()

/** Selections from the current compose form. Keep scalar fields as typed, including the string "0". */
internal class ThreadOptions {
    var typeId by mutableStateOf<ForumFilterTypeId?>(null)
    var readPermission by mutableStateOf<Int?>(null)
    var sortId by mutableStateOf<ThreadSortId?>(null)
    val fields = mutableStateMapOf<String, String>()
    var tags by mutableStateOf("")
    var price by mutableStateOf("")
    var notify by mutableStateOf<Boolean?>(null)
    var hiddenReplies by mutableStateOf<Boolean?>(null)
    var reverse by mutableStateOf<Boolean?>(null)
    var pollText by mutableStateOf("")
    var maxChoices by mutableStateOf("1")
    var expiration by mutableStateOf("0")
    var afterVoting by mutableStateOf(false)
    var publicVoters by mutableStateOf(false)
    private val options get() = pollText.lines().map { it.trim() }.filter { it.isNotEmpty() }

    val changed get() = typeId != null || readPermission != null || sortId != null || tags.isNotEmpty() ||
        price.isNotEmpty() || notify != null || hiddenReplies != null || reverse != null || pollText.isNotEmpty() ||
        maxChoices != "1" || expiration != "0" || afterVoting || publicVoters

    fun selectSort(id: ThreadSortId?) {
        if (id != sortId) fields.clear()
        sortId = id
    }

    /** Never silently drop a previously requested access restriction after a form refresh. */
    fun lostPermission(form: NewThreadComposeResponse, poll: Boolean): Boolean =
        typeId != null && form.availableTypes.isEmpty() ||
            readPermission != null && (!form.readPermission.allowSet || form.readPermission.options.isEmpty()) ||
            !poll && sortId != null && form.availableSorts.isEmpty() ||
            !poll && price.isNotBlank() && (form.editor.maxPrice ?: 0) <= 0 ||
            tags.isNotBlank() && form.allowPostTag != true

    fun clearUnavailable(form: NewThreadComposeResponse, poll: Boolean) {
        if (form.availableTypes.isEmpty()) typeId = null
        if (!form.readPermission.allowSet || form.readPermission.options.isEmpty()) readPermission = null
        if (!poll && form.availableSorts.isEmpty()) selectSort(null)
        if (!poll && (form.editor.maxPrice ?: 0) <= 0) price = ""
        if (form.allowPostTag != true) tags = ""
    }

    fun validate(form: NewThreadComposeResponse, poll: Boolean): String? {
        if (lostPermission(form, poll)) return i18n("部分發表設定已無法使用，請確認閱讀權限和售價")
        if (typeId == null && form.threadTypeRequired || typeId != null && form.availableTypes.none { it.typeId == typeId }) {
            return i18n("請選擇主題分類")
        }
        if (readPermission != null && (!form.readPermission.allowSet || form.readPermission.options.none { it.readAccess == readPermission })) {
            return i18n("請重新選擇閱讀權限")
        }
        if (poll) {
            if (!form.modes.poll.allowed) return i18n("此版面不允許發起投票")
            val choices = options
            val min = form.poll.minOptions.coerceAtLeast(2)
            val max = minOf(form.poll.maxOptions, form.limits.maxPollOptions)
            if (choices.size !in min..max) return i18n("請填寫 {} 至 {} 個投票選項", min, max)
            val allowed = minOf(choices.size, form.poll.maxChoices)
            if ((maxChoices.toIntOrNull() ?: -1) !in 0..allowed) return i18n("最多可選 {} 項", allowed)
            if ((expiration.toIntOrNull() ?: -1) !in 0..form.poll.maxExpiration) return i18n("投票期限最多 {} 天", form.poll.maxExpiration)
            return null
        }

        val sort = form.availableSorts.firstOrNull { it.sortId == sortId }
        if (sortId != null && sort == null || sort == null && (form.threadSortRequired == true || !form.modes.normal.allowed)) {
            return if (form.availableSorts.isEmpty()) i18n("此版面需要使用網頁編輯器") else i18n("請選擇分類資訊")
        }
        for (field in sort?.fields.orEmpty()) {
            val text = fields[field.identifier].orEmpty()
            if (text.isBlank()) {
                if (field.required) return i18n("請填寫「{}」", field.title)
                continue
            }
            if (field.maxBytes > 0 && text.encodeToByteArray().size > field.maxBytes) {
                return i18n("「{}」不得超過 {} 位元組", field.title, field.maxBytes)
            }
            if (field.choices.isNotEmpty() && field.choices.none { it.value == text }) {
                return i18n("請重新選擇「{}」", field.title)
            }
            if (field.type == "number") {
                val number = text.toLongOrNull()
                if (number == null || number !in (field.min ?: Long.MIN_VALUE)..(field.max ?: Long.MAX_VALUE)) {
                    return i18n("請檢查「{}」的數值範圍", field.title)
                }
            }
        }
        if (price.isNotEmpty() && (price.toIntOrNull() ?: -1) !in 0..minOf(form.editor.maxPrice ?: 0, 32767)) {
            return i18n("請檢查帖子售價")
        }
        return null
    }

    fun sort(form: NewThreadComposeResponse): ThreadSortSelection? {
        val selected = form.availableSorts.firstOrNull { it.sortId == sortId } ?: return null
        return ThreadSortSelection(selected.sortId, selected.fields.mapNotNull { field ->
            fields[field.identifier]?.let { ThreadSortValue(field.identifier, it) }
        })
    }

    fun poll() = TextPoll(options, maxChoices.toInt(), expiration.toInt(), afterVoting, publicVoters)
}
