package com.ether4o4.odcm.voice

/** Names and speaker slots from the bundled Kokoro v1.0 model's id2speaker metadata. */
enum class BundledSpeaker(val key: String, val speakerId: Int, val displayName: String) {
    HEART("af_heart", 3, "Heart"),
    BELLA("af_bella", 2, "Bella"),
    PUCK("am_puck", 18, "Puck"),
    MICHAEL("am_michael", 16, "Michael");

    companion object {
        fun fromKey(key: String?): BundledSpeaker = entries.firstOrNull { it.key == key } ?: HEART
    }
}
