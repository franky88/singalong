package com.singalong.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.singalong.app.remote.RoomUiState
import kotlinx.coroutines.delay

@Composable
internal fun RoomDialog(room: RoomUiState, enabled: Boolean, onStart: () -> Unit, onStop: () -> Unit,
    onRotate: () -> Unit, onShareLyrics: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(room.active) { while (room.active) { now = SystemClock.elapsedRealtime(); delay(1000) } }
    val bitmap = remember(room.url) {
        if (room.url.isBlank()) null else {
            val matrix = QRCodeWriter().encode(room.url, BarcodeFormat.QR_CODE, 400, 400)
            Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply {
                setPixels(IntArray(400 * 400) { i -> if (matrix[i % 400, i / 400]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }, 0, 400, 0, 0, 400, 400)
            }.asImageBitmap()
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Wi-Fi room") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (room.active) {
                Text("Join the same Wi-Fi, scan this address, then enter the code.")
                bitmap?.let { Image(it, "Room address QR code", Modifier.fillMaxWidth().height(190.dp)) }
                Text(room.url, color = Lime)
                Text("Room code: ${room.code}", style = MaterialTheme.typography.titleLarge)
                val remaining = ((room.codeExpiresAt - now).coerceAtLeast(0) + 999) / 1000
                Text(if (remaining == 0L) "Code expired · Generate a new code to pair guests" else "Code expires in ${remaining / 60}:${(remaining % 60).toString().padStart(2, '0')} · ${room.guests}/8 guests")
                Row {
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SingAlong room", room.url))
                    }) { Text("Copy address") }
                    TextButton(onClick = onRotate) { Text("New code") }
                }
                Text("Guests can search and reserve. You control playback and the queue.")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Share live lyrics", Modifier.weight(1f))
                    Switch(checked = room.shareLyrics, onCheckedChange = onShareLyrics,
                        modifier = Modifier.semantics { contentDescription = "Share live lyrics" })
                }
                Text("Keep SingAlong open. Leaving the app closes the room and signs guests out.")
            } else Text("Let guests search your library and reserve songs from a browser on the same private Wi-Fi or Ethernet network.")
            Text("Uses local HTTP. People on this network may observe requests; use trusted Wi-Fi.", style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }, confirmButton = {
        if (room.active) TextButton(onClick = onStop) { Text("Stop room") }
        else TextButton(onClick = onStart, enabled = enabled && !room.starting) { Text(if (room.starting) "Starting…" else "Start room") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
