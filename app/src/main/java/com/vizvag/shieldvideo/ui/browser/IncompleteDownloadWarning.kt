package com.vizvag.shieldvideo.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vizvag.shieldvideo.data.smb.SmbEntry

@Composable
internal fun IncompleteDownloadWarning(entry: SmbEntry) {
    if (!entry.possiblyIncomplete) return
    Text(
        text = entry.downloadWarning,
        color = Color(0xFFFFC56B), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth()
            .background(Color(0xDD3A2A0F), RoundedCornerShape(8.dp)).padding(12.dp),
    )
}
