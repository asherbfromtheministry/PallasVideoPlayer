package com.vizvag.shieldvideo.ui.music

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vizvag.shieldvideo.music.data.MusicDownloadProgress
import java.util.Locale

@Composable
internal fun MusicDownloadsDialog(state: MusicDownloadProgress, onClose: () -> Unit, onCancel: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            val availableHeight = maxHeight
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = availableHeight)
                        .verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Music downloads", fontSize = 22.sp)
                    Text(if (state.active) "File ${state.completed + state.failed + 1} of ${state.total}" else state.summary)
                    if (state.currentFile.isNotBlank()) Text(state.currentFile)
                    if (state.active) {
                        val fraction = state.fileFraction
                        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        fun size(bytes: Long) = String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
                        Text("${size(state.bytes)} / ${state.totalBytes?.let { size(it) } ?: "unknown size"}" +
                            (fraction?.let { " - ${(it * 100).toInt()}%" } ?: ""))
                        Text("Overall: ${(state.overallFraction * 100).toInt()}% - ${state.completed} saved, ${state.failed} failed")
                        LinearProgressIndicator(progress = { state.overallFraction }, modifier = Modifier.fillMaxWidth())
                    }
                    state.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (state.total > 0) Text("Saved files: Music/Pallas (app Music folder on older devices)", fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                            Text(if (state.active) "Hide" else "Close")
                        }
                        if (state.active) OutlinedButton(onClick = onCancel) { Text("Stop downloads") }
                    }
                }
            }
        }
    }
}
