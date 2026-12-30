package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.rest.forum.misc.RateForm
import io.github.littlesurvival.rest.forum.misc.RatingLogResponse
import io.github.littlesurvival.rest.forum.misc.RatingTotal
import io.github.littlesurvival.rest.forum.misc.VotersResponse
import io.github.littlesurvival.rest.model.RestPost
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.page.PostRate
import me.thenano.yamibo.yamibo_app.model.page.RateBlock
import me.thenano.yamibo.yamibo_app.model.page.RateCreditOptions
import me.thenano.yamibo.yamibo_app.model.page.RatePopoutPage
import me.thenano.yamibo.yamibo_app.model.page.RateResultItem
import me.thenano.yamibo.yamibo_app.model.page.RateResultPopoutPage
import me.thenano.yamibo.yamibo_app.model.page.RateTotal
import me.thenano.yamibo.yamibo_app.model.page.VotersPollOption
import me.thenano.yamibo.yamibo_app.model.page.VotersPopoutScreen
import kotlin.math.abs

private fun RatingTotal.readerTotal() = RateTotal(title.readerText(), score)

internal fun RestPost.readerRatings() = RateBlock(
    isPreview = true,
    creditTotals = rateSummary.map { it.readerTotal() },
    rates = ratelog.flatMap { entry ->
        entry.scores.map { credit ->
            PostRate(
                userName = entry.username,
                creditTitle = credit.title.readerText(),
                score = credit.score,
                reason = entry.reason.readerText().ifBlank { null },
            )
        }
    },
)

internal fun RateForm.readerRateForm(): YamiboResult<RatePopoutPage> {
    if (!viewer.isLoggedIn) return loginRequired()
    if (credits.isEmpty() || credits.distinctBy { it.id }.size != credits.size) return invalidReaderPage()
    // Plugin 0.0.6 always returns can_submit=false for the GET form. The post's can_rate,
    // the advertised per-credit limits and the POST response determine the available action.
    val options = credits.map { credit ->
        val scores = credit.scores.filter {
            it != 0 && it in credit.minimum..credit.maximum && abs(it.toLong()) <= credit.todayLeft
        }
        RateCreditOptions(credit.id, credit.title.readerText(), scores.distinct().sortedDescending(), credit.todayLeft)
    }
    return YamiboResult.Success(RatePopoutPage(options, defaultReasons, noticeAuthorDefault))
}

internal fun RatingLogResponse.readerRateResults() = RateResultPopoutPage(
    creditTotals = totals.map { it.readerTotal() },
    participantCount = ratelog.distinctBy { it.uid }.size,
    rates = ratelog.map {
        RateResultItem(
            score = it.score,
            creditTitle = it.title.readerText(),
            userName = it.username,
            timeInfo = TimeInfo.parse(it.dateline),
            reason = it.reason.readerText().ifBlank { null },
        )
    },
)

internal fun VotersResponse.readerVoters() = VotersPopoutScreen(
    pollOptions = pollOptions.map {
        VotersPollOption(it.polloptionid, it.name.ifBlank { it.nameHtml.readerText() })
    },
    selectedPollOptionId = selectedPollOptionId,
    voters = voters.map { it.toUser() },
    pageNav = pagination.toPageNav(),
)
