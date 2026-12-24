package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.platform.BackgroundDownloadManager
import com.xnotes.platform.DownloadStatus
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * Compact top-right pill showing live parallel background download progress,
 * or "Done" once all downloads complete, until they have been imported or cleared.
 * Tapping opens the Downloads manager.
 */
@Composable
internal fun DownloadStatusPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val items by BackgroundDownloadManager.items.collectAsState()
    val active = items.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
    val done = items.filter { it.status == DownloadStatus.DONE && !it.imported }
    if (active.isEmpty() && done.isEmpty()) return

    val palette = LocalPalette.current
    val accent = palette.accent.toComposeColor()
    val shape = RoundedCornerShape(16.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, if (active.isNotEmpty()) accent else palette.border.toComposeColor(), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (active.isNotEmpty()) {
            val known = active.filter { it.totalBytes > 0L }
            val fraction = if (known.isNotEmpty()) {
                val sumDone = known.sumOf { it.bytesDownloaded }
                val sumTotal = known.sumOf { it.totalBytes }.coerceAtLeast(1L)
                (sumDone.toFloat() / sumTotal.toFloat()).coerceIn(0f, 1f)
            } else null

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (fraction != null) {
                        "DL ${active.size} · ${(fraction * 100).toInt()}%"
                    } else {
                        "DL ${active.size}…"
                    },
                    color = palette.text.toComposeColor(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.width(56.dp),
                        color = accent,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.width(56.dp),
                        color = accent,
                    )
                }
            }
        } else if (done.isNotEmpty()) {
            Icon(XnotesIcons.check, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(
                text = "Done (${done.size})",
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
