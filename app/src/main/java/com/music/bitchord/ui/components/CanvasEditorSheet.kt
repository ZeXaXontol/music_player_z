package com.music.bitchord.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.canvas.CanvasSource
import com.music.bitchord.data.canvas.CustomCanvasStore
import com.music.bitchord.data.model.Song
import com.music.bitchord.ui.player.CanvasArtworkPlayer
import com.music.bitchord.ui.player.CanvasContentMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The per-track Canvas editor: pick a video or GIF, choose the loop window and
 * nudge the crop until nothing important sits off screen. The same sheet can
 * promote the result to the global fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasEditorSheet(
    song: Song,
    onDismiss: () -> Unit,
    onPickFile: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by CustomCanvasStore.revision.collectAsStateWithLifecycle()
    val key = remember(song) { CustomCanvasStore.keyFor(song) }
    val entry = remember(revision, key) { CustomCanvasStore.entryForSong(context, song) }
    // An entry saved before the title/artist key still lives under its old
    // video/local key; edits and removal go to that entry, not a new alias.
    val entryKey = entry?.key ?: key
    val global = remember(revision) { CustomCanvasStore.entry(context, CustomCanvasStore.GLOBAL_KEY) }
    val providerCanvas = remember(revision, song.videoId, song.title, song.artist) {
        CanvasRepository.cached(song)
    }
    val duration = entry?.durationMs ?: global?.durationMs ?: 0L
    val isGif = entry?.mimeType == "image/gif"

    var trimStart by remember(entry?.file?.path) { mutableFloatStateOf(entry?.trimStartMs?.toFloat() ?: 0f) }
    var trimEnd by remember(entry?.file?.path) {
        mutableFloatStateOf((entry?.trimEndMs?.takeIf { it > 0 } ?: duration).toFloat())
    }
    var zoom by remember(entry?.file?.path) { mutableFloatStateOf(entry?.zoom ?: 1f) }
    var offsetX by remember(entry?.file?.path) { mutableFloatStateOf(entry?.offsetX ?: 0f) }
    var offsetY by remember(entry?.file?.path) { mutableFloatStateOf(entry?.offsetY ?: 0f) }

    fun save() {
        CustomCanvasStore.update(
            context = context,
            key = entryKey,
            trimStartMs = trimStart.roundToLong(),
            trimEndMs = trimEnd.roundToLong(),
            zoom = zoom,
            offsetX = offsetX,
            offsetY = offsetY,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Custom Canvas",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${song.title} · ${song.artist}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            Text(
                text = "Tampil sebagai latar Now Playing. Video diulang sesuai potongan yang dipilih; GIF diulang utuh.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (entry != null) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .height(320.dp)
                            .aspectRatio(1080f / 2040f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .pointerInput(Unit) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    offsetX = (offsetX + drag.x / size.width).coerceIn(-2f, 2f)
                                    offsetY = (offsetY + drag.y / size.height).coerceIn(-2f, 2f)
                                }
                            },
                    ) {
                        CanvasArtworkPlayer(
                            canvas = entry.artworkFor(song).copy(
                                zoom = zoom,
                                offsetX = offsetX,
                                offsetY = offsetY,
                            ),
                            isPlaying = true,
                            contentMode = CanvasContentMode.CROP,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = "Area canvas 1080 × 2040 — geser pratinjau untuk mengatur posisi",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = entry.file.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!isGif && duration > 1_000L) {
                    SliderRow(
                        label = "Mulai loop",
                        value = trimStart,
                        valueRange = 0f..(duration - 1_000L).coerceAtLeast(0L).toFloat(),
                        onChange = { trimStart = it },
                    )
                    SliderRow(
                        label = "Akhir loop",
                        value = trimEnd,
                        valueRange = (trimStart + 500f).coerceAtMost((duration - 1L).toFloat())
                            .coerceAtLeast(0f)..duration.toFloat(),
                        onChange = { trimEnd = it },
                    )
                }
                SliderRow(
                    label = "Zoom",
                    value = zoom,
                    valueRange = 1f..3f,
                    onChange = { zoom = it },
                )
                SliderRow(
                    label = "Geser horizontal",
                    value = offsetX,
                    valueRange = -2f..2f,
                    onChange = { offsetX = it },
                )
                SliderRow(
                    label = "Geser vertikal",
                    value = offsetY,
                    valueRange = -2f..2f,
                    onChange = { offsetY = it },
                )
            } else {
                val active = when {
                    global != null -> "Custom global"
                    providerCanvas != null -> providerCanvas.source.canvasLabel()
                    song.isVideo -> "Video YouTube"
                    else -> null
                }
                val durationNote = when {
                    global != null && global.durationMs > 0 ->
                        " · ${(global.durationMs / 1000f).roundToInt()} detik"
                    else -> ""
                }
                Text(
                    text = if (active != null) {
                        "Canvas aktif: $active$durationNote. Memilih berkas di bawah membuat Canvas khusus untuk lagu ini."
                    } else {
                        "Belum ada Canvas untuk lagu ini."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { onPickFile(entryKey) },
                ) {
                    Text(if (entry == null) "Pilih video/GIF" else "Ganti file")
                }
                if (entry != null) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            save()
                            Toast.makeText(context, "Canvas disimpan", Toast.LENGTH_SHORT).show()
                        },
                    ) {
                        Text("Simpan")
                    }
                }
            }

            if (entry != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val current = entry
                            save()
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    CustomCanvasStore.promoteToGlobal(context, current.key)
                                }
                                Toast.makeText(context, "Canvas global diperbarui", Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text("Jadikan global")
                    }
                    TextButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { CustomCanvasStore.remove(context, entryKey) }
                                Toast.makeText(context, "Canvas lagu dihapus", Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text("Hapus Canvas")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    modifier = Modifier.weight(1f),
                    onClick = { onPickFile(CustomCanvasStore.GLOBAL_KEY) },
                ) {
                    Text("Pilih Canvas global")
                }
                if (global != null) {
                    TextButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    CustomCanvasStore.remove(context, CustomCanvasStore.GLOBAL_KEY)
                                }
                                Toast.makeText(context, "Canvas global dihapus", Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text("Hapus global")
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

private fun CanvasSource.canvasLabel(): String = when (this) {
    CanvasSource.SPOTIFY -> "Spotify Canvas"
    CanvasSource.APPLE -> "Apple motion artwork"
    CanvasSource.CUSTOM -> "Custom Canvas"
    CanvasSource.OTHER -> "Track Canvas"
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = when (label) {
                    "Zoom" -> "${(value * 100).toInt()}%"
                    "Geser horizontal", "Geser vertikal" -> "${(value * 100).roundToInt()}%"
                    else -> "${(value / 1000f).roundToInt()}s"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onChange,
            valueRange = valueRange,
        )
    }
}
