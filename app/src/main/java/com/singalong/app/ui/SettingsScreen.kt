package com.singalong.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.app.AppState
import com.singalong.app.SingAlongViewModel
import com.singalong.core.BackgroundScale
import com.singalong.core.SongFormat
import com.singalong.core.SoundFont
import com.singalong.core.SoundFontValidator

internal enum class SettingsSection(val title: String) {
    SOUND("Sound & microphone"), STAGE("Stage & lyrics"), STORAGE("Library & storage"), ABOUT("About SingAlong")
}

@Composable
internal fun SettingsScreen(
    state: AppState, model: SingAlongViewModel, section: SettingsSection?, onSection: (SettingsSection?) -> Unit,
    onSoundFont: () -> Unit, onBackground: () -> Unit, onExport: () -> Unit, onRestore: () -> Unit, onRoom: () -> Unit,
) {
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    if (showAppearance) StageAppearanceDialog(state.library.stageSettings, model::setStageSettings) { showAppearance = false }
    if (showLicenses) AudioLicensesDialog { showLicenses = false }
    BackHandler(enabled = section != null) { onSection(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = if (section == null) 24.dp else 12.dp, end = 24.dp, top = 12.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (section != null) IconButton(onClick = { onSection(null) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to settings")
            }
            Column(Modifier.weight(1f)) {
                Text(section?.title ?: "Settings", fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
                if (section == null) Text("Set up your sound, stage and library.", color = Muted, fontSize = 13.sp)
            }
        }
        key(section) {
            LazyColumn(Modifier.fillMaxSize().testTag("app-settings"),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (section) {
                    null -> {
                        item { SettingsLink(SettingsSection.SOUND.title, "Soundfont, equalizer, microphone and vocal effects", AppIcons.GraphicEq) { onSection(SettingsSection.SOUND) } }
                        item { SettingsLink(SettingsSection.STAGE.title, "Lyric appearance, count-in and backgrounds", AppIcons.Lyrics) { onSection(SettingsSection.STAGE) } }
                        item { SettingsLink(SettingsSection.STORAGE.title, "Portable backups and unused file cleanup", AppIcons.LibraryMusic) { onSection(SettingsSection.STORAGE) } }
                        item { SettingsLink("Wi-Fi room", if (state.room.active) "Room open · ${state.room.guests} guests" else "Pair phones, manage the room and share live lyrics", AppIcons.QueueMusic, onRoom) }
                        item { SettingsLink(SettingsSection.ABOUT.title, "App information and open source licenses", Icons.Default.Settings) { onSection(SettingsSection.ABOUT) } }
                    }
                    SettingsSection.SOUND -> {
                        item {
                            SettingsCard("Your MIDI sound") {
                                Text(state.library.soundFont.name, color = Lime)
                                Text("${state.library.soundFont.presets} preset(s) · SF2 up to ${SoundFontValidator.MAX_SIZE_LABEL}", color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onSoundFont, enabled = state.assetActionsEnabled) {
                                    Text(if (state.importingFont) "Loading soundfont…" else "Choose soundfont")
                                }
                                if (state.library.soundFont.path != SoundFont.DEFAULT_PATH) {
                                    TextButton(onClick = model::useDefaultSoundFont, enabled = state.assetActionsEnabled) { Text("Use GeneralUser GS") }
                                }
                                Text("FluidSynth plays the bundled GeneralUser GS instruments or your own SF2 bank.", color = Muted, fontSize = 12.sp)
                            }
                        }
                        item { EqualizerCard(state.library.equalizer, state.isPlaying && !state.equalizerAvailable, model::setEqualizer) }
                        item { RecordingPreferencesCard(state, model::setRecordingSettings) }
                        item { RecordingEffectsCard(state, model::setRecordingSettings) }
                    }
                    SettingsSection.STAGE -> {
                        item {
                            SettingsCard("Stage appearance") {
                                Text("Choose a lyric preset or adjust font, size, colors, outline, placement and count-in.", color = Muted)
                                TextButton(onClick = { showAppearance = true }) { Text("Customize lyrics") }
                            }
                        }
                        item {
                            SettingsCard("Stage background") {
                                Text(state.library.background?.name ?: "Default colors", color = Muted)
                                TextButton(onClick = onBackground, enabled = state.assetActionsEnabled) {
                                    Text(if (state.backgroundBusy) "Importing background…" else "Choose background")
                                }
                                state.library.background?.let { background ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(selected = background.scale == BackgroundScale.FIT,
                                            onClick = { model.setBackgroundScale(BackgroundScale.FIT) },
                                            enabled = state.assetActionsEnabled, label = { Text("Fit") })
                                        FilterChip(selected = background.scale == BackgroundScale.FILL,
                                            onClick = { model.setBackgroundScale(BackgroundScale.FILL) },
                                            enabled = state.assetActionsEnabled, label = { Text("Fill") })
                                    }
                                    TextButton(onClick = model::clearStageBackground, enabled = state.assetActionsEnabled) { Text("Remove background") }
                                }
                                Text("Images and videos up to 128 MiB · Video backgrounds up to 1080p", color = Muted, fontSize = 12.sp)
                                if (state.currentSong?.format == SongFormat.VIDEO) Text("This song displays its own video.", color = Muted, fontSize = 12.sp)
                            }
                        }
                        item { Text("Key, tempo, melody guide and lyric timing are saved per song. Adjust them on Stage.", color = Muted, fontSize = 13.sp) }
                    }
                    SettingsSection.STORAGE -> {
                        item { BackupCard(state, onExport, onRestore, model::cancelBackupWork) }
                        item { StorageCleanupCard(state, model::reviewStorageCleanup) }
                        item { Text("Import songs, collections and linked folders from Library. Recordings are managed on Stage and shared separately.", color = Muted, fontSize = 13.sp) }
                    }
                    SettingsSection.ABOUT -> {
                        item {
                            SettingsCard("SingAlong") {
                                Text("Your offline karaoke room.", color = Lime)
                                Text("Play MIDI/KAR with FluidSynth, sing with timed lyrics and welcome reservations from phones on your Wi-Fi.", color = Muted)
                                TextButton(onClick = { showLicenses = true }) { Text("Open source licenses") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsLink(title: String, description: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Panel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, tint = Lime, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(description, color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            content()
        }
    }
}
