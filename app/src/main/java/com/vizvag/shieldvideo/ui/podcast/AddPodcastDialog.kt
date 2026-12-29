package com.vizvag.shieldvideo.ui.podcast

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vizvag.shieldvideo.data.podcast.PodcastDirectory
import com.vizvag.shieldvideo.data.podcast.PodcastShow
import com.vizvag.shieldvideo.ui.theme.CardSurface
import com.vizvag.shieldvideo.ui.theme.TextMuted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun AddPodcastDialog(
    subscriptions: List<PodcastShow>,
    onAdd: suspend (PodcastShow) -> Result<PodcastShow>,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<PodcastShow>()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var addingId by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val feeds = subscriptions.map { it.feedUrl.trim().lowercase() }.toSet()

    fun search() {
        searchJob?.cancel()
        error = null
        notice = null
        results = emptyList()
        searching = true
        searched = true
        searchJob = scope.launch {
            try {
                results = PodcastDirectory.search(query)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = e.message ?: "Unable to search. Please try again."
            } finally {
                searching = false
            }
        }
    }

    Dialog(
        onDismissRequest = { if (addingId == null) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.9f)
                .background(CardSurface, RoundedCornerShape(16.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Add podcast", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Search for a podcast, or paste an RSS feed address.", color = TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        searchJob?.cancel()
                        searching = false
                        query = it
                        results = emptyList()
                        searched = false
                        error = null
                        notice = null
                    },
                    label = { Text("Podcast name or RSS address") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    enabled = addingId == null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    ),
                )
                Button(onClick = { search() }, enabled = query.isNotBlank() && !searching && addingId == null) {
                    Text(if (searching) "Searching…" else "Search")
                }
                TextButton(onClick = onDismiss, enabled = addingId == null) { Text("Close") }
            }
            error?.let { Text(it, color = Color(0xFFFF8A80)) }
            notice?.let { Text(it, color = Color.White) }
            if (searched && !searching && error == null && results.isEmpty()) {
                Text("No podcasts found. Try another name or an RSS feed address.", color = TextMuted)
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(results, key = { it.id }) { show ->
                    val subscribed = show.feedUrl.trim().lowercase() in feeds
                    OutlinedButton(
                        onClick = {
                            addingId = show.id
                            error = null
                            scope.launch {
                                try {
                                    onAdd(show).fold(
                                        onSuccess = { notice = "Added ${it.title}. Close to browse its episodes." },
                                        onFailure = { error = it.message ?: "Unable to add podcast" },
                                    )
                                } finally {
                                    addingId = null
                                }
                            }
                        },
                        enabled = !subscribed && addingId == null,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(show.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(show.genres.joinToString(" · ").ifBlank { show.feedUrl },
                                color = TextMuted, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(16.dp))
                        Text(when {
                            subscribed -> "Added"
                            addingId == show.id -> "Adding…"
                            else -> "Add"
                        })
                    }
                }
            }
        }
    }
}