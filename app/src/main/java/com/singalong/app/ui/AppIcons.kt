package com.singalong.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Small original glyphs avoid shipping and dexing the full extended icon catalog. */
object AppIcons {
    private fun glyph(name: String, data: String) = ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    ).addPath(PathParser().parsePathString(data).toNodes(),
        fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd).build()

    val LibraryMusic = glyph("Library", "M3,4H5V20H19V22H3Z M7,2H22V18H7Z M15,5V12A2.5,2.5 0,1 0,17,14V8L20,7V4Z")
    val Mic = glyph("Microphone", "M9,5A3,3 0,0 1,15,5V12A3,3 0,0 1,9,12Z M5,11H7V12A5,5 0,0 0,17,12V11H19V12A7,7 0,0 1,13,19V21H17V23H7V21H11V19A7,7 0,0 1,5,12Z")
    val QueueMusic = glyph("Queue", "M3,4H18V6H3Z M3,9H15V11H3Z M3,14H11V16H3Z M18,10V18A3,3 0,1 0,20,21V13H23V10Z")
    val GraphicEq = glyph("Equalizer", "M2,10H4V15H2Z M6,5H8V20H6Z M10,1H12V23H10Z M14,7H16V18H14Z M18,4H20V21H18Z M22,10H24V15H22Z")
    val PlayCircle = glyph("Play circle", "M12,2A10,10 0,1 0,12,22A10,10 0,1 0,12,2Z M9,7L17,12L9,17Z")
    val AddCircle = glyph("Add circle", "M12,2A10,10 0,1 0,12,22A10,10 0,1 0,12,2Z M12,4A8,8 0,1 0,12,20A8,8 0,1 0,12,4Z M11,7H13V11H17V13H13V17H11V13H7V11H11Z")
    val Sun = glyph("Sun", "M12,6A6,6 0,1 0,12,18A6,6 0,1 0,12,6Z M11,0H13V4H11Z M11,20H13V24H11Z M0,11H4V13H0Z M20,11H24V13H20Z M3,2L6,5L5,6L2,3Z M18,19L19,18L22,21L21,22Z M18,5L21,2L22,3L19,6Z M2,21L5,18L6,19L3,22Z")
    val MusicNote = glyph("Music note", "M14,3V15A4,4 0,1 0,16,18V7L22,6V1Z")
    val Lyrics = glyph("Lyrics", "M2,3H22V21H2Z M4,5V19H20V5Z M6,8H18V10H6Z M6,12H15V14H6Z M6,16H12V18H6Z")
    val Stop = glyph("Stop", "M6,6H18V18H6Z")
    val SkipNext = glyph("Next", "M5,5L15,12L5,19Z M17,5H20V19H17Z")
    val Pause = glyph("Pause", "M6,4H10V20H6Z M14,4H18V20H14Z")
    val History = glyph("History", "M12,2A10,10 0,1 0,22,12H20A8,8 0,1 1,12,4V7L17,3L12,0Z M11,7H13V12L17,15L16,17L11,13Z")
}
