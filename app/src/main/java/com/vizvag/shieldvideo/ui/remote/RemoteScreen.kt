package com.vizvag.shieldvideo.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vizvag.shieldvideo.ShieldVideoApp
import com.vizvag.shieldvideo.playback.remote.RemoteDevice
import com.vizvag.shieldvideo.playback.remote.RemoteKnownDevices
import com.vizvag.shieldvideo.playback.remote.RemoteLanProbe
import com.vizvag.shieldvideo.playback.remote.RemotePlaybackMode
import com.vizvag.shieldvideo.playback.remote.RemoteReachability
import com.vizvag.shieldvideo.playback.remote.RemoteStatus
import com.vizvag.shieldvideo.playback.remote.RemoteStatusPoller
import com.vizvag.shieldvideo.playback.remote.RemoteTargetStore
import com.vizvag.shieldvideo.playback.remote.activeRoomPlayback
import com.vizvag.shieldvideo.ui.components.IconActionButton
import com.vizvag.shieldvideo.ui.components.glassInteract
import com.vizvag.shieldvideo.ui.theme.LocalScreenChrome
import com.vizvag.shieldvideo.ui.theme.TextCream
import com.vizvag.shieldvideo.ui.theme.TextMuted
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private fun deviceKey(d: RemoteDevice) = "${d.host}:${d.port}"

private val OnlineRoomText = Color(0xFFA3E6B1)
private val OnlineRoomSurface = Color(0xFF142820)
private val SelectedRoomSurface = Color(0xFF214333)

/**
 * Room picker only — tap a TV to open the **same screen** that TV is showing
 * (landing, Music, Live TV, …). No separate remote transport UI.
 */
@Composable
fun RemoteScreen(
    onBack: () -> Unit,
    onOpenRoom: (RemoteStatus?) -> Unit,
) {
    val app = ShieldVideoApp.instance
    val discovery = app.remoteDiscovery
    val client = app.remoteClient
    val nsdDevices by discovery.devices.collectAsState()
    val target by RemoteTargetStore.target.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext

    val scope = rememberCoroutineScope()
    val known = remember { RemoteKnownDevices.load(appContext) }
    val inFlight = remember { mutableSetOf<String>() }
    val health = remember { RemoteReachability() }
    var availabilityByKey by remember { mutableStateOf<Map<String, Boolean?>>(emptyMap()) }

    var live by remember { mutableStateOf(known) }
    var scanning by remember { mutableStateOf(true) }
    var statusByKey by remember { mutableStateOf<Map<String, RemoteStatus>>(emptyMap()) }
    var scanTick by remember { mutableStateOf(0) }

    val devices = remember(live, nsdDevices, availabilityByKey) {
        (live + nsdDevices).distinctBy { deviceKey(it) }
            .filter { it.host != RemoteLanProbe.ipv4Address(appContext) }
            .sortedWith(
                compareByDescending<RemoteDevice> { availabilityByKey[deviceKey(it)] == true }
                    .thenBy { it.deviceId.ifBlank { it.host }.lowercase() },
            )
    }

    suspend fun checkDevices(candidates: List<RemoteDevice>) = coroutineScope {
        candidates.distinctBy { deviceKey(it) }.map { candidate -> async {
            val key = deviceKey(candidate)
            if (!inFlight.add(key)) return@async
            try {
                val present = client.presence(candidate).getOrNull()
                availabilityByKey = availabilityByKey + (key to health.record(key, present != null))
                if (present == null) {
                    statusByKey = statusByKey - key
                    return@async
                }

                live = (live.filterNot { deviceKey(it) == key } + present)
                // Only a fresh reply from this endpoint supplies playback. A status
                // timeout does not cancel the successful presence check.
                val status = client.status(present).getOrNull()
                statusByKey = if (status == null) statusByKey - key else statusByKey + (key to status)
                if (status != null && status.deviceId.isNotBlank()) {
                    live = live.map { if (deviceKey(it) == key) it.copy(deviceId = status.deviceId) else it }
                }
                RemoteKnownDevices.remember(appContext, live.filter { availabilityByKey[deviceKey(it)] == true })
            } finally {
                inFlight.remove(key)
            }
        } }.awaitAll()
    }

    DisposableEffect(Unit) {
        discovery.clear()
        discovery.start()
        onDispose { discovery.stop() }
    }

    LaunchedEffect(scanTick) {
        scanning = true
        coroutineScope {
            launch { checkDevices(known + live + discovery.devices.value) }
            launch {
                val found = RemoteLanProbe.scan(appContext, extra = known + live)
                checkDevices(found + discovery.devices.value)
            }
        }
        scanning = false
    }

    LaunchedEffect(nsdDevices.map { deviceKey(it) }.joinToString()) {
        checkDevices(nsdDevices.filter { availabilityByKey[deviceKey(it)] != true })
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000)
            // Keep retrying devices that failed; don't remove them from the polling set.
            checkDevices(live + known + discovery.devices.value)
        }
    }

    fun openRoom(device: RemoteDevice) {
        scope.launch {
            val notice = com.vizvag.shieldvideo.ui.notice.AppNoticeBus.progress("Loading device information...", title = device.deviceId)
            val status = client.status(device).getOrNull()
            com.vizvag.shieldvideo.ui.notice.AppNoticeBus.dismiss(notice)
            if (status == null) {
                statusByKey = statusByKey - deviceKey(device)
                com.vizvag.shieldvideo.ui.notice.AppNoticeBus.error("Could not load playback information. Please try again.")
                return@launch
            }
            val named = device.copy(deviceId = status.deviceId)
            statusByKey = statusByKey + (deviceKey(named) to status)
            RemoteTargetStore.setTarget(named)
            RemoteStatusPoller.publish(status, named)
            RemoteStatusPoller.kick()
            onOpenRoom(status)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0D))
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Control a room", color = TextCream, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconActionButton(selected = false, onClick = { scanTick++ }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Scan", tint = TextCream)
                }
                IconActionButton(selected = false, onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextCream)
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (scanning) {
                "Scanning Wi‑Fi for Pallas TVs…"
            } else {
                "Tap a room to control that TV from the home screen"
            },
            color = TextMuted,
            fontSize = 14.sp,
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Rooms on Wi‑Fi", color = TextMuted, fontWeight = FontWeight.Bold)
            if (scanning) {
                Spacer(modifier = Modifier.size(10.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = LocalScreenChrome.current.accent,
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (devices.isEmpty() && !scanning) {
                item {
                    Text(
                        text = "Nothing found. Open Pallas on the TV, same Wi‑Fi, then refresh.",
                        color = TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
            items(devices, key = ::deviceKey) { device ->
                val key = deviceKey(device)
                val available = availabilityByKey[key]
                val playback = statusByKey[key].activeRoomPlayback(device, online = available == true)
                DeviceRow(
                    label = device.deviceId.ifBlank { device.host },
                    playbackLabel = playback?.let { status ->
                        val mode = when (status.mode) {
                            RemotePlaybackMode.Music -> "Music"
                            RemotePlaybackMode.NasVideo -> "Video"
                            RemotePlaybackMode.LiveTv -> "Live TV"
                            RemotePlaybackMode.Radio -> "Radio"
                            RemotePlaybackMode.YouTube -> "YouTube"
                            RemotePlaybackMode.Podcasts -> "Podcasts"
                            RemotePlaybackMode.Idle -> return@let null
                        }
                        if (status.title.isBlank()) "Playing $mode" else "$mode · ${status.title}"
                    },
                    available = available,
                    selected = target?.let(::deviceKey) == key,
                    onClick = { openRoom(device) },
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    label: String,
    playbackLabel: String?,
    available: Boolean?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val online = available == true
    val rowSurface = when {
        online && selected -> SelectedRoomSurface
        online -> OnlineRoomSurface
        else -> LocalScreenChrome.current.surface.copy(alpha = 0.55f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassInteract(focused = focused, idleSurface = rowSurface)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = online, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                color = if (online) OnlineRoomText else TextMuted,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
            )
            if (playbackLabel != null) {
                Text(playbackLabel, color = TextCream, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            text = when (available) {
                true -> "ONLINE"
                false -> "OFFLINE"
                null -> "CHECKING"
            },
            color = if (online) OnlineRoomText else TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
