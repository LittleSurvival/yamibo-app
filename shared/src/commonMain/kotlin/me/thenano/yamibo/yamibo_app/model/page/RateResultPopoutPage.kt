package me.thenano.yamibo.yamibo_app.model.page

import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.TimeInfo

@Serializable
data class RateResultPopoutPage(
    val creditTotals: List<RateTotal>,
    val participantCount: Int,
    val rates: List<RateResultItem>,
    val pageNav: PageNav? = null,
)

@Serializable
data class RateResultItem(
    val score: Int,
    val creditTitle: String,
    val userName: String,
    val timeInfo: TimeInfo,
    val reason: String? = null,
)
