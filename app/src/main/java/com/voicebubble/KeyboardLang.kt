package com.voicebubble

import android.content.Context
import android.view.inputmethod.InputMethodManager

/**
 * "Same as my keyboard": the language your keyboard is set to right now (English keyboard → English, Hebrew keyboard →
 * Hebrew). Null when the keyboard doesn't say.
 */
object KeyboardLang {
    fun current(c: Context): String? = runCatching {
        val st = c.getSystemService(InputMethodManager::class.java).currentInputMethodSubtype ?: return null
        @Suppress("DEPRECATION")
        val tag = st.languageTag.ifEmpty { st.locale }
        code(tag)
    }.getOrNull()

    /** "en-US" / "iw_IL" / "he" → "en" / "he". */
    fun code(tag: String?): String? {
        val t = tag?.lowercase()?.substringBefore('-')?.substringBefore('_')?.takeIf { it.length in 2..3 } ?: return null
        return when (t) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; else -> t }
    }

    /** The language setting turned into a real language: "keyboard" asks the keyboard (else auto-detect). */
    fun resolve(c: Context, setting: String): String = if (setting == "keyboard") current(c) ?: "auto" else setting
}
