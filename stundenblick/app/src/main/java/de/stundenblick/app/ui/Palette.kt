package de.stundenblick.app.ui

import de.stundenblick.app.data.ColorMode
import de.stundenblick.app.data.Settings
import de.stundenblick.app.model.Kind
import de.stundenblick.app.model.Lesson

/** Colours as ARGB numbers, shared by Compose and the widgets. */
object Palette {
    val choices = listOf(
        0xffe53935, 0xffd81b60, 0xff8e24aa, 0xff5e35b1, 0xff3f51b5, 0xff1e88e5, 0xff0097a7, 0xff00897b,
        0xff43a047, 0xff7cb342, 0xfff9a825, 0xfffb8c00, 0xfff4511e, 0xff6d4c41, 0xff546e7a,
    ).map { it.toInt() }

    fun subject(l: Lesson, s: Settings, accent: Int): Int {
        s.subjects()[l.subjectKey]?.color?.let { return it }
        return when (s.colorMode) {
            ColorMode.ACCENT -> accent
            ColorMode.UNTIS -> l.color ?: auto(l.subjectKey, s)
            ColorMode.AUTO -> auto(l.subjectKey, s)
        }
    }

    private fun auto(key: String, s: Settings) = choices[(s.colorNumbers[key] ?: 0) * STEP % choices.size]

    /** Walks through [choices] in big steps, so that subjects seen one after the other look different. */
    private const val STEP = 4

    fun kind(k: Kind, dark: Boolean): Int = when (k) {
        Kind.CANCELLED -> if (dark) 0xffff8a80 else 0xffc62828
        Kind.EXAM -> if (dark) 0xffffd54f else 0xff8d6200
        Kind.SUBSTITUTION -> if (dark) 0xffd0a6ff else 0xff7b1fa2
        Kind.ROOM -> if (dark) 0xff80c7ff else 0xff1565c0
        Kind.ADDED -> if (dark) 0xff8ce99a else 0xff2e7d32
        Kind.EVENT -> if (dark) 0xff7fe0d4 else 0xff00695c
        Kind.OTHER -> if (dark) 0xffffb74d else 0xffb04a00
        Kind.INFO -> if (dark) 0xffb0bec5 else 0xff546e7a
    }.toInt()
}
