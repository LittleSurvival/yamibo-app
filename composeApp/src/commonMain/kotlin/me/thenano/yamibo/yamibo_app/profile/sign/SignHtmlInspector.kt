package me.thenano.yamibo.yamibo_app.profile.sign

import com.fleeksoft.ksoup.Ksoup

internal fun isCloudflareChallengeHtml(html: String): Boolean {
    val body = html.lowercase()
    return body.contains("<title>just a moment") ||
        body.contains("cf-chl") ||
        body.contains("challenge-platform") ||
        body.contains("verify you are human") ||
        body.contains("cloudflare") && body.contains("challenge")
}

/** A link to make up a missed day is not evidence of today's check-in. */
internal fun isSignResultPageHtml(html: String): Boolean {
    val text = Ksoup.parse(html).body().text()
    return listOf("打卡成功", "已经打过卡", "已經打過卡", "今日已签到", "今日已簽到").any(text::contains)
}
