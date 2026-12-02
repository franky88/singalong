package com.singalong.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.core.MidiMelody
import com.singalong.core.Song

@Composable
internal fun MelodyGuideCard(song: Song, info: MidiMelody?, preparing: Boolean, change: (Int?, Boolean) -> Unit) {
    var expanded by remember(song.id) { mutableStateOf(false) }
    val settings = song.melody
    val channel = info?.selectedChannel(settings)
    val channels = info?.channels.orEmpty()
    val automaticLabel = info?.detectedChannel?.let { "Automatic · channel ${it + 1}" } ?: "Automatic"
    val channelLabel = settings.channel?.let { "Channel ${it + 1}" } ?: automaticLabel
    val detail = when {
        info == null && preparing -> "Reading MIDI channels…"
        info == null -> "Melody channels are unavailable."
        channels.isEmpty() -> "This file has percussion only."
        settings.channel != null && channel == null -> "The saved channel has no notes in this file. Choose another channel."
        channel == null -> "Choose a channel to enable the guide."
        settings.channel == null -> "The file labels this channel as melody."
        else -> "Using your chosen MIDI channel."
    }
    Surface(color = Panel, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Melody guide", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text(detail, color = Muted, fontSize = 12.sp)
            Box {
                OutlinedButton(onClick = { expanded = true }, enabled = channels.isNotEmpty(),
                    modifier = Modifier.testTag("melody-channel")) { Text(channelLabel) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    DropdownMenuItem(text = { Text(automaticLabel) }, onClick = {
                        expanded = false; change(null, settings.muted)
                    })
                    channels.forEach { option ->
                        val name = option.trackName?.let { " · $it" }.orEmpty()
                        DropdownMenuItem(text = { Text("Channel ${option.number + 1}$name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { expanded = false; change(option.number, settings.muted) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = channel != null && !settings.muted, enabled = channel != null,
                    onClick = { change(settings.channel, false) }, label = { Text("Guide on") })
                FilterChip(selected = channel != null && settings.muted, enabled = channel != null,
                    onClick = { change(settings.channel, true) }, label = { Text("Mute melody") })
            }
            if (channel != null) Text("Mute affects all notes on this channel. The guide comes back on the next note.",
                color = Muted, fontSize = 11.sp)
        }
    }
}
