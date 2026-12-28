package me.thenano.yamibo.yamibo_app.repository.forum

import com.fleeksoft.ksoup.Ksoup
import io.github.littlesurvival.YamiboRoute
import io.github.littlesurvival.dto.page.Poll
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.fetch.FetchFactory
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.factory.HttpClientFactory
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageAttribute

/** Optional metadata absent from yamibo-api DTOs. Missing data is unknown, never zero. */
data class MessageTabUnread(val messages: Boolean? = null, val notices: Boolean? = null)

object ForumSupplementalMetadata {
    /** The SDK removes the poll from contentHtml. Desktop poll cells also expose the original image. */
    suspend fun pollImages(tid: ThreadId, pid: PostId, poll: Poll, cookie: String): List<String?> =
        withContext(Dispatchers.Default) {
            val html = fetchHtml(YamiboRoute.Thread(tid).build(), cookie, desktop = true, allowGuest = true)
                ?: return@withContext emptyList()
            parsePollImages(html, pid, poll)
        }

    suspend fun ratingRemaining(tid: ThreadId, pid: PostId, cookie: String): Int? =
        fetchHtml(YamiboRoute.RatePopout(tid, pid).build(), cookie, desktop = true)?.let(::parseRatingRemaining)

    suspend fun messageUnread(cookie: String): MessageTabUnread? = fetchHtml(
        YamiboRoute.UserSpace.Notification(YamiboRoute.UserSpace.NotificationType.MyMessage, 1).build(),
        cookie,
    )?.let(::parseMessageTabUnread)

    private suspend fun fetchHtml(
        url: String, cookie: String, desktop: Boolean = false, allowGuest: Boolean = false,
    ): String? = withContext(Dispatchers.Default) {
        if (cookie.isBlank() && !allowGuest) return@withContext null
        val client = HttpClientFactory.create()
        try {
            val response = client.get(url) {
                if (desktop) url {
                    parameters.remove("mobile")
                    parameters.append("mobile", "no")
                }
                if (cookie.isNotBlank()) header(HttpHeaders.Cookie, cookie)
                header(HttpHeaders.UserAgent, (if (desktop) FetchFactory.Device.DESKTOP else FetchFactory.Device.MOBILE).userAgent)
                header(HttpHeaders.Referrer, YamiboRoute.Home.build())
            }
            if (response.status.isSuccess()) response.bodyAsText() else null
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            null
        } finally {
            client.close()
        }
    }
}

internal fun parsePollImages(html: String, pid: PostId, poll: Poll): List<String?> {
    val cells = Ksoup.parse(html).select("#post_${pid.value} #poll td[id^=polloption_] .polltd")
    if (cells.size != poll.option.size) return emptyList()
    val attachments = YamiboRoute.Domain.build().trimEnd('/') + "/data/attachment/forum/"
    return poll.option.mapIndexed { index, option ->
        // Closed polls omit the mobile input IDs, so match the numbered label at the same position.
        val cell = cells[index]
        val label = cell.selectFirst("p.xi2")?.text()?.trim() ?: return@mapIndexed null
        if (label != option.optionName.removePrefix("${index + 1}.").trim()) return@mapIndexed null
        val image = cell.selectFirst("a img") ?: return@mapIndexed null
        normalizeDownloadImageUrl(image.attr(image.readerImageAttribute())).takeIf { it.startsWith(attachments) }
    }
}

internal fun parseRatingRemaining(html: String): Int? {
    val body = html.substringAfter("<![CDATA[", html).substringBefore("]]>")
    val doc = Ksoup.parse(body)
    // Desktop Discuz exposes a labelled allowance column; the mobile template omits it.
    // Match the score1 row, since other credit currencies have independent allowances.
    val rate = doc.selectFirst("#rate1, #score1") ?: return null
    val row = rate.closest("tr")
    val table = row?.closest("table")
    val dailyColumn = table?.select("th")?.indexOfFirst {
        Regex("(?:今日|今天|本日).*(?:剩[餘余]|[餘余]額)|(?:left today|today.?s remaining)", RegexOption.IGNORE_CASE)
            .containsMatchIn(it.text())
    } ?: -1
    if (dailyColumn >= 0) {
        row?.children()?.getOrNull(dailyColumn)?.text()?.trim()?.toIntOrNull()
            ?.takeIf { it >= 0 }?.let { return it }
    }
    val explicit = row?.selectFirst("[id^=rateday]") ?: doc.selectFirst("#rateday1")
    explicit?.text()?.trim()?.toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
    val text = row?.text() ?: doc.text()
    return Regex("(?:今日|今天|本日)(?:剩[餘余]|[餘余]額|还可|還可)(?:評分|评分)?[：:\\s]*([0-9]+)")
        .find(text)?.groupValues?.get(1)?.toIntOrNull()
}

internal fun parseMessageTabUnread(html: String): MessageTabUnread {
    val anchors = Ksoup.parse(html).select("a[href]")
    val countPattern = Regex("[（(]\\s*(\\d+)\\s*[）)]")
    fun unread(action: String): Boolean? {
        val actionPattern = Regex("[?&]do=$action(?:&|$)")
        val links = anchors.filter {
            actionPattern.containsMatchIn(it.attr("href")) &&
                (it.closest(".dhnv") != null || it.text().startsWith("我的消息") || it.text().startsWith("我的提醒"))
        }
        if (links.isEmpty()) return null
        // Counts and explicit 'new' markers are evidence; an unadorned link is not.
        val states = links.mapNotNull { link ->
            val count = countPattern.find(link.text())?.groupValues?.get(1)?.toIntOrNull()
                ?: link.selectFirst(".num, .count, .badge, .unread")?.text()?.trim()?.toIntOrNull()
            when {
                count != null -> count > 0
                link.hasClass("new") || link.hasClass("new_ntc") || link.selectFirst(".new, .new_ntc") != null -> true
                link.closest(".dhnv") != null -> false
                else -> null
            }
        }
        return states.takeIf { it.isNotEmpty() }?.any { it }
    }
    return MessageTabUnread(unread("pm"), unread("notice"))
}
