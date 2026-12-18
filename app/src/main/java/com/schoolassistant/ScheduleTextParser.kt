package com.schoolassistant

object ScheduleTextParser {
    private val timePattern = Regex("""\b\d{1,2}[.:]\d{2}\b""")
    private val roomPattern = Regex("""(?:каб(?:инет)?\.?|ауд(?:итория)?\.?|№)\s*(\d{2,4})""", RegexOption.IGNORE_CASE)
    private val trailingRoom = Regex("""^(.+?)\s+(\d{2,4})$""")
    private val headings = listOf(
        "расписание", "понедельник", "вторник", "среда", "четверг",
        "пятница", "суббота", "воскресенье", "предмет", "кабинет", "урок"
    )

    fun toLessonLines(raw: String): List<String> = raw.lines().mapNotNull { original ->
        var line = timePattern.replace(original, " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '|', '-', '—', ':', ';')
        if (line.length < 3) return@mapNotNull null
        if (headings.any { line.lowercase().startsWith(it) }) return@mapNotNull null

        val room = roomPattern.find(line)
        if (room != null) {
            val subject = line.removeRange(room.range).trim(' ', '-', '—', '|', ':')
            if (subject.length >= 2) return@mapNotNull "$subject / ${room.groupValues[1]}"
        }
        val trailing = trailingRoom.matchEntire(line)
        if (trailing != null) {
            val subject = trailing.groupValues[1].trim()
            if (subject.length >= 2) return@mapNotNull "$subject / ${trailing.groupValues[2]}"
        }
        if (line.any(Char::isLetter)) line else null
    }.distinct().take(12)
}
