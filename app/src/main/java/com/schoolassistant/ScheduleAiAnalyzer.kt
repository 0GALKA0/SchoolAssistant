package com.schoolassistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Converts separately OCR-read lesson cells into editable lesson lines.
 * Deliberately does not run a language model: unreadable cells stay marked
 * for the user instead of being guessed or silently replaced.
 */
object ScheduleAiAnalyzer {
    suspend fun analyze(context: Context, ocrText: String): List<Lesson> =
        withContext(Dispatchers.Default) {
            check(ocrText.startsWith("OCR_9D_ROW:")) {
                "Строка 9Д не выделена. Автоматическое угадывание отключено."
            }
            val rawCells = ocrText.substringAfter("OCR_9D_ROW:").trim()
            val lessons = ScheduleTextParser.toLessonLines(rawCells).map { line ->
                val parts = line.split("/", limit = 2)
                val subject = parts.firstOrNull()?.trim().orEmpty()
                val room = parts.getOrNull(1)?.trim().orEmpty()
                // OCR marks an unreadable/empty numbered cell explicitly.
                // Keep its position as a free period instead of treating it
                // as a real lesson at 08:30.
                if (Regex("""(?i)^ПРОВЕРИТЬ УРОК\\s+\\d+$""").matches(subject)) {
                    Lesson("Нет урока", "")
                } else {
                    Lesson(subject.ifBlank { "ПРОВЕРИТЬ ЯЧЕЙКУ" }, room)
                }
            }
            check(lessons.isNotEmpty()) {
                "Не удалось прочитать ячейки строки 9Д. Ничего не сохранено."
            }
            lessons.take(12)
        }
}
