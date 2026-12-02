package com.singalong.core

import kotlin.test.*

class EmbeddedLyricsTest {
    private fun cue(ms: Long, text: String, type: Int=5, track: Int=1) = MidiLyricCue(ms*1000,track,type,text.encodeToByteArray())
    @Test fun joinsSyllablesAndHandlesKarHeadersAndLineBreaks() {
        val result = EmbeddedLyrics.extract(listOf(cue(0,"@KMIDI KARAOKE FILE",1),cue(0,"@TExample",1),
            cue(0,"@TArtist",1),cue(1000,"\\Hel",1),cue(1500,"lo ",1),cue(2000,"world",1),
            cue(3000,"/Next line",1)),null)
        assertEquals(listOf("Hello world","Next line"),result.lyrics.lines.map { it.text })
        assertEquals(listOf(1000L,1500L,2000L),result.lyrics.lines[0].spans.map { it.startMs })
        assertEquals("Example",result.lyrics.title); assertEquals("Artist",result.lyrics.artist)
    }
    @Test fun prefersExplicitLyricsAndDoesNotDuplicateTextTrack() {
        val result=EmbeddedLyrics.extract(listOf(cue(0,"\\Duplicate",1,0),cue(0,"Real",5,1),cue(500," words",5,1)),null)
        assertEquals("Real words",result.lyrics.lines.single().text)
        assertEquals("UTF-8",result.encoding)
        assertTrue(EmbeddedLyrics.extract(listOf(cue(0,"Copyright",1)),null).lyrics.lines.isEmpty())
    }
    @Test fun decodesUtf8AndWesternLegacyText() {
        assertEquals("你好",EmbeddedLyrics.extract(listOf(cue(0,"你好")),null).lyrics.lines.single().text)
        val legacy=MidiLyricCue(0,1,5,byteArrayOf(0x93.toByte(),0x63,0x61,0x66,0xE9.toByte(),0x94.toByte()))
        val result=EmbeddedLyrics.extract(listOf(legacy),null)
        assertEquals("“café”",result.lyrics.lines.single().text); assertEquals("Windows-1252",result.encoding)
    }
    @Test fun preservesSimultaneousLinesAndOffsetDirection() {
        val lyrics=EmbeddedLyrics.extract(listOf(cue(1000,"One\r\nTwo"),cue(2000,"/Three")),null).lyrics
        assertEquals("One\nTwo",lyrics.lines[0].text)
        assertEquals(-1,lyrics.activeIndexAt(1100,200))
        assertEquals(0,lyrics.activeIndexAt(1200,200))
        assertEquals(1,lyrics.activeIndexAt(1800,-200))
        val song=Song("id","title","artist","uri",lyrics="[00:00]Override",embeddedLyrics=lyrics)
        assertEquals("Override",song.resolvedLyrics().lines.single().text)
        assertEquals(lyrics,song.copy(lyrics="").resolvedLyrics())
    }
}
