package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Composable
internal fun RateOptionTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    pickerTitle: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    compactGrid: Boolean = false,
    isError: Boolean = false,
    enabled: Boolean = true,
) {
    var showPicker by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            keyboardOptions = keyboardOptions,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = isError,
            enabled = enabled,
            trailingIcon = {
                if (options.isNotEmpty()) {
                    TextButton(
                        onClick = { showPicker = true },
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = YamiboTheme.colors.brownPrimary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            i18n("選擇"),
                            color = YamiboTheme.colors.brownPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = YamiboTheme.colors.textDark,
                unfocusedTextColor = YamiboTheme.colors.textDark,
                disabledTextColor = YamiboTheme.colors.textDark.copy(alpha = 0.45f),
                disabledBorderColor = YamiboTheme.colors.brownLight,
                disabledLabelColor = YamiboTheme.colors.textDark.copy(alpha = 0.5f),
                unfocusedLabelColor = YamiboTheme.colors.textDark.copy(alpha = 0.7f),
                errorTextColor = YamiboTheme.colors.textDark,
                errorLabelColor = YamiboTheme.colors.redAccent,
                errorBorderColor = YamiboTheme.colors.redAccent,
                errorCursorColor = YamiboTheme.colors.redAccent,
                focusedBorderColor = YamiboTheme.colors.brownPrimary,
                unfocusedBorderColor = YamiboTheme.colors.brownPrimary.copy(alpha = 0.35f),
                focusedLabelColor = YamiboTheme.colors.brownPrimary,
                cursorColor = YamiboTheme.colors.brownPrimary,
            )
        )
    }

    if (showPicker) {
        RateOptionPickerDialog(
            title = pickerTitle,
            options = options,
            selected = value,
            compactGrid = compactGrid,
            onSelected = { option ->
                onValueChange(option)
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

@Composable
private fun RateOptionPickerDialog(
    title: String,
    options: List<String>,
    selected: String,
    compactGrid: Boolean,
    onSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = YamiboTheme.colors
    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
            elevation = CardDefaults.cardElevation(8.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textDark,
                )
                Spacer(Modifier.height(16.dp))

                if (compactGrid) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.heightIn(max = 260.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(options) { option ->
                            RateOptionButton(
                                text = option,
                                selected = option == selected,
                                onClick = { onSelected(option) },
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(options) { option ->
                            RateOptionListRow(
                                text = option,
                                selected = option == selected,
                                onClick = { onSelected(option) },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = i18n("取消"),
                            color = colors.brownPrimary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RateOptionButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YamiboTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) colors.brownDeep else colors.creamBackground,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth(),
            color = if (selected) colors.textOnDeepHigh else colors.textDark,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RateOptionListRow(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = YamiboTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.brownPrimary.copy(alpha = 0.12f) else Color.Transparent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                color = colors.textDark,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = i18n("已選擇"),
                    color = colors.textStrong,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
