// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.cockpit.CockpitSource

// Più stretti dei 48 dp di Material: sette comandi devono stare anche su un telefono
private val KEY = 40.dp

/** I comandi del video mandato sul cockpit, nella home della Main: c'è solo finché il video è di là. */
@Composable
fun CockpitBar() {
    if (CockpitSource.url == null) return
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(
                CockpitSource.title.ifBlank { stringResource(R.string.cockpit_playing) },
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = { CockpitSource.command(CockpitSource.Command.FIT) }) {
                    val label = when (CockpitSource.fit) {
                        "fill" -> R.string.video_fill
                        "stretch" -> R.string.video_stretch
                        else -> R.string.video_fit
                    }
                    Text(stringResource(label), fontSize = 12.sp, maxLines = 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (CockpitSource.canSkip) {
                        CockpitKey(Icons.Default.SkipPrevious, R.string.cockpit_previous, CockpitSource.Command.PREVIOUS)
                    }
                    IconButton(onClick = { CockpitSource.command(CockpitSource.Command.BACK) }, modifier = Modifier.size(KEY)) {
                        Icon(Icons.Default.Replay10, "−10 s", modifier = Modifier.size(24.dp))
                    }
                    CockpitKey(
                        if (CockpitSource.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        R.string.cockpit_play_pause, CockpitSource.Command.TOGGLE, 30.dp,
                    )
                    IconButton(onClick = { CockpitSource.command(CockpitSource.Command.FORWARD) }, modifier = Modifier.size(KEY)) {
                        Icon(Icons.Default.Forward10, "+10 s", modifier = Modifier.size(24.dp))
                    }
                    if (CockpitSource.canSkip) {
                        CockpitKey(Icons.Default.SkipNext, R.string.cockpit_next, CockpitSource.Command.NEXT)
                    }
                }
                IconButton(onClick = { CockpitSource.stop() }, modifier = Modifier.size(KEY)) {
                    Icon(Icons.Default.Close, stringResource(R.string.cockpit_stop), modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun CockpitKey(icon: ImageVector, label: Int, command: CockpitSource.Command, size: Dp = 24.dp) {
    IconButton(onClick = { CockpitSource.command(command) }, modifier = Modifier.size(KEY)) {
        Icon(icon, stringResource(label), modifier = Modifier.size(size))
    }
}
