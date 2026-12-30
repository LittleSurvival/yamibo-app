package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import me.thenano.yamibo.yamibo_app.i18n.i18n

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
import me.thenano.yamibo.yamibo_app.model.page.Poll
import me.thenano.yamibo.yamibo_app.model.page.PollType
import me.thenano.yamibo.yamibo_app.model.page.VotersPopoutScreen
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.PollOptionId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.thread.image.LocalImageClickListener
import me.thenano.yamibo.yamibo_app.thread.image.LocalImageDoubleClickListener
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis

@Composable
private fun PollImage(url: String, label: String) {
    val open = LocalImageDoubleClickListener.current
    val modifier = Modifier.padding(end = 8.dp).size(88.dp)
    if (open == null) {
        // The single-page measure host must include image bounds without loading a bitmap.
        Spacer(modifier)
        return
    }
    CompositionLocalProvider(LocalImageClickListener provides { open(url) }) {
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
    onLoadVoters: (suspend (PollOptionId?, Int) -> YamiboResult<VotersPopoutScreen>)? = null,
) {
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    val ids = remember(poll.option) { poll.option.map { it.option } }
    var selectedOptions by remember(ids) { mutableStateOf(setOf<PollOptionId>()) }
    var isSubmitting by remember(ids) { mutableStateOf(false) }
    var submitted by remember(ids) { mutableStateOf(false) }
    var showVoters by remember(ids) { mutableStateOf(false) }
    val isMultipleChoice = poll.type == PollType.MultipleChoice
    val validChoices = remember(ids) { ids.isNotEmpty() && ids.all { it.value > 0 } && ids.distinct().size == ids.size }
    val expired = poll.votersCount != null && poll.endTime.epoch in 1..(currentTimeMillis() / 1000)
    val canVote = poll.canVote && validChoices && !expired && !submitted && onVote != null
    val pollInfo = when {
        poll.votersCount == null -> poll.pollInfo
        isMultipleChoice -> i18n("多選投票 · 最多 {} 項 · {} 人參與", poll.maxChoices, poll.votersCount)
        else -> i18n("單選投票 · {} 人參與", poll.votersCount)
    }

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

            if (poll.endTime.text.isNotEmpty()) {
                Text(
                    text = if (poll.votersCount != null) i18n("截止時間：{}", poll.endTime.text)
                    else poll.endTime.specialText ?: poll.endTime.text,
                    color = colors.textDark.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )
            } else {
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Options
            poll.option.forEach { option ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canVote) {
                            if (isMultipleChoice) {
                                val selected = option.option in selectedOptions
                                Checkbox(
                                    checked = selected,
                                    enabled = !isSubmitting && (selected || selectedOptions.size < poll.maxChoices),
                                    onCheckedChange = { checked ->
                                        selectedOptions = if (checked) {
                                            selectedOptions + option.option
                                        } else {
                                            selectedOptions - option.option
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
                                    selected = selectedOptions.contains(option.option),
                                    enabled = !isSubmitting,
                                    onClick = { selectedOptions = setOf(option.option) },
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

                        option.imageUrl?.let { PollImage(it, option.optionName) }
                        Text(
                            text = option.optionName,
                            color = colors.textDark,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    val percent = option.percentage
                    if (poll.resultsVisible && percent != null) {
                        Spacer(modifier = Modifier.height(4.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LinearProgressIndicator(
                                progress = { (percent / 100f).coerceIn(0f, 1f) },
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
                            val votes = option.totalVoted?.let { " ($it)" }.orEmpty()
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
                    enabled = selectedOptions.size in 1..poll.maxChoices,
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

            if (poll.resultsVisible && onLoadVoters != null) {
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

    if (showVoters && poll.resultsVisible && onLoadVoters != null) {
        VotersDialog(onLoad = onLoadVoters, onDismiss = { showVoters = false })
    }
}
