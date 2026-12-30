package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Poll
import io.github.littlesurvival.dto.page.VotersPage
import io.github.littlesurvival.dto.value.PollOptionId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrl
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.thread.image.LocalImageClickListener
import me.thenano.yamibo.yamibo_app.thread.image.LocalImageDoubleClickListener
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import me.thenano.yamibo.yamibo_app.util.time.formatDateTime

@Composable
private fun PollImage(url: String, label: String) {
    val openImage = LocalImageDoubleClickListener.current
    val modifier = Modifier.padding(end = 8.dp).size(88.dp)
    if (openImage == null) {
        // The single-page measure host must include image bounds without loading a bitmap.
        Spacer(modifier)
        return
    }
    CompositionLocalProvider(LocalImageClickListener provides { openImage(url) }) {
        ImageViewer(
            url = url,
            modifier = modifier.clip(RoundedCornerShape(8.dp)),
            contentDescription = label,
            contentScale = ContentScale.Fit,
            fillContainer = true,
            isDarkTheme = YamiboTheme.colors.creamSurface.luminance() < 0.5f,
        )
    }
}

@Composable
fun PollRenderer(
    poll: Poll,
    modifier: Modifier = Modifier,
    onVote: (suspend (List<PollOptionId>) -> Boolean)? = null,
    onLoadVoters: (suspend (PollOptionId?, Int) -> YamiboResult<VotersPage>)? = null,
) {
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    val ids = remember(poll.options) { poll.options.map { it.id } }
    var selectedOptions by remember(ids) { mutableStateOf(setOf<PollOptionId>()) }
    var isSubmitting by remember(ids) { mutableStateOf(false) }
    var submitted by remember(ids) { mutableStateOf(false) }
    var showVoters by remember(ids) { mutableStateOf(false) }
    val maxChoices = if (poll.multiple) poll.maxChoices.takeIf { it > 0 }?.coerceAtMost(ids.size) ?: ids.size else 1
    val validChoices = remember(ids) { ids.isNotEmpty() && ids.all { it.value > 0 } && ids.distinct().size == ids.size }
    val expiresAt = poll.expirationTimestamp.takeIf { it in 1L..253402300799L }
    val expired = poll.isExpired == true || (expiresAt != null && expiresAt <= currentTimeMillis() / 1000L)
    val canVote = poll.canVote && poll.hasVoted != true && validChoices && !expired && !submitted && onVote != null
    val canViewVoters = poll.resultsVisible && poll.publicVoters != false && onLoadVoters != null
    val pollInfo = if (poll.multiple) {
        i18n("多選投票 · 最多 {} 項 · {} 人參與", maxChoices, poll.votersCount)
    } else i18n("單選投票 · {} 人參與", poll.votersCount)

    Surface(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.creamSurface,
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "📊",
                    fontSize = 20.sp,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = pollInfo,
                    color = colors.brownPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            if (expiresAt != null) {
                Text(
                    text = i18n("截止時間：{}", formatDateTime(expiresAt * 1000L)),
                    color = colors.textDark.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )
            } else {
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Options
            poll.options.forEach { option ->
                val name = remember(option) { option.nameHtml.readerText().ifBlank { option.image?.filename.orEmpty() } }
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canVote) {
                            if (poll.multiple) {
                                val selected = option.id in selectedOptions
                                Checkbox(
                                    checked = selected,
                                    enabled = !isSubmitting && (selected || selectedOptions.size < maxChoices),
                                    onCheckedChange = { checked ->
                                        selectedOptions = if (checked) {
                                            selectedOptions + option.id
                                        } else {
                                            selectedOptions - option.id
                                        }
                                    },
                                    modifier = Modifier.padding(end = 8.dp).size(24.dp),
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.brownPrimary,
                                        uncheckedColor = colors.textDark.copy(alpha = 0.6f),
                                        checkmarkColor = colors.creamBackground,
                                        disabledCheckedColor = colors.brownLight,
                                        disabledUncheckedColor = colors.brownLight.copy(alpha = 0.5f),
                                    ),
                                )
                            } else {
                                RadioButton(
                                    selected = selectedOptions.contains(option.id),
                                    enabled = !isSubmitting,
                                    onClick = { selectedOptions = setOf(option.id) },
                                    modifier = Modifier.padding(end = 8.dp).size(24.dp),
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = colors.brownPrimary,
                                        unselectedColor = colors.textDark.copy(alpha = 0.6f),
                                        disabledSelectedColor = colors.brownLight,
                                        disabledUnselectedColor = colors.brownLight.copy(alpha = 0.5f),
                                    ),
                                )
                            }
                        }

                        option.readerImageUrl()?.let { PollImage(it, name) }
                        Text(
                            text = name,
                            color = colors.textDark,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    val percent = option.percent
                    if (poll.resultsVisible && percent != null) {
                        Spacer(modifier = Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LinearProgressIndicator(
                                progress = { (percent / 100).coerceIn(0.0, 1.0).toFloat() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = colors.brownPrimary,
                                trackColor = colors.creamBackground,
                                strokeCap = StrokeCap.Round
                            )

                            Spacer(modifier = Modifier.width(12.dp))

                            // Label
                            val votes = option.votes?.let { " ($it)" }.orEmpty()
                            Text(
                                text = "$percent%$votes",
                                color = colors.textDark.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                modifier = Modifier.widthIn(min = 60.dp)
                            )
                        }
                    }
                }
            }

            // Submit Button
            if (canVote) {
                Spacer(modifier = Modifier.height(16.dp))
                YamiboPrimaryButton(
                    text = i18n("提交投票"),
                    busyText = i18n("提交中..."),
                    enabled = selectedOptions.size in 1..maxChoices,
                    busy = isSubmitting,
                    onClick = {
                        isSubmitting = true
                        val optionIds = selectedOptions.toList()
                        scope.launch {
                            try {
                                submitted = onVote(optionIds)
                            } finally {
                                isSubmitting = false
                            }
                        }
                    },
                    modifier = Modifier.align(Alignment.End),
                )
            }

            if (canViewVoters) {
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = { showVoters = true },
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brownPrimary,
                        contentColor = colors.creamBackground,
                    ),
                ) {
                    Text(
                        text = i18n("查看投票參與人"),
                        color = colors.creamBackground,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    if (showVoters && canViewVoters) {
        VotersDialog(onLoad = onLoadVoters, onDismiss = { showVoters = false })
    }
}
