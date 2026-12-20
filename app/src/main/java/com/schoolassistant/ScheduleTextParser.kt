package com.schoolassistant

object ScheduleTextParser {
    private val timePattern = Regex("""\b\d{1,2}[.:]\d{2}\b""")
    private val roomPattern = Regex("""(?:каб(?:инет)?\.?|ауд(?:итория)?\.?|№)\s*(\d{2,4}(?:\s*[,;/]\s*\d{2,4})*)""", RegexOption.IGNORE_CASE)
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

        val rooms = roomPattern.findAll(line).flatMap { match -> match.groupValues[1].split(Regex("""\s*[,;/]\s*""")) }.distinct().toList()
        if (rooms.isNotEmpty()) {
            val subject = roomPattern.replace(line, " ")
                .replace(Regex("""[,;/]+\s*$"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '-', '—', '|', ':', ',', ';')
            if (subject.length >= 2) return@mapNotNull "$subject / ${rooms.joinToString(", ")}"
        }
        val trailing = Regex("""^(.+?)\s+(\d{2,4}(?:\s*[,;/]\s*\d{2,4})+|\d{2,4})$""").matchEntire(line)
        if (trailing != null) {
            val subject = trailing.groupValues[1].trim()
            val roomsText = trailing.groupValues[2].replace(Regex("""\s*[,;/]\s*"""), ", ")
            if (subject.length >= 2) return@mapNotNull "$subject / $roomsText"
        }
        if (line.any(Char::isLetter)) line else null
    }.take(12)
}
