package com.singalong.app.data

import com.singalong.core.BackgroundKind
import com.singalong.core.BackgroundScale
import com.singalong.core.StageBackground
import org.json.JSONObject

internal object StageBackgroundCodec {
    fun encode(background: StageBackground): JSONObject = JSONObject().put("uri", background.uri).put("name", background.name)
        .put("kind", background.kind.name).put("scale", background.scale.name)

    fun decode(json: JSONObject?): StageBackground? = json?.let {
        StageBackground(it.getString("uri"), it.getString("name"), BackgroundKind.valueOf(it.getString("kind")),
            BackgroundScale.valueOf(it.optString("scale", "FILL")))
    }
}
