package com.vizvag.shieldvideo.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vizvag.shieldvideo.playback.SLEEP_TIMER_MINUTES
import com.vizvag.shieldvideo.ui.theme.AppBackground
import com.vizvag.shieldvideo.ui.theme.LocalScreenChrome
import com.vizvag.shieldvideo.ui.theme.ScreenChrome
import com.vizvag.shieldvideo.ui.theme.ScreenTheme
import com.vizvag.shieldvideo.ui.theme.TextCream
import com.vizvag.shieldvideo.ui.theme.TextMuted
import com.vizvag.shieldvideo.ui.theme.rememberTvFeedback
import kotlinx.coroutines.delay

@Composable
fun SleepTimerButton(
    active: Boolean,
    label: String?,
    onCycle: () -> Unit,
    enabled: Boolean = true,
) {
    val chrome = LocalScreenChrome.current
    if (!label.isNullOrBlank()) {
        Text(
            text = label,
            color = if (active) chrome.accent else chrome.muted,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp
        )
    }
    IconActionButton(selected = active, onClick = onCycle, enabled = enabled) {
        Icon(
            imageVector = Icons.Filled.Timer,
            contentDescription = "Sleep timer",
            tint = if (active) chrome.accent else Color.White,
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * Custom sleep duration — presets select a value; tap the minutes field to type.
 * Keyboard stays hidden until that field is activated.
 *
 * Do **not** disable the nav-rail focus tree while opening this (Compose focus crash
 * on Chromecast when Sleep still holds focus).
 */
@Composable
fun SleepTimerCustomDialog(
    initialMinutes: Int,
    onConfirmMinutes: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    chrome: ScreenChrome = LocalScreenChrome.current,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val firstFocus = remember { FocusRequester() }
    val minutesFocus = remember { FocusRequester() }
    val editFieldFocus = remember { FocusRequester() }
    val dialogChrome = chrome
    var minutes by remember(initialMinutes) {
        mutableIntStateOf(initialMinutes.coerceIn(1, 999))
    }
    var editingMinutes by remember { mutableStateOf(false) }
    var editValue by remember { mutableStateOf(TextFieldValue("")) }

    fun resolvedMinutes(): Int =
        if (editingMinutes) {
            editValue.text.toIntOrNull()?.coerceIn(1, 999) ?: minutes
        } else {
            minutes
        }.coerceIn(1, 999)

    fun stopEditing(commit: Boolean) {
        if (commit) {
            minutes = resolvedMinutes()
        }
        editingMinutes = false
        keyboard?.hide()
    }

    fun startEditing() {
        val text = minutes.toString()
        editValue = TextFieldValue(text = text, selection = TextRange(0, text.length))
        editingMinutes = true
    }

    fun close() {
        editingMinutes = false
        keyboard?.hide()
        onDismiss()
    }

    Dialog(
        onDismissRequest = { close() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        BackHandler(enabled = true) {
            if (editingMinutes) {
                stopEditing(commit = true)
            } else {
                close()
            }
        }
        ScreenTheme(dialogChrome) {
            LaunchedEffect(Unit) {
                keyboard?.hide()
                delay(120)
                runCatching { firstFocus.requestFocus() }
            }
            DisposableEffect(Unit) {
                onDispose { keyboard?.hide() }
            }
            LaunchedEffect(editingMinutes) {
                if (editingMinutes) {
                    delay(48)
                    runCatching { editFieldFocus.requestFocus() }
                    keyboard?.show()
                } else {
                    keyboard?.hide()
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.46f)
                    .tvConsumeHeldSelectRelease()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppBackground.copy(alpha = 0.97f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.Timer,
                        contentDescription = null,
                        tint = dialogChrome.accent,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        "Custom sleep timer",
                        color = TextCream,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                    )
                }
                Text(
                    "Choose a preset or tap minutes to type (1–999).",
                    color = TextMuted,
                    fontSize = 13.sp,
                )

                Text(
                    "PRESETS",
                    color = dialogChrome.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SLEEP_TIMER_MINUTES.forEachIndexed { index, preset ->
                        GlassTextButton(
                            onClick = {
                                stopEditing(commit = false)
                                minutes = preset
                            },
                            selected = minutes == preset && !editingMinutes,
                            focusRequester = if (index == 0) firstFocus else null,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "${preset}m",
                                color = when {
                                    minutes == preset && !editingMinutes -> dialogChrome.accent
                                    else -> TextCream
                                },
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }

                Text(
                    "MINUTES",
                    color = dialogChrome.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (editingMinutes) {
                    OutlinedTextField(
                        value = editValue,
                        onValueChange = { next ->
                            editValue = next.copy(
                                text = next.text.filter { ch -> ch.isDigit() }.take(3),
                            )
                        },
                        singleLine = true,
                        label = { Text("Minutes (1–999)") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { stopEditing(commit = true) },
                        ),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(editFieldFocus),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = dialogChrome.accent,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                            focusedLabelColor = dialogChrome.accent,
                            unfocusedLabelColor = TextMuted,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = dialogChrome.accent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                        ),
                    )
                } else {
                    SleepMinutesValueRow(
                        minutes = minutes,
                        focusRequester = minutesFocus,
                        onActivate = { startEditing() },
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    GlassTextButton(
                        onClick = {
                            val mins = resolvedMinutes()
                            editingMinutes = false
                            keyboard?.hide()
                            onConfirmMinutes(mins)
                            close()
                        },
                        selected = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            "Start",
                            color = dialogChrome.accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                    }
                    GlassTextButton(
                        onClick = {
                            stopEditing(commit = false)
                            onClear()
                            close()
                        },
                        selected = false,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text("Off", color = TextMuted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                    GlassTextButton(
                        onClick = { close() },
                        selected = false,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text("Cancel", color = TextMuted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepMinutesValueRow(
    minutes: Int,
    focusRequester: FocusRequester,
    onActivate: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val feedback = rememberTvFeedback()
    val chrome = LocalScreenChrome.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassInteract(focused = focused, selected = false)
            .focusRequester(focusRequester)
            .onFocusChanged {
                val gained = it.isFocused && !focused
                focused = it.isFocused
                if (gained) feedback.focus()
            }
            .onPreviewKeyEvent { event ->
                if (TvSelectReleaseGate.consumeSelect(event)) return@onPreviewKeyEvent true
                val isSelect = isTvSelectKey(event.key) || event.key == Key.ButtonA
                if (isSelect && event.type == KeyEventType.KeyUp) {
                    feedback.click()
                    onActivate()
                    true
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = {
                    feedback.click()
                    onActivate()
                },
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "$minutes",
                color = if (focused) chrome.accent else TextCream,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
            )
            Text(
                text = "min  ·  OK to edit",
                color = TextMuted,
                fontSize = 13.sp,
            )
        }
    }
}
