package org.iptvnator.androidtv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import kotlinx.coroutines.launch
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvTextInputDialog(
    title: String,
    initialValue: String,
    placeholder: String,
    confirmLabel: String = "Apply",
    helperText: String = "",
    isSecret: Boolean = false,
    quickSuggestions: List<String> = emptyList(),
    validator: ((String) -> String?)? = null,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalTvPalette.current
    val scope = rememberCoroutineScope()
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    var validationError by remember(initialValue) { mutableStateOf<String?>(null) }
    var inputFocusable by remember { mutableStateOf(false) }
    val applyFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val firstSuggestionFocus = remember { FocusRequester() }
    val inputFocus = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    val handleDismiss = {
        keyboardController?.hide()
        onDismiss()
    }
    val handleConfirm = {
        val trimmed = text.trim()
        val error = validator?.invoke(trimmed)
        if (error != null) {
            validationError = error
        } else {
            keyboardController?.hide()
            onConfirm(trimmed)
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { applyFocus.requestFocus() }
        keyboardController?.hide()
        withFrameNanos { }
        inputFocusable = true
    }

    Dialog(
        onDismissRequest = handleDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(palette.surface)
                .border(1.dp, palette.borderSubtle, RoundedCornerShape(16.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )
            if (helperText.isNotBlank()) {
                Text(text = helperText, fontSize = 14.sp, color = palette.textMuted)
            }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    validationError = null
                },
                singleLine = true,
                placeholder = { Text(placeholder, color = palette.textMuted, fontSize = 15.sp) },
                visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isSecret) KeyboardType.Password else KeyboardType.Text,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { handleConfirm() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedBorderColor = palette.focus,
                    unfocusedBorderColor = palette.borderSubtle,
                    focusedContainerColor = palette.background,
                    unfocusedContainerColor = palette.background,
                    cursorColor = palette.accent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { canFocus = inputFocusable }
                    .focusRequester(inputFocus)
                    .onFocusChanged { if (!it.isFocused) keyboardController?.hide() }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                            keyboardController?.hide()
                            if (quickSuggestions.isNotEmpty()) {
                                if (runCatching { firstSuggestionFocus.requestFocus() }.isFailure) {
                                    runCatching { applyFocus.requestFocus() }
                                }
                            } else {
                                runCatching { applyFocus.requestFocus() }
                            }
                            true
                        } else {
                            false
                        }
                    }
            )
            validationError?.let { err ->
                Text(text = err, fontSize = 13.sp, color = palette.danger)
            }
            if (quickSuggestions.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(quickSuggestions) { index, suggestion ->
                        TvChip(
                            label = suggestion,
                            selected = text == suggestion,
                            onClick = {
                                text = suggestion
                                validationError = null
                            },
                            modifier = if (index == 0) Modifier.focusRequester(firstSuggestionFocus) else Modifier
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (text.isNotEmpty()) {
                    TvActionButton(
                        label = "Clear",
                        onClick = {
                            keyboardController?.hide()
                            runCatching { cancelFocus.requestFocus() }
                            text = ""
                            validationError = null
                            scope.launch {
                                withFrameNanos { }
                                runCatching { cancelFocus.requestFocus() }
                            }
                        }
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                TvActionButton(
                    label = "Cancel",
                    onClick = handleDismiss,
                    modifier = Modifier.focusRequester(cancelFocus)
                )
                Spacer(modifier = Modifier.width(10.dp))
                TvActionButton(
                    label = confirmLabel,
                    primary = true,
                    onClick = handleConfirm,
                    modifier = Modifier.focusRequester(applyFocus)
                )
            }
        }
    }
}
