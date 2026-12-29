package com.vizvag.shieldvideo.ui.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vizvag.shieldvideo.ui.components.fireTvLongPress
import com.vizvag.shieldvideo.ui.components.isTvSelectKey
import com.vizvag.shieldvideo.ui.theme.TextMuted
import kotlinx.coroutines.delay

internal fun iptvCategoryAccent(group: String, hidden: Boolean): Color =
    lerp(groupCategoryAccent(group, hidden), Color(0xFFB6BCC8), 0.30f)

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun IptvCategoryTabs(
    groups: List<String>,
    selectedGroup: String?,
    displayNames: Map<String, String>,
    hiddenGroups: Set<String>,
    focusRequesters: Map<String, FocusRequester>,
    selectedTabFocus: FocusRequester,
    guideFocus: FocusRequester,
    moveMode: WheelMoveMode?,
    movingGroup: String?,
    onTabFocused: () -> Unit,
    onSelect: (String) -> Unit,
    onOptions: (String) -> Unit,
) {
    val longPressTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
    BackHandler(enabled = moveMode != null) { moveMode?.onDone?.invoke() }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .horizontalScroll(rememberScrollState(), enabled = moveMode == null)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            groups.forEachIndexed { index, group ->
                key(group) {
                    val selected = group == selectedGroup
                    val moving = group == movingGroup
                    val hidden = group in hiddenGroups
                    val accent = iptvCategoryAccent(group, hidden)
                    val shape = RoundedCornerShape(8.dp)
                    val bringIntoView = remember { BringIntoViewRequester() }
                    var focused by remember { mutableStateOf(false) }
                    var selectPressed by remember { mutableStateOf(false) }
                    var longPressFired by remember { mutableStateOf(false) }
                    LaunchedEffect(selectPressed) {
                        if (selectPressed) {
                            delay(longPressTimeout)
                            longPressFired = true
                            fireTvLongPress { onOptions(group) }
                        }
                    }
                    LaunchedEffect(selected) {
                        if (selected) bringIntoView.bringIntoView()
                    }
                    LaunchedEffect(moving, index) {
                        if (moving) {
                            focusRequesters.getValue(group).requestFocus()
                            bringIntoView.bringIntoView()
                        }
                    }
                    Row(
                        modifier = Modifier
                            .bringIntoViewRequester(bringIntoView)
                            .focusRequester(focusRequesters.getValue(group))
                            .then(if (selected) Modifier.focusRequester(selectedTabFocus) else Modifier)
                            .focusProperties {
                                left = groups.getOrNull(index - 1)?.let(focusRequesters::getValue)
                                    ?: FocusRequester.Cancel
                                right = groups.getOrNull(index + 1)?.let(focusRequesters::getValue)
                                    ?: FocusRequester.Cancel
                                previous = groups.getOrNull(index - 1)?.let(focusRequesters::getValue)
                                    ?: FocusRequester.Default
                                next = groups.getOrNull(index + 1)?.let(focusRequesters::getValue)
                                    ?: guideFocus
                                down = guideFocus
                            }
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) {
                                    onTabFocused()
                                } else {
                                    selectPressed = false
                                }
                            }
                            .onPreviewKeyEvent { event ->
                                if (moveMode != null) {
                                    when {
                                        event.type == KeyEventType.KeyDown -> when (event.key) {
                                            Key.DirectionLeft -> moveMode.onStep(-1)
                                            Key.DirectionRight -> moveMode.onStep(1)
                                            Key.DirectionUp -> moveMode.onJumpToEdge?.invoke(true)
                                            Key.DirectionDown -> moveMode.onJumpToEdge?.invoke(false)
                                        }
                                        event.type == KeyEventType.KeyUp &&
                                            (isTvSelectKey(event.key) || event.key == Key.Back) ->
                                            moveMode.onDone()
                                    }
                                    true
                                } else {
                                    when {
                                        // Keep focus on the tab until the held Up key is released.
                                        event.key == Key.DirectionUp && event.nativeKeyEvent.repeatCount > 0 -> true
                                        event.key == Key.Menu && event.type == KeyEventType.KeyUp -> {
                                            onOptions(group)
                                            true
                                        }
                                        isTvSelectKey(event.key) && event.type == KeyEventType.KeyDown -> {
                                            if (!selectPressed) {
                                                longPressFired = false
                                                selectPressed = true
                                            }
                                            true
                                        }
                                        isTvSelectKey(event.key) && event.type == KeyEventType.KeyUp -> {
                                            if (selectPressed && !longPressFired) onSelect(group)
                                            selectPressed = false
                                            true
                                        }
                                        else -> false
                                    }
                                }
                            }
                            .height(42.dp)
                            .widthIn(max = 220.dp)
                            .clip(shape)
                            .background(accent.copy(alpha = if (selected || moving) 0.19f else 0.06f))
                            .border(
                                width = if (focused) 2.dp else 1.dp,
                                color = when {
                                    focused -> Color.White.copy(alpha = 0.9f)
                                    selected || moving -> accent.copy(alpha = 0.65f)
                                    else -> Color.Transparent
                                },
                                shape = shape,
                            )
                            .semantics { this.selected = selected }
                            .combinedClickable(
                                role = Role.Tab,
                                onClick = {
                                    if (moveMode == null) onSelect(group) else moveMode.onDone()
                                },
                                onLongClickLabel = "Category options",
                                onLongClick = { if (moveMode == null) onOptions(group) },
                            )
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(6.dp).background(accent.copy(alpha = if (hidden) 0.5f else 0.9f), CircleShape))
                        Text(
                            text = displayNames[group] ?: group,
                            color = when {
                                selected -> accent
                                hidden && !focused -> TextMuted
                                else -> Color.White.copy(alpha = 0.88f)
                            },
                            fontSize = 14.sp,
                            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (moveMode != null) {
            Text(
                "← → Move   ↑ First   ↓ Last   OK Done",
                color = TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 16.dp, bottom = 5.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.09f)))
    }
}
