package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.CreditId
import kotlinx.serialization.Serializable

@Serializable
data class RatePopoutPage(
    val credits: List<RateCreditOptions>,
    val defaultReasons: List<String>,
    val noticeAuthorDefault: Boolean,
)

/** A score range and its daily allowance belong to one Discuz credit slot. */
@Serializable
data class RateCreditOptions(
    val id: CreditId,
    val title: String,
    val availableScores: List<Int>,
    val todayLeft: Int,
)
