package me.thenano.yamibo.yamibo_app.components.input

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.VisualTransformation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme

@Composable
internal fun YamiboTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val colors = YamiboTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        isError = isError,
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.creamSurface,
            unfocusedContainerColor = colors.creamSurface,
            errorContainerColor = colors.creamSurface,
            disabledContainerColor = colors.creamSurface,
            focusedTextColor = colors.textOnSurface,
            unfocusedTextColor = colors.textOnSurface,
            disabledTextColor = colors.textOnSurface.copy(alpha = 0.55f),
            errorTextColor = colors.textOnSurface,
            focusedLabelColor = colors.brownPrimary,
            unfocusedLabelColor = colors.textDark,
            disabledLabelColor = colors.textDark.copy(alpha = 0.55f),
            errorLabelColor = colors.redAccent,
            cursorColor = colors.brownPrimary,
            errorCursorColor = colors.redAccent,
            focusedBorderColor = colors.brownPrimary,
            unfocusedBorderColor = colors.brownPrimary.copy(alpha = 0.45f),
            disabledBorderColor = colors.brownPrimary.copy(alpha = 0.2f),
            errorBorderColor = colors.redAccent,
        ),
    )
}
