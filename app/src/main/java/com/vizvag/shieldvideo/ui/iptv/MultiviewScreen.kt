package com.vizvag.shieldvideo.ui.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import com.vizvag.shieldvideo.data.iptv.IptvChannel
import com.vizvag.shieldvideo.data.iptv.IptvDefaults
import com.vizvag.shieldvideo.data.iptv.IptvFavoritesStore
import com.vizvag.shieldvideo.data.iptv.IptvRepository
import com.vizvag.shieldvideo.data.iptv.IptvWatchHistoryStore
import com.vizvag.shieldvideo.data.settings.SettingsRepository
import com.vizvag.shieldvideo.playback.iptv.MultiviewAudioRouter
import com.vizvag.shieldvideo.ui.components.IconActionButton
import com.vizvag.shieldvideo.ui.components.glassInteract
import com.vizvag.shieldvideo.ui.theme.LocalScreenChrome
import com.vizvag.shieldvideo.ui.theme.CardSurface
import com.vizvag.shieldvideo.ui.theme.TextMuted
import com.vizvag.shieldvideo.ui.theme.rememberTvFeedback
import kotlinx.coroutines.delay

private enum class MultiviewLayout(val label: String, val paneCount: Int) {
    SideBySide("2x", 2),
    MainAndSmall("Main + Small", 2),
    Quad("4x", 4),
}

@Composable
fun MultiviewScreen(
    settingsRepository: SettingsRepository,
    iptvRepository: IptvRepository,
    favorites: IptvFavoritesStore,
    watchHistory: IptvWatchHistoryStore,
    onBack: () -> Unit
) {
    // The main IPTV player must not continue playing behind independent panes.
    DisposableEffect(Unit) {
        com.vizvag.shieldvideo.ShieldVideoApp.instance.iptvPlayback.stop()
        onDispose { }
    }
    val catalog by iptvRepository.catalog.collectAsState()
    val settings = remember { settingsRepository.load() }
    val playlistId = settings.activeIptvPlaylist().id
    val favIds = remember(playlistId, favorites, catalog.channels, catalog.playlistId) {
        val channels = catalog.channels.takeIf { catalog.playlistId == playlistId }.orEmpty()
        favorites.savedIdsByChannelId(playlistId, channels).keys
    }
    val recentIds = remember(playlistId, watchHistory) {
        watchHistory.channelIds(playlistId)
    }
    val pickerGroups = remember(catalog.groups) { multiviewPickerGroups(catalog.groups) }
    val slots = remember { mutableStateListOf<IptvChannel?>().apply { repeat(4) { add(null) } } }
    var assigningSlot by remember { mutableStateOf<Int?>(null) }
    var layout by remember { mutableStateOf(MultiviewLayout.SideBySide) }
    var activePane by remember { mutableStateOf(0) }
    var mainPane by remember { mutableStateOf(0) }
    val audioRouter = remember { MultiviewAudioRouter() }
    var toolbarVisible by remember { mutableStateOf(true) }
    var activityEpoch by remember { mutableStateOf(0L) }
    var toolbarFocused by remember { mutableStateOf(false) }
    var focusToolbar by remember { mutableStateOf(false) }
    var consumeWakeSelect by remember { mutableStateOf(false) }
    val toolbarFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(activityEpoch, assigningSlot, toolbarFocused) {
        if (assigningSlot != null) return@LaunchedEffect
        toolbarVisible = true
        if (toolbarFocused) return@LaunchedEffect
        delay(4_000)
        toolbarVisible = false
    }
    LaunchedEffect(focusToolbar) {
        if (focusToolbar) {
            androidx.compose.runtime.withFrameNanos { }
            if (!focusManager.moveFocus(FocusDirection.Up)) toolbarFocus.requestFocus()
            focusToolbar = false
        }
    }

    BackHandler {
        if (assigningSlot != null) assigningSlot = null else onBack()
    }

    Box(modifier = Modifier.fillMaxSize()
        .onPreviewKeyEvent { event ->
            val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
            if (consumeWakeSelect && select) {
                if (event.type == KeyEventType.KeyUp) consumeWakeSelect = false
                return@onPreviewKeyEvent true
            }
            if (event.type == KeyEventType.KeyDown && assigningSlot == null) {
                val hidden = !toolbarVisible
                toolbarVisible = true
                activityEpoch++
                if (hidden && select && layout != MultiviewLayout.MainAndSmall) {
                    consumeWakeSelect = true
                    return@onPreviewKeyEvent true
                }
                val topPane = layout != MultiviewLayout.Quad || activePane < 2
                if (hidden && topPane && event.key == Key.DirectionUp) {
                    focusToolbar = true
                    return@onPreviewKeyEvent true
                }
            }
            false
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.pressed }) {
                        if (!toolbarVisible && assigningSlot == null && layout != MultiviewLayout.MainAndSmall) {
                            event.changes.forEach { it.consume() }
                        }
                        toolbarVisible = true
                        activityEpoch++
                    }
                }
            }
        }
    ) {
        if (assigningSlot != null) {
            ChannelPicker(
                groups = pickerGroups,
                allChannels = catalog.channels,
                favIds = favIds,
                recentIds = recentIds,
                onPick = { ch ->
                    watchHistory.record(playlistId, ch.id)
                    val slot = assigningSlot!!
                    slots[slot] = ch
                    activePane = slot
                    assigningSlot = null
                },
                onCancel = { assigningSlot = null }
            )
        } else {
            AnimatedVisibility(
                visible = toolbarVisible,
                modifier = Modifier.zIndex(1f),
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(250)),
            ) {
                MultiviewTopBar(
                    layout = layout,
                    backFocusRequester = toolbarFocus,
                    modifier = Modifier.onFocusChanged { toolbarFocused = it.hasFocus }.focusGroup(),
                    onBack = onBack,
                    onLayoutChange = { nextLayout ->
                        if (nextLayout == MultiviewLayout.MainAndSmall && layout != nextLayout) {
                            mainPane = if (activePane < nextLayout.paneCount && slots[activePane] != null) {
                                activePane
                            } else {
                                (0 until nextLayout.paneCount).firstOrNull { slots[it] != null } ?: 0
                            }
                        }
                        layout = nextLayout
                        if (activePane >= nextLayout.paneCount) activePane = 0
                    },
                )
            }
            MultiviewGrid(
                layout = layout,
                audioRouter = audioRouter,
                showFocusIndicator = toolbarVisible,
                slots = slots,
                activePane = activePane,
                mainPane = mainPane,
                onPaneFocused = { activePane = it },
                onPromote = { mainPane = it },
                onAssign = { assigningSlot = it },
            )
        }
    }
}

@Composable
private fun MultiviewTopBar(
    layout: MultiviewLayout,
    backFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onLayoutChange: (MultiviewLayout) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconActionButton(selected = false, onClick = onBack, focusModifier = Modifier.focusRequester(backFocusRequester)) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            "Multiview",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        MultiviewLayout.entries.forEach { option ->
            MultiviewLayoutChip(
                label = option.label,
                selected = layout == option,
                onClick = { onLayoutChange(option) },
            )
        }
    }
}

@Composable
private fun MultiviewLayoutChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val feedback = rememberTvFeedback()
    val chrome = LocalScreenChrome.current
    Text(
        text = label,
        color = Color.White,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .glassInteract(focused = focused, selected = selected)
            .onFocusChanged {
                val gained = it.isFocused && !focused
                focused = it.isFocused
                if (gained) feedback.focus()
            }
            .clickable(role = Role.Button, onClick = {
                feedback.click()
                onClick()
            })
            .semantics {
                role = Role.Button
                contentDescription = "$label layout"
            }
            .background(if (selected) chrome.accent.copy(alpha = 0.35f) else CardSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

@Composable
private fun MultiviewGrid(
    layout: MultiviewLayout,
    audioRouter: MultiviewAudioRouter,
    showFocusIndicator: Boolean,
    slots: List<IptvChannel?>,
    activePane: Int,
    mainPane: Int,
    onPaneFocused: (Int) -> Unit,
    onPromote: (Int) -> Unit,
    onAssign: (Int) -> Unit,
) {
    val paneFocusRequesters = remember { List(slots.size) { FocusRequester() } }
    var focusedPane by remember { mutableStateOf<Int?>(null) }
    val mainAndSmall = layout == MultiviewLayout.MainAndSmall
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val audiblePane = when {
        lifecycleState != Lifecycle.State.RESUMED -> null
        mainAndSmall -> mainPane
        else -> focusedPane
    }
    SideEffect { audioRouter.focus(audiblePane) }

    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { paneFocusRequesters[activePane.coerceIn(0, layout.paneCount - 1)].requestFocus() }
    }

    val swapProgress = if (mainAndSmall) {
        animateFloatAsState(mainPane.toFloat(), tween(350), label = "Multiview pane swap").value
    } else {
        0f
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().padding(top = 60.dp, start = 8.dp, end = 8.dp, bottom = 8.dp),
        contentAlignment = if (mainAndSmall) AbsoluteAlignment.TopLeft else Alignment.TopStart,
    ) {
        val gap = 8.dp
        val gridWidth = (maxWidth - gap).coerceAtLeast(0.dp) / 2
        val gridHeight = if (layout == MultiviewLayout.Quad) {
            (maxHeight - gap).coerceAtLeast(0.dp) / 2
        } else {
            maxHeight
        }
        val videoAspect = 16f / 9f
        val stageWidth = minOf(maxWidth, maxHeight * videoAspect)
        val stageHeight = stageWidth / videoAspect
        val stageLeft = (maxWidth - stageWidth) / 2
        val stageTop = (maxHeight - stageHeight) / 2
        val mainWidth = stageWidth * 0.65f
        val smallWidth = stageWidth * 0.44f
        val paneOrder = if (mainAndSmall) listOf(mainPane, 1 - mainPane) else (0 until layout.paneCount).toList()
        for (slot in paneOrder) {
            key(slot) {
                val isSmall = mainAndSmall && slot != mainPane
                val channel = slots[slot]
                val canPromote = isSmall && channel != null
                val paneModifier = if (mainAndSmall) {
                    val smallFraction = if (slot == 0) swapProgress else 1f - swapProgress
                    // Opposite arcs keep both panes visible at the midpoint of the swap.
                    val verticalTravel = smallFraction * (1f - smallFraction)
                    val yFraction = if (slot == 0) smallFraction - verticalTravel else smallFraction + verticalTravel
                    val width = lerp(mainWidth, smallWidth, smallFraction)
                    val height = width / videoAspect
                    Modifier
                        .zIndex(if (isSmall) 0f else 1f)
                        .absoluteOffset(
                            x = stageLeft + (stageWidth - width) * smallFraction,
                            y = stageTop + (stageHeight - height) * yFraction,
                        )
                        .size(width, height)
                } else {
                    Modifier
                        .offset(x = (gridWidth + gap) * (slot % 2), y = (gridHeight + gap) * (slot / 2))
                        .size(gridWidth, gridHeight)
                }
                StreamPane(
                    channel = channel,
                    slotIndex = slot,
                    onClick = { if (canPromote) onPromote(slot) else onAssign(slot) },
                    modifier = paneModifier,
                    focusRequester = paneFocusRequesters[slot],
                    mainAndSmall = mainAndSmall,
                    canPromote = canPromote,
                    showFocusIndicator = showFocusIndicator,
                    audioRouter = audioRouter,
                    onFocusChanged = { hasFocus ->
                        if (hasFocus) {
                            focusedPane = slot
                            onPaneFocused(slot)
                        } else if (focusedPane == slot) {
                            focusedPane = null
                        }
                    },
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun StreamPane(
    channel: IptvChannel?,
    slotIndex: Int,
    onClick: () -> Unit,
    modifier: Modifier,
    focusRequester: FocusRequester,
    mainAndSmall: Boolean,
    canPromote: Boolean,
    showFocusIndicator: Boolean,
    audioRouter: MultiviewAudioRouter,
    onFocusChanged: (Boolean) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val paneController = remember(slotIndex, channel?.streamUrl) {
        channel?.let {
            com.vizvag.shieldvideo.playback.iptv.IptvPlaybackController(
                com.vizvag.shieldvideo.ShieldVideoApp.instance, independentPane = true,
            ).also {
                it.player.volume = 0f
                it.player.trackSelectionParameters = it.player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true).build()
            }
        }
    }
    val player = paneController?.player
    var focused by remember { mutableStateOf(false) }
    val focusAlpha = animateFloatAsState(
        targetValue = if (focused && showFocusIndicator) 1f else 0f,
        animationSpec = tween(250),
        label = "Multiview focus outline",
    )
    val paneShape = RoundedCornerShape(12.dp)
    val focusColor = LocalScreenChrome.current.accent.copy(alpha = 0.9f)
    val feedback = rememberTvFeedback()

    DisposableEffect(player, audioRouter) {
        val p = player
        if (p != null) {
            val tracksListener = object : androidx.media3.common.Player.Listener {
                override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                    if (com.vizvag.shieldvideo.BuildConfig.DEBUG) {
                        val selected = tracks.groups.any { it.type == androidx.media3.common.C.TRACK_TYPE_AUDIO && it.isSelected }
                        android.util.Log.d("MultiviewAudio", "pane=$slotIndex selectedAudio=$selected")
                    }
                }
            }
            p.addListener(tracksListener)
            audioRouter.attach(slotIndex, p) { enabled ->
                // Track disabling stops passthrough output too; volume alone cannot guarantee silence.
                p.volume = 0f
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, !enabled).build()
                if (enabled) p.volume = 1f
                if (com.vizvag.shieldvideo.BuildConfig.DEBUG) android.util.Log.d("MultiviewAudio", "pane=$slotIndex audioEnabled=$enabled")
            }
            onDispose {
                audioRouter.detach(slotIndex, p)
                p.removeListener(tracksListener)
            }
        } else onDispose { }
    }

    DisposableEffect(player, lifecycleOwner) {
        val p = player
        if (p != null) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE,
                    Lifecycle.Event.ON_STOP -> {
                        audioRouter.blur(slotIndex)
                        paneController?.stop()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        if (channel != null) {
                            paneController?.playChannel(channel.id, channel.name, channel.streamUrl)
                        }
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                audioRouter.detach(slotIndex, p)
                p.playWhenReady = false
                paneController?.release()
            }
        } else {
            onDispose { }
        }
    }

    if (player != null && channel != null) {
        BindIptvStream(player = player, channel = channel, controller = paneController!!)
    }

    Box(
        modifier = modifier
            .then(if (mainAndSmall) Modifier else Modifier.padding(6.dp))
            .clip(paneShape)
            .background(Color.Black)
            .focusRequester(focusRequester)
            .onFocusChanged {
                if (focused == it.hasFocus) return@onFocusChanged
                focused = it.hasFocus
                onFocusChanged(focused)
                if (focused) feedback.focus()
            }
            .onPreviewKeyEvent { event ->
                val isSelect = event.key == Key.DirectionCenter ||
                    event.key == Key.Enter ||
                    event.key == Key.NumPadEnter
                if (isSelect) {
                    if (event.type == KeyEventType.KeyUp) {
                        feedback.click()
                        onClick()
                    }
                    true
                } else {
                    false
                }
            }
            .focusable()
            // Pointer clicks remain enabled; the explicit pane node is the sole focus owner.
            .focusProperties { canFocus = false }
            .clickable(onClick = {
                val wasFocused = focused
                if (!wasFocused) focusRequester.requestFocus()
                if (mainAndSmall || wasFocused) onClick()
            })
            .semantics {
                role = Role.Button
                contentDescription = when {
                    channel == null -> "Empty pane. OK to select channel"
                    canPromote -> "${channel.name}. OK to make main"
                    else -> "${channel.name}. OK to change channel"
                }
            }
    ) {
        if (player != null && channel != null) {
            IptvPlayerSurface(
                player = player,
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { canFocus = false },
            )
            val channelLabelPosition = if (canPromote) {
                Modifier.align(AbsoluteAlignment.TopRight)
                    .fillMaxWidth(0.78f)
                    .wrapContentWidth(AbsoluteAlignment.Right)
            } else {
                Modifier.align(Alignment.TopStart)
            }
            Text(
                text = channel.name,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = channelLabelPosition
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            if (canPromote && focused) {
                Text(
                    text = "OK to make main",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Pane ${slotIndex + 1}",
                        color = TextMuted,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "OK → select channel",
                        color = TextMuted,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = focusAlpha.value }
                .border(2.dp, focusColor, paneShape),
        )
    }
}

@Composable
private fun ChannelPicker(
    groups: List<String>,
    allChannels: List<IptvChannel>,
    favIds: Set<String>,
    recentIds: List<String>,
    onPick: (IptvChannel) -> Unit,
    onCancel: () -> Unit
) {
    var selectedGroup by remember { mutableStateOf(IptvDefaults.FAVORITES_GROUP) }
    val channels = remember(selectedGroup, allChannels, favIds, recentIds) {
        val list = channelsForPickerGroup(selectedGroup, allChannels, favIds, recentIds)
        if (selectedGroup == IptvDefaults.RECENTS_GROUP) list
        else list.sortedBy { it.name.lowercase() }
    }
    val groupListState = rememberLazyListState()
    val channelListState = rememberLazyListState()
    val cancelFocus = remember { FocusRequester() }
    val groupFocusRequesters = remember(groups) { groups.map { FocusRequester() } }
    val firstChannelFocus = remember { FocusRequester() }
    val feedback = rememberTvFeedback()

    LaunchedEffect(Unit) {
        delay(60)
        when {
            groups.isNotEmpty() -> runCatching { groupFocusRequesters.first().requestFocus() }
            else -> runCatching { cancelFocus.requestFocus() }
        }
    }

    LaunchedEffect(selectedGroup) {
        channelListState.scrollToItem(0)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(CardSurface)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pick channel", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            var cancelFocused by remember { mutableStateOf(false) }
            Text(
                "Cancel",
                color = LocalScreenChrome.current.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .glassInteract(focused = cancelFocused, selected = false)
                    .focusRequester(cancelFocus)
                    .onFocusChanged {
                        val gained = it.isFocused && !cancelFocused
                        cancelFocused = it.isFocused
                        if (gained) feedback.focus()
                    }
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        Text(
            "Left: groups · Right: channels · OK to assign",
            color = TextMuted,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))
        if (allChannels.isEmpty()) {
            Text("Load Live TV first so the playlist is cached.", color = TextMuted)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LazyColumn(
                    state = groupListState,
                    modifier = Modifier
                        .width(220.dp)
                        .focusProperties { canFocus = false }
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(groups, key = { _, g -> g }) { index, group ->
                        val groupChannels = remember(group, allChannels, favIds, recentIds) {
                            channelsForPickerGroup(group, allChannels, favIds, recentIds)
                        }
                        PickerGroupRow(
                            label = pickerGroupLabel(group),
                            selected = group == selectedGroup,
                            focusRequester = groupFocusRequesters[index],
                            onFocused = { selectedGroup = group },
                            onActivate = {
                                selectedGroup = group
                                if (groupChannels.isNotEmpty()) {
                                    runCatching { firstChannelFocus.requestFocus() }
                                }
                            },
                        )
                    }
                }
                LazyColumn(
                    state = channelListState,
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties { canFocus = false }
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (channels.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                when (selectedGroup) {
                                    IptvDefaults.FAVORITES_GROUP -> "No favorites — star channels in Live TV"
                                    IptvDefaults.RECENTS_GROUP -> "No recent channels — watch Live TV or assign a channel here"
                                    else -> "No channels in this group"
                                },
                                color = TextMuted,
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            )
                        }
                    } else {
                        itemsIndexed(channels, key = { _, ch -> ch.id }) { index, ch ->
                            PickerChannelRow(
                                channel = ch,
                                focusRequester = if (index == 0) firstChannelFocus else null,
                                onPick = { onPick(ch) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerGroupRow(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onActivate: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val feedback = rememberTvFeedback()
    val chrome = LocalScreenChrome.current
    Text(
        text = label,
        color = Color.White,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        fontSize = 14.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> chrome.accent.copy(alpha = 0.28f)
                    else -> Color.Transparent
                },
            )
            .glassInteract(focused = focused, selected = selected)
            .focusRequester(focusRequester)
            .onFocusChanged {
                val gained = it.isFocused && !focused
                focused = it.isFocused
                if (it.isFocused) onFocused()
                if (gained) feedback.focus()
            }
            .clickable {
                feedback.click()
                onActivate()
            }
            .padding(vertical = 10.dp, horizontal = 10.dp)
    )
}

@Composable
private fun PickerChannelRow(
    channel: IptvChannel,
    focusRequester: FocusRequester?,
    onPick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val feedback = rememberTvFeedback()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .glassInteract(focused = focused, selected = focused)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged {
                val gained = it.isFocused && !focused
                focused = it.isFocused
                if (gained) feedback.focus()
            }
            .clickable {
                feedback.click()
                onPick()
            }
            .padding(vertical = 10.dp, horizontal = 8.dp)
    ) {
        Text(
            text = channel.name,
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        ReliabilityChip(channel.id)
    }
}

private fun multiviewPickerGroups(catalogGroups: List<String>): List<String> = buildList {
    add(IptvDefaults.FAVORITES_GROUP)
    add(IptvDefaults.RECENTS_GROUP)
    add(IptvDefaults.ALL_GROUP)
    addAll(catalogGroups)
}

private fun pickerGroupLabel(group: String): String = when (group) {
    IptvDefaults.FAVORITES_GROUP -> "Favorites"
    IptvDefaults.RECENTS_GROUP -> "Recents"
    IptvDefaults.ALL_GROUP -> "All channels"
    else -> group
}

private fun channelsForPickerGroup(
    group: String,
    allChannels: List<IptvChannel>,
    favIds: Set<String>,
    recentIds: List<String>,
): List<IptvChannel> = when (group) {
    IptvDefaults.FAVORITES_GROUP -> allChannels.filter { it.id in favIds }
    IptvDefaults.RECENTS_GROUP -> {
        val byId = allChannels.associateBy { it.id }
        recentIds.mapNotNull { byId[it] }
    }
    IptvDefaults.ALL_GROUP -> allChannels
    else -> allChannels.filter { it.group.equals(group, ignoreCase = true) }
}
