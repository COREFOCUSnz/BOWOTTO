package nz.corefocus.firewall.vault

import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import nz.corefocus.firewall.ui.Accent
import nz.corefocus.firewall.ui.Chalk
import nz.corefocus.firewall.ui.Danger
import nz.corefocus.firewall.ui.Ink
import nz.corefocus.firewall.ui.Muted
import nz.corefocus.firewall.ui.Panel

/**
 * Plays one video out of the vault.
 *
 * The platform player reads through [VaultMediaDataSource], which decrypts the
 * chunks it asks for as it asks for them. Nothing is written out in the clear
 * to make this work, and the player is torn down the moment the screen goes.
 */
@Composable
fun VideoPlayerScreen(
    repository: VaultRepository,
    entry: VaultRepository.Entry,
    onClose: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var playing by remember(entry.id) { mutableStateOf(false) }
    var ready by remember(entry.id) { mutableStateOf(false) }
    var failed by remember(entry.id) { mutableStateOf(false) }
    var position by remember(entry.id) { mutableFloatStateOf(0f) }
    var scrubbing by remember(entry.id) { mutableStateOf(false) }
    val duration = entry.durationMillis.coerceAtLeast(1L)

    val player = remember(entry.id) { MediaPlayer() }
    val source = remember(entry.id) { repository.openVideo(entry.id) }

    DisposableEffect(entry.id) {
        if (source == null) {
            failed = true
        } else {
            try {
                player.setDataSource(source)
                player.setOnPreparedListener {
                    ready = true
                    it.start()
                    playing = true
                }
                player.setOnCompletionListener {
                    playing = false
                    position = duration.toFloat()
                }
                player.setOnErrorListener { _, _, _ ->
                    failed = true
                    true
                }
            } catch (e: Exception) {
                failed = true
            }
        }
        onDispose {
            try {
                player.release()
            } catch (e: Exception) {
                // Already gone; nothing to release.
            }
            source?.close()
        }
    }

    // The slider follows the player, except while a finger is on it.
    LaunchedEffect(playing, scrubbing) {
        while (playing && !scrubbing) {
            try {
                position = player.currentPosition.toFloat()
            } catch (e: IllegalStateException) {
                return@LaunchedEffect
            }
            delay(200)
        }
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("BACK", color = Accent, fontSize = 12.sp) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onExport) { Text("SAVE OUT", color = Accent, fontSize = 12.sp) }
            TextButton(onClick = onDelete) { Text("DELETE", color = Danger, fontSize = 12.sp) }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = ready && !failed,
                ) {
                    try {
                        if (player.isPlaying) {
                            player.pause()
                            playing = false
                        } else {
                            // Tapping a finished clip plays it again from the top.
                            if (position >= duration - 250) player.seekTo(0)
                            player.start()
                            playing = true
                        }
                    } catch (e: IllegalStateException) {
                        failed = true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (!failed && source != null) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(
                            ratio = entry.width.coerceAtLeast(1).toFloat() / entry.height.coerceAtLeast(1),
                            matchHeightConstraintsFirst = entry.height > entry.width,
                        ),
                    factory = { context ->
                        SurfaceView(context).apply {
                            holder.addCallback(
                                object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        try {
                                            player.setDisplay(holder)
                                            if (!ready) player.prepareAsync()
                                        } catch (e: Exception) {
                                            failed = true
                                        }
                                    }

                                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                                        try {
                                            player.setDisplay(null)
                                        } catch (e: Exception) {
                                            // The player was released first.
                                        }
                                    }
                                },
                            )
                        }
                    },
                )
            }

            when {
                failed -> Text("This video could not be played", color = Muted, fontSize = 13.sp)
                !ready -> CircularProgressIndicator(color = Accent)
                !playing -> Text("PAUSED", color = Chalk, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(formatDuration(position.toLong()), color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Slider(
                value = position.coerceIn(0f, duration.toFloat()),
                onValueChange = {
                    scrubbing = true
                    position = it
                },
                onValueChangeFinished = {
                    try {
                        player.seekTo(position.toInt())
                    } catch (e: IllegalStateException) {
                        failed = true
                    }
                    scrubbing = false
                },
                valueRange = 0f..duration.toFloat(),
                enabled = ready && !failed,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(
                    thumbColor = Accent,
                    activeTrackColor = Accent,
                    inactiveTrackColor = Panel,
                ),
            )
            Text(formatDuration(duration), color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }

        Text(
            "${entry.displayName}   ${entry.width} x ${entry.height}",
            color = Muted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
