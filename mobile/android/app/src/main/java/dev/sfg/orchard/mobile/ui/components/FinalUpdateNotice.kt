/*
 * Copyright (C) 2026 SFG545
 *
 * This file is part of Orchard.
 *
 * Orchard is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * Orchard is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU Affero General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Orchard. If not, see <https://www.gnu.org/licenses/>.
 */

package dev.sfg.orchard.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.sfg.orchard.mobile.DISCORD_INVITE_URL
import kotlinx.coroutines.delay

private data class NoticePage(val title: String, val body: String)

private val pages = listOf(
    NoticePage(
        "This version of Orchard is no longer getting updates",
        "This is the final update for this version. All future Orchard update announcements will be posted on Discord.",
    ),
    NoticePage(
        "What’s coming in Orchard Mobile v2",
        "Orchard Mobile v2 is being rewritten for Android and iOS on a new codebase. " +
            "It will bring Adaptive Mix v2, a new updater, and performance optimizations.",
    ),
    NoticePage(
        "Final warning: follow Orchard on Discord",
        "This version won’t receive another update. You’ll need to follow the Orchard Discord for future release announcements and download links.",
    ),
)

@Composable
internal fun FinalUpdateNotice(onAcknowledged: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var secondsLeft by remember { mutableIntStateOf(5) }
    val page = pages[step]
    val lastStep = step == pages.lastIndex

    LaunchedEffect(step) {
        while (secondsLeft > 0) {
            delay(1_000L)
            secondsLeft -= 1
        }
    }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(page.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Final update · ${step + 1} of ${pages.size}", style = MaterialTheme.typography.labelMedium)
                Text(page.body)
            }
        },
        confirmButton = {
            if (lastStep) {
                Button(
                    enabled = secondsLeft == 0,
                    onClick = {
                        runCatching { uriHandler.openUri(DISCORD_INVITE_URL) }.onSuccess { onAcknowledged() }
                    },
                ) {
                    Text("Join Discord")
                }
            } else {
                Button(
                    enabled = secondsLeft == 0,
                    onClick = {
                        if (secondsLeft == 0) {
                            secondsLeft = 5
                            step += 1
                        }
                    },
                ) {
                    Text(if (secondsLeft > 0) "Continue in $secondsLeft s" else "Continue")
                }
            }
        },
        dismissButton = if (lastStep) {
            {
                TextButton(enabled = secondsLeft == 0, onClick = onAcknowledged) {
                    Text(if (secondsLeft > 0) "Continue in $secondsLeft s" else "Got it")
                }
            }
        } else null,
    )
}
