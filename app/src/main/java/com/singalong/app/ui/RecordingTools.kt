package com.singalong.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.singalong.app.AppState
import com.singalong.app.SingAlongViewModel
import com.singalong.core.*
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun RecordingCard(state: AppState, model: SingAlongViewModel, openLibrary: () -> Unit, openSettings: () -> Unit) {
    var confirmDiscard by remember { mutableStateOf(false) }
    val capture = state.recording
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) model.startRecording(state.recording.settings)
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard this take?") }, text = { Text("The current recording will be removed.") },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; model.stopRecording(true) }) { Text("Discard take") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep recording") } })
    Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.testTag("recording-card")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Record your performance", fontWeight = FontWeight.SemiBold)
            if (capture.active) {
                Text(when (capture.phase) {
                    CapturePhase.STARTING -> "Opening microphone…"
                    CapturePhase.SAVING -> "Saving your take…"
                    else -> "● Recording · ${formatTime(capture.elapsedMs)}"
                }, color = Lime)
                LinearProgressIndicator(progress = { capture.peak }, modifier = Modifier.fillMaxWidth(), color = Lime)
                if (capture.phase != CapturePhase.SAVING) Row {
                    Button(onClick = { model.stopRecording() }) { Text("Save take") }
                    TextButton(onClick = { confirmDiscard = true }) { Text("Discard") }
                }
            } else {
                Text("Start from the beginning with your voice and the backing track. Use headphones for a cleaner take.", color = Muted)
                if (capture.settings.effectsEnabled) Text("Saved take · Echo ${capture.settings.echoPercent}% · Reverb ${capture.settings.reverbPercent}%",
                    color = Lime, style = MaterialTheme.typography.bodySmall)
                Button(onClick = { permission.launch(Manifest.permission.RECORD_AUDIO) },
                    enabled = state.currentSong != null && state.assetActionsEnabled && !capture.loading && !capture.busy) {
                    Text("Record from beginning")
                }
            }
            Text("Ten minutes per take · Gain limiter on · Pausing, seeking or leaving the app saves the take.", color = Muted)
            TextButton(onClick = openLibrary) { Text("My recordings (${capture.takes.size})") }
            TextButton(onClick = openSettings) { Text("Microphone settings") }
        }
    }
}

@Composable
internal fun RecordingPreferencesCard(state: AppState, change: (RecordingSettings) -> Unit) {
    val capture = state.recording
    var gain by rememberSaveable(capture.settings) { mutableIntStateOf(capture.settings.gainDb) }
    var offset by rememberSaveable(capture.settings) { mutableIntStateOf(capture.settings.vocalOffsetMs) }
    val enabled = !capture.active && !capture.loading && !capture.busy
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Microphone", fontWeight = FontWeight.SemiBold)
            Text("Microphone gain: ${if (gain > 0) "+" else ""}$gain dB")
            Slider(value = gain.toFloat(), onValueChange = { gain = it.roundToInt() }, valueRange = -12f..12f, steps = 23,
                enabled = enabled, modifier = Modifier.testTag("microphone-gain"),
                onValueChangeFinished = { change(capture.settings.copy(gainDb = gain, vocalOffsetMs = offset)) })
            Text("Voice timing: ${if (offset > 0) "+" else ""}$offset ms")
            Slider(value = offset.toFloat(), onValueChange = { offset = (it / 10).roundToInt() * 10 },
                valueRange = -500f..500f, steps = 99, enabled = enabled, modifier = Modifier.testTag("voice-timing"),
                onValueChangeFinished = { change(capture.settings.copy(gainDb = gain, vocalOffsetMs = offset)) })
            Text("Timing is uncalibrated. Negative moves your voice earlier; positive moves it later. Adjust after a headphone test.", color = Muted)
            if (capture.active) Text("Save the current take to adjust microphone settings.", color = Lime)
            Text("Start and manage recordings on Stage. Use headphones for a cleaner take.", color = Muted)
        }
    }
}

@Composable
internal fun RecordingEffectsCard(state: AppState, change: (RecordingSettings) -> Unit) {
    val capture = state.recording
    val enabled = !capture.active && !capture.loading && !capture.busy
    var echo by rememberSaveable(capture.settings) { mutableIntStateOf(capture.settings.echoPercent) }
    var reverb by rememberSaveable(capture.settings) { mutableIntStateOf(capture.settings.reverbPercent) }
    Surface(color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.testTag("vocal-effects")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vocal effects", fontWeight = FontWeight.SemiBold)
            Text("Add echo or room ambience to your next saved take. The backing keeps its original sound.", color = Muted)
            val presets = listOf(Triple("Off", 0, 0), Triple("Room", 0, 20), Triple("Hall", 0, 40), Triple("Echo", 25, 10))
            presets.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (name, echoAmount, reverbAmount) ->
                        FilterChip(selected = echo == echoAmount && reverb == reverbAmount,
                            onClick = { change(capture.settings.copy(echoPercent = echoAmount, reverbPercent = reverbAmount)) },
                            enabled = enabled, label = { Text(name) }, modifier = Modifier.weight(1f).testTag("vocal-preset-$name"))
                    }
                }
            }
            Text("Echo: $echo%")
            Slider(value = echo.toFloat(), onValueChange = { echo = (it / 5).roundToInt() * 5 }, valueRange = 0f..50f, steps = 9,
                enabled = enabled, modifier = Modifier.testTag("vocal-echo"),
                onValueChangeFinished = { change(capture.settings.copy(echoPercent = echo, reverbPercent = reverb)) })
            Text("Reverb: $reverb%")
            Slider(value = reverb.toFloat(), onValueChange = { reverb = (it / 5).roundToInt() * 5 }, valueRange = 0f..50f, steps = 9,
                enabled = enabled, modifier = Modifier.testTag("vocal-reverb"),
                onValueChangeFinished = { change(capture.settings.copy(echoPercent = echo, reverbPercent = reverb)) })
            Text("Your saved WAV and M4A exports include these effects. Existing recordings keep their sound. No live microphone monitoring.", color = Muted)
            Text("Effects can add up to 1.5 seconds of decay within the ten-minute limit.", color = Muted, style = MaterialTheme.typography.bodySmall)
            if (capture.active) Text("Save the current take to change vocal effects.", color = Lime)
        }
    }
}

@Composable
internal fun RecordingsDialog(state: AppState, model: SingAlongViewModel, dismiss: () -> Unit) {
    val recording = state.recording
    var deleting by remember { mutableStateOf<RecordingTake?>(null) }
    val enabled = !recording.active && !recording.loading && !recording.busy
    deleting?.let { take ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this recording?") },
            text = { Text("${take.title} will be permanently removed from this device, including its M4A export.") },
            confirmButton = { TextButton(onClick = { model.deleteRecording(take.id); deleting = null }) { Text("Delete recording") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("My recordings") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Saved on this device. Share takes to keep a separate copy; song backups do not include recordings.", color = Muted)
                if (recording.loading || recording.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (recording.takes.isEmpty() && !recording.loading) Text("Your saved takes will appear here.")
                recording.takes.forEach { take ->
                    HorizontalDivider()
                    Text(take.title, fontWeight = FontWeight.SemiBold)
                    Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(take.createdAtMs))} · ${formatTime(take.durationMs)}")
                    if (take.settings.effectsEnabled) Text("Echo ${take.settings.echoPercent}% · Reverb ${take.settings.reverbPercent}%", color = Lime)
                    if (take.note.isNotBlank()) Text(take.note, color = Muted)
                    if (take.status == TakeStatus.FAILED) {
                        TextButton(onClick = { model.recoverRecording(take.id) }, enabled = enabled) { Text("Retry recovery") }
                    } else if (take.status in listOf(TakeStatus.READY, TakeStatus.INTERRUPTED)) {
                        Row {
                            TextButton(onClick = { model.previewRecording(take.id) }, enabled = enabled) {
                                Text(if (recording.playingId == take.id) "Stop replay" else "Replay take")
                            }
                            TextButton(onClick = { model.shareRecording(take.id, false) }, enabled = enabled) { Text("Share WAV") }
                        }
                        TextButton(onClick = { model.shareRecording(take.id, true) }, enabled = enabled) {
                            Text(if (take.hasM4a) "Share M4A" else "Export & share M4A")
                        }
                    }
                    TextButton(onClick = { deleting = take }, enabled = enabled) { Text("Delete") }
                }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Close") } })
}
