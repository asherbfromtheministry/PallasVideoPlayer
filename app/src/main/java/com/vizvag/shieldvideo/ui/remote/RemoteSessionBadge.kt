package com.vizvag.shieldvideo.ui.remote

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.vizvag.shieldvideo.playback.remote.RemoteStatus
import com.vizvag.shieldvideo.ui.theme.CardSurface
import com.vizvag.shieldvideo.ui.theme.LocalScreenChrome
import com.vizvag.shieldvideo.ui.theme.TextCream
import kotlin.math.roundToInt

/** Tiny floating chip while a phone/tablet is controlling a room. Drag to keep it off controls. */
@Composable
fun BoxScope.RemoteSessionBadge(
    room: String,
    nowPlaying: RemoteStatus?,
    parentSize: IntSize,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val saved = remember { RemoteBannerPositionStore.load(context) }
    var x by remember { mutableFloatStateOf(Float.NaN) }
    var y by remember { mutableFloatStateOf(Float.NaN) }
    var badgeSize by remember { mutableStateOf(IntSize.Zero) }

    val margin = with(density) { 8.dp.toPx() }
    val endMargin = with(density) { 10.dp.toPx() }
    val minX = margin
    val minY = margin
    val maxX = (parentSize.width - badgeSize.width - endMargin).toFloat().coerceAtLeast(minX)
    val maxY = (parentSize.height - badgeSize.height - margin).toFloat().coerceAtLeast(minY)

    LaunchedEffect(parentSize, badgeSize, minX, minY, maxX, maxY) {
        if (parentSize.width <= 0 || badgeSize.width <= 0) return@LaunchedEffect
        if (x.isNaN() || y.isNaN()) {
            val fx = saved?.first ?: 1f
            val fy = saved?.second ?: 0f
            x = minX + fx * (maxX - minX)
            y = minY + fy * (maxY - minY)
        } else {
            x = x.coerceIn(minX, maxX)
            y = y.coerceIn(minY, maxY)
        }
    }

    val posX = rememberUpdatedState(x)
    val posY = rememberUpdatedState(y)
    val boundsMinX = rememberUpdatedState(minX)
    val boundsMinY = rememberUpdatedState(minY)
    val boundsMaxX = rememberUpdatedState(maxX)
    val boundsMaxY = rememberUpdatedState(maxY)

    val placed = !x.isNaN() && !y.isNaN()
    val drawX = if (placed) x.coerceIn(minX, maxX) else 0f
    val drawY = if (placed) y.coerceIn(minY, maxY) else 0f

    Row(
        modifier = Modifier
            .then(
                if (placed) {
                    Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(drawX.roundToInt(), drawY.roundToInt()) }
                } else {
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 10.dp)
                }
            )
            .onSizeChanged { badgeSize = it }
            .zIndex(8f)
            .heightIn(max = 28.dp)
            .wrapContentWidth()
            .widthIn(max = 280.dp)
            .background(CardSurface.copy(alpha = 0.92f), RoundedCornerShape(14.dp))
            .border(1.dp, LocalScreenChrome.current.accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    var dragging = false
                    val slop = viewConfiguration.touchSlop
                    var accumulated = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.changedToUpIgnoreConsumed()) {
                            if (dragging) {
                                val spanX = (boundsMaxX.value - boundsMinX.value).coerceAtLeast(1f)
                                val spanY = (boundsMaxY.value - boundsMinY.value).coerceAtLeast(1f)
                                val fx = ((posX.value - boundsMinX.value) / spanX).coerceIn(0f, 1f)
                                val fy = ((posY.value - boundsMinY.value) / spanY).coerceIn(0f, 1f)
                                RemoteBannerPositionStore.save(context, fx, fy)
                            }
                            break
                        }
                        val delta = change.positionChangeIgnoreConsumed()
                        if (delta == Offset.Zero) continue
                        accumulated += delta
                        if (!dragging) {
                            if (accumulated.getDistance() > slop) {
                                dragging = true
                                val startX = posX.value.let { if (it.isNaN()) boundsMaxX.value else it }
                                val startY = posY.value.let { if (it.isNaN()) boundsMinY.value else it }
                                x = (startX + accumulated.x).coerceIn(boundsMinX.value, boundsMaxX.value)
                                y = (startY + accumulated.y).coerceIn(boundsMinY.value, boundsMaxY.value)
                                change.consume()
                            }
                        } else {
                            x = (posX.value + delta.x).coerceIn(boundsMinX.value, boundsMaxX.value)
                            y = (posY.value + delta.y).coerceIn(boundsMinY.value, boundsMaxY.value)
                            change.consume()
                        }
                    }
                }
            }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.DragIndicator,
            contentDescription = "Move",
            tint = TextCream.copy(alpha = 0.55f),
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = if (nowPlaying != null) {
                "▶ ${nowPlaying.title.ifBlank { room }}"
            } else {
                room
            },
            color = TextCream,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
        if (nowPlaying != null) {
            val playing = nowPlaying.isPlaying
            Icon(
                imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
                tint = Color.White,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(LocalScreenChrome.current.accent.copy(alpha = 0.35f))
                    .clickable(onClick = onToggle)
                    .padding(3.dp),
            )
            Icon(
                imageVector = Icons.Filled.Stop,
                contentDescription = "Stop",
                tint = Color.White,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .clickable(onClick = onStop)
                    .padding(3.dp),
            )
        }
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = "Disconnect",
            tint = LocalScreenChrome.current.accent,
            modifier = Modifier
                .size(20.dp)
                .clickable(onClick = onDisconnect)
                .padding(2.dp),
        )
    }
}

private object RemoteBannerPositionStore {
    private const val PREFS = "remote_banner_position"
    private const val KEY_X = "fx"
    private const val KEY_Y = "fy"

    fun load(context: Context): Pair<Float, Float>? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_X) || !prefs.contains(KEY_Y)) return null
        return prefs.getFloat(KEY_X, 1f) to prefs.getFloat(KEY_Y, 0f)
    }

    fun save(context: Context, fx: Float, fy: Float) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_X, fx)
            .putFloat(KEY_Y, fy)
            .apply()
    }
}
