package com.singalong.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.app.AppState
import com.singalong.app.data.StorageCleanupPreview

@Composable
internal fun StorageCleanupCard(state: AppState, onReview: () -> Unit) {
    val enabled = state.assetActionsEnabled
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("Make room for more songs", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Text("Review unused copies left by earlier restores and soundfont changes.", color = Muted, fontSize = 12.sp)
            if (state.cleanupBusy) Text(state.cleanupStatus, color = Lime, fontSize = 13.sp)
            TextButton(onClick = onReview, enabled = enabled, modifier = Modifier.testTag("review-storage-cleanup")) { Text("Review unused copies") }
        }
    }
}

@Composable
internal fun StorageCleanupDialog(preview: StorageCleanupPreview, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val size = Formatter.formatShortFileSize(LocalContext.current, preview.bytes)
    AlertDialog(onDismissRequest = onCancel,
        title = { Text("Remove unused copies?") },
        text = { Text("${preview.mediaFiles} media files · ${preview.soundFonts} soundfonts\nUp to $size can be freed.\n\n" +
            "Only unused copies stored by SingAlong are eligible. Library files, files in use and your originals are kept. Changed files are checked again before removal.") },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm-storage-cleanup")) { Text("Remove unused copies") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}
