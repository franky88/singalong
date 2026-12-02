package com.singalong.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.singalong.app.AppState
import com.singalong.core.*

private data class LyricColors(val active: Color, val pending: Color, val background: Color)

private fun LyricPalette.colors() = when (this) {
    LyricPalette.CLASSIC -> LyricColors(Lime, Muted, Color(0xFF30422B))
    LyricPalette.COOL -> LyricColors(Color(0xFF9DEBFF), Color(0xFFD9E0FA), Color(0xFF1B3044))
    LyricPalette.HIGH_CONTRAST -> LyricColors(Color(0xFFFFFF66), Color.White, Color.Black)
}

private fun LyricFont.family() = when (this) {
    LyricFont.SANS -> FontFamily.Default
    LyricFont.SERIF -> FontFamily.Serif
    LyricFont.MONO -> FontFamily.Monospace
}

private fun LyricSize.fontSize() = when (this) {
    LyricSize.COMPACT -> 23.sp
    LyricSize.STANDARD -> 29.sp
    LyricSize.LARGE -> 38.sp
}

private fun LyricPosition.alignment() = when (this) {
    LyricPosition.TOP -> Alignment.TopCenter
    LyricPosition.CENTER -> Alignment.Center
    LyricPosition.BOTTOM -> Alignment.BottomCenter
}

@Composable
internal fun StageLyricsCard(state: AppState, offsetMs: Int, media: (@Composable () -> Unit)? = null,
    showLyrics: Boolean = true, maximized: Boolean = false, waveform: @Composable () -> Unit) {
    val settings = state.library.stageSettings
    val colors = settings.palette.colors()
    val lyricPosition = state.positionMs - offsetMs
    val activeIndex = state.lyrics.activeIndex(lyricPosition)
    val noLyrics = state.lyrics.lines.isEmpty()
    val firstVocal = remember(state.lyrics) { state.lyrics.firstVocalCue() }
    val countIn = if (!state.isPreparing && state.durationMs > 0 &&
        (state.sessionPhase == PlaybackPhase.PLAYING || state.sessionPhase == PlaybackPhase.PAUSED)) {
        firstVocal?.countInAt(state.positionMs, offsetMs, settings.countIn, state.durationMs)
    } else null
    val background = if (settings.palette == LyricPalette.HIGH_CONTRAST) Modifier.background(colors.background)
        else Modifier.background(Brush.radialGradient(listOf(colors.background, Panel, Ink), radius = 650f))

    val container = if (maximized) Modifier.fillMaxSize() else
        Modifier.fillMaxWidth().heightIn(min = 270.dp).clip(RoundedCornerShape(28.dp))
    val textArea = if (maximized) Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 88.dp)
        else Modifier.fillMaxWidth().padding(24.dp)
    Box(container.then(background),
        contentAlignment = settings.position.alignment()) {
        if (media != null) Box(Modifier.matchParentSize()) { media() }
        if (showLyrics) BoxWithConstraints(textArea, contentAlignment = settings.position.alignment()) {
            val availableHeight = maxHeight
            val size = if (maximized) (maxWidth.value * .11f * settings.size.fontSize().value / 29f).coerceIn(32f, 88f).sp
                else settings.size.fontSize()
            val slideDistance = with(LocalDensity.current) { 12.dp.roundToPx() }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (media == null && !maximized) waveform()
                if (!maximized) Spacer(Modifier.height(20.dp))
                if (countIn != null) {
                    Text("Sing in", color = colors.pending, fontSize = 14.sp)
                    StageLyricText(AnnotatedString(countIn.toString()), settings, colors.active, if (maximized) 72.sp else 48.sp, 1,
                        Modifier.testTag("stage-count-in"), if (maximized) availableHeight * .6f else null)
                    Spacer(Modifier.height(12.dp))
                    StageLyricText(AnnotatedString(firstVocal!!.text), settings, colors.pending, (size.value * .57f).sp, 4,
                        Modifier.testTag("stage-next-lyric"), if (maximized) availableHeight * .24f else null)
                } else key(state.sessionGeneration, state.sessionOperation, state.lyrics, offsetMs, state.isPreparing) {
                    // Only line changes animate. A seek, new song or lyric source starts at its current cue.
                    // Compose observes the system animation scale, including disabled animations.
                    AnimatedContent(targetState = activeIndex, modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center, label = "Lyric line",
                        transitionSpec = {
                            (fadeIn(tween(240)) + slideInVertically(tween(240)) { slideDistance })
                                .togetherWith(fadeOut(tween(140)) + slideOutVertically(tween(180)) { -slideDistance / 2 })
                                .using(SizeTransform(sizeAnimationSpec = { _, _ -> tween(240) }))
                        }) { cue ->
                        val current = state.lyrics.lines.getOrNull(cue)
                        val lastSungSpan = current?.spans?.indexOfLast { it.startMs <= lyricPosition } ?: -1
                        val line = remember(current, lastSungSpan, noLyrics, colors) {
                            buildAnnotatedString {
                                if (current != null && current.spans.isNotEmpty()) current.spans.forEachIndexed { index, span ->
                                    withStyle(SpanStyle(color = if (index <= lastSungSpan) colors.active else colors.pending)) { append(span.text) }
                                } else append(current?.text?.ifBlank { "♪" } ?: if (noLyrics) "Make it your own." else "Here we go…")
                            }
                        }
                        // Keep the outgoing text visual only so accessibility follows the current cue once.
                        val currentModifier = if (cue == activeIndex) Modifier.testTag("stage-current-lyric") else Modifier.clearAndSetSemantics { }
                        val nextModifier = if (cue == activeIndex) Modifier.testTag("stage-next-lyric") else Modifier.clearAndSetSemantics { }
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            StageLyricText(line, settings, colors.active, size, 8,
                                currentModifier, if (maximized) availableHeight * .66f else null)
                            Spacer(Modifier.height(12.dp))
                            val upcoming = state.lyrics.lines.getOrNull(cue + 1)?.text ?: if (noLyrics) "Add timed lyrics to sing along" else "♪"
                            StageLyricText(AnnotatedString(upcoming), settings, colors.pending, (size.value * .57f).sp, 4,
                                nextModifier, if (maximized) availableHeight * .24f else null)
                        }
                    }
                }
            }
        } else Spacer(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
    }
}

@Composable
private fun StageLyricText(text: AnnotatedString, settings: StageSettings, color: Color, size: TextUnit,
    maxLines: Int, modifier: Modifier = Modifier, fitHeight: Dp? = null) {
    val baseStyle = LocalTextStyle.current.copy(fontFamily = settings.font.family(), fontSize = size, lineHeight = size * 1.24f,
        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontSize = if (fitHeight != null) {
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val heightPx = with(density) { fitHeight.roundToPx() }
            val widthPx = constraints.maxWidth
            remember(text.text, baseStyle, maxLines, heightPx, widthPx, density) {
                var candidate = size.value
                while (true) {
                    val layout = measurer.measure(AnnotatedString(text.text),
                        style = baseStyle.copy(fontSize = candidate.sp, lineHeight = (candidate * 1.24f).sp),
                        maxLines = maxLines, constraints = Constraints(maxWidth = widthPx))
                    if ((!layout.hasVisualOverflow && layout.size.height <= heightPx) || candidate <= 16f) break
                    candidate = (candidate - 2f).coerceAtLeast(16f)
                }
                candidate.sp
            }
        } else size
        val style = baseStyle.copy(fontSize = fontSize, lineHeight = fontSize * 1.24f)
        if (settings.outline) {
            val width = with(LocalDensity.current) { 2.dp.toPx() }
            Text(text.text, Modifier.fillMaxWidth().clearAndSetSemantics { }, color = Color.Black,
                maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                style = style.copy(drawStyle = Stroke(width = width, join = StrokeJoin.Round)))
        }
        Text(text, modifier.fillMaxWidth(), color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = style)
    }
}

private val stageSettingsSaver = listSaver<StageSettings, String>(
    save = { listOf(it.font.name, it.size.name, it.palette.name, it.position.name, it.outline.toString(), it.countIn.name) },
    restore = { StageSettings(LyricFont.valueOf(it[0]), LyricSize.valueOf(it[1]), LyricPalette.valueOf(it[2]),
        LyricPosition.valueOf(it[3]), it[4].toBoolean(), LyricCountIn.valueOf(it[5])) },
)

@Composable
internal fun StageAppearanceDialog(initial: StageSettings, save: (StageSettings) -> Unit, close: () -> Unit) {
    var draft by rememberSaveable(stateSaver = stageSettingsSaver) { mutableStateOf(initial) }
    var showPresets by remember { mutableStateOf(false) }
    val colors = draft.palette.colors()
    AlertDialog(onDismissRequest = close, title = { Text("Stage appearance") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 100.dp).clip(RoundedCornerShape(12.dp)).background(colors.background)
                .padding(12.dp), contentAlignment = draft.position.alignment()) {
                val preview = buildAnnotatedString {
                    append("One more ")
                    withStyle(SpanStyle(color = colors.pending)) { append("song") }
                }
                StageLyricText(preview, draft, colors.active, draft.size.fontSize(), 4)
            }
            Box {
                TextButton(onClick = { showPresets = true }) { Text("Choose a preset") }
                DropdownMenu(expanded = showPresets, onDismissRequest = { showPresets = false }) {
                    listOf(
                        "Classic" to StageSettings(),
                        "Large print" to StageSettings(size = LyricSize.LARGE, outline = true),
                        "High contrast" to StageSettings(size = LyricSize.LARGE, palette = LyricPalette.HIGH_CONTRAST, outline = true),
                    ).forEach { (name, style) ->
                        DropdownMenuItem(text = { Text(name) }, onClick = {
                            draft = style.copy(countIn = draft.countIn); showPresets = false
                        })
                    }
                }
            }
            StageChoice("Font", draft.font, LyricFont.entries, { when (it) {
                LyricFont.SANS -> "Sans serif"
                LyricFont.SERIF -> "Serif"
                LyricFont.MONO -> "Monospace"
            } }) { draft = draft.copy(font = it) }
            StageChoice("Size", draft.size, LyricSize.entries, { it.name.lowercase().replaceFirstChar(Char::uppercaseChar) }) {
                draft = draft.copy(size = it)
            }
            StageChoice("Colors", draft.palette, LyricPalette.entries, { when (it) {
                LyricPalette.CLASSIC -> "Lime"
                LyricPalette.COOL -> "Ice blue"
                LyricPalette.HIGH_CONTRAST -> "High contrast"
            } }) { draft = draft.copy(palette = it) }
            StageChoice("Position", draft.position, LyricPosition.entries, { it.name.lowercase().replaceFirstChar(Char::uppercaseChar) }) {
                draft = draft.copy(position = it)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Text outline", Modifier.weight(1f))
                Switch(checked = draft.outline, onCheckedChange = { draft = draft.copy(outline = it) },
                    modifier = Modifier.testTag("stage-outline"))
            }
            StageChoice("Count-in", draft.countIn, LyricCountIn.entries, { if (it == LyricCountIn.OFF) "Off" else "${it.seconds} seconds" }) {
                draft = draft.copy(countIn = it)
            }
            Text("The cue counts down to the first sung line during the song’s intro.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = { save(draft); close() }) { Text("Save appearance") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
private fun <T> StageChoice(label: String, selected: T, options: List<T>, name: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Box {
            TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("stage-choice-$label")) { Text(name(selected)) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { value -> DropdownMenuItem(text = { Text(name(value)) }, onClick = {
                    choose(value); expanded = false
                }) }
            }
        }
    }
}
