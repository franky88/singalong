package com.singalong.app.data

import com.singalong.core.LyricCountIn
import com.singalong.core.LyricFont
import com.singalong.core.LyricPalette
import com.singalong.core.LyricPosition
import com.singalong.core.LyricSize
import com.singalong.core.StageSettings
import org.json.JSONObject

internal object StageSettingsCodec {
    fun encode(settings: StageSettings): JSONObject = JSONObject()
        .put("font", settings.font.name)
        .put("size", settings.size.name)
        .put("palette", settings.palette.name)
        .put("position", settings.position.name)
        .put("outline", settings.outline)
        .put("countIn", settings.countIn.name)

    fun decode(json: JSONObject?): StageSettings = if (json == null) StageSettings() else StageSettings(
        font = json.choice("font", LyricFont.SANS),
        size = json.choice("size", LyricSize.STANDARD),
        palette = json.choice("palette", LyricPalette.CLASSIC),
        position = json.choice("position", LyricPosition.CENTER),
        outline = json.optBoolean("outline"),
        countIn = json.choice("countIn", LyricCountIn.THREE),
    )

    private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == optString(key) } ?: default
}
