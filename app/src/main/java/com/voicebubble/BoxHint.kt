package com.voicebubble

/**
 * The grey hint in an empty text box ("Message"). WhatsApp hands it over as if it were text you typed, so it has to be
 * told apart from real text.
 */
object BoxHint {
    /** The hints of chat apps that do this, in the languages you're likely to meet. */
    private val known = setOf("message", "type a message", "הודעה", "הקלדת הודעה", "הקלד הודעה", "הקלד/י הודעה",
        "رسالة", "اكتب رسالة", "сообщение", "mensaje", "mensagem", "nachricht", "messaggio", "bericht")
    private val apps = setOf("com.whatsapp", "com.whatsapp.w4b")

    fun isKnown(text: String) = text.trim().trimEnd('…', '.').trim().lowercase() in known

    /** What's going on in a box that shows [shown]. */
    enum class Box { TEXT, EMPTY, PROBABLY_EMPTY }

    /**
     * [hint] = the hint the app itself reports, [typed] = what the keyboard's own line to the box says is in it (null when
     * that can't be asked). PROBABLY_EMPTY: only the keyboard line says so, and in a few apps that line knows nothing, so
     * the text must not be overwritten.
     */
    fun check(shown: String, hint: String?, app: String?, typed: String?): Box = when {
        shown.isEmpty() -> Box.EMPTY
        !typed.isNullOrEmpty() -> Box.TEXT
        shown == hint -> Box.EMPTY
        app in apps && isKnown(shown) -> Box.EMPTY
        typed != null && shown.length <= 60 && '\n' !in shown -> Box.PROBABLY_EMPTY
        else -> Box.TEXT
    }
}
