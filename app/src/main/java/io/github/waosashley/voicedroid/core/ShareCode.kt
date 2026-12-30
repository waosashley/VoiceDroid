package io.github.waosashley.voicedroid.core

import org.json.JSONObject
import java.util.Base64

/** Voices as a line of text that can be pasted in any chat. Contains the sliders and nothing else. */
object ShareCode {
    private const val PREFIX = "VD1:"
    private const val MAX_LENGTH = 8000

    fun encode(v: Voice): String {
        val json = v.copy(id = "x").toJson().toString()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
    }

    /** Finds a code anywhere in [text], so that a whole chat message can be pasted. */
    fun decode(text: String, newId: String): Voice? {
        val code = Regex("$PREFIX([A-Za-z0-9_-]+)").find(text)?.groupValues?.get(1) ?: return null
        if (code.length > MAX_LENGTH) return null
        return runCatching { Voice.fromJson(JSONObject(String(Base64.getUrlDecoder().decode(code)))) }
            .getOrNull()?.copy(id = newId)
    }
}
