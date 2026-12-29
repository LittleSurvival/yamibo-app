package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import me.thenano.yamibo.yamibo_app.i18n.i18n

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.RateBlock
import io.github.littlesurvival.dto.model.RatingTotal
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.repository.thread.hasRatings
import me.thenano.yamibo.yamibo_app.repository.thread.readerText

internal fun ratingScore(score: Int, title: String): String {
    val signed = if (score > 0) "+$score" else score.toString()
    return if (title.isBlank()) signed else "$title $signed"
}

internal fun List<RatingTotal>.ratingTotals() = joinToString(" · ") { ratingScore(it.score, it.title.readerText()) }

@Composable
fun RateRenderer(
    rateBlock: RateBlock,
    rateRange: IntRange? = null,
    onShowAllRatings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = YamiboTheme.colors
    if (!rateBlock.hasRatings()) return
    val participantCount = rateBlock.userCount?.takeIf { rateBlock.userCountExact }
    val showCreditNames = rateBlock.totals.size > 1
    val lastChunk = rateRange == null || rateRange.last == rateBlock.rates.lastIndex
    val visibleRates = rateRange
        ?.let { range -> rateBlock.rates.filterIndexed { index, _ -> index in range } }
        ?: rateBlock.rates

    Card(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamBackground),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (participantCount == null) i18n("本帖評分")
                    else i18n("🌟 本帖評分 (共 {} 人)", participantCount),
                    color = colors.brownPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                if (rateBlock.totals.isNotEmpty()) {
                    Text(
                        text = rateBlock.totals.ratingTotals(),
                        color = colors.redAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                }
            }

            // Divider
            HorizontalDivider(Modifier, thickness = 0.5.dp, color = colors.brownLight.copy(alpha = 0.5f))

            // Rates List
            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                visibleRates.forEach { rate ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = rate.user.name,
                            color = colors.textDark.copy(alpha = 0.7f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(0.3f)
                        )
                        Text(
                            text = if (showCreditNames || rate.scores.size > 1) rate.scores.ratingTotals()
                            else rate.scores.singleOrNull()?.let { ratingScore(it.score, "") }.orEmpty(),
                            color = colors.redAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(if (showCreditNames) 0.3f else 0.15f)
                        )
                        Text(
                            text = rate.reason.readerText(),
                            color = colors.textDark,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(0.55f)
                        )
                    }
                }
                if (lastChunk && rateBlock.hasMore && onShowAllRatings != null) {
                    TextButton(
                        onClick = onShowAllRatings,
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            text = i18n("查看全部評分"),
                            color = colors.brownPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
