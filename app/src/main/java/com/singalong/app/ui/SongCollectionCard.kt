package com.singalong.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.app.AppState

@Composable
internal fun SongCollectionCard(state: AppState, onImport: () -> Unit, onCancel: () -> Unit) {
    val enabled = state.assetActionsEnabled
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("Bring your song collection", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text("Add a ZIP of MIDI or KAR songs to your library. Existing songs, favorites and history are kept.", color = Muted, fontSize = 12.sp)
            if (state.collectionBusy) {
                Spacer(Modifier.height(8.dp))
                Text(state.collectionStatus, color = Lime, fontSize = 13.sp)
                Text("Playback is paused while songs are added.", color = Muted, fontSize = 11.sp)
                if (!state.collectionCommitting) TextButton(onClick = onCancel) { Text("Cancel song import") }
            } else TextButton(onClick = onImport, enabled = enabled, modifier = Modifier.testTag("import-song-collection")) {
                Text("Import song collection (ZIP)")
            }
        }
    }
}
