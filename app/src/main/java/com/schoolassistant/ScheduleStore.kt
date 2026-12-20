package com.schoolassistant

import android.content.Context
import java.time.Duration
import java.time.LocalTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class Lesson(val subject: String, val room: String = "")
data class WidgetSchedule(
    val heading: String,
    val subject: String,
    val room: String,
    val timer: String,
    val nextSubject: String,
    val nextRoom: String,
    val nextTime: String,
    val footer: String
)

data class BusInfo(val route: String, val departure: String, val note: String)

object ScheduleStore {
    private const val PREFS = "school_assistant"
    private const val KEY_LESSONS = "lessons"
    private const val KEY_BUS = "bus_time"
    private const val KEY_BREAKFAST = "breakfast_minutes"
    private const val KEY_HOMEWORK = "homework"
    private const val KEY_HOMEWORK_DATE_PREFIX = "homework_date_"
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

    const val BUS_URL = "https://rasp.yandex.ru/station/9743168/"
    const val BUS_ROUTE = "№ 3"
    const val BUS_FROM = "Почта, Истра"
    const val BUS_TO = "Автостанция Истра"


    fun saveLessons(context: Context, lessons: List<Lesson>) {
        context.getSharedPreferences(PREFS, 0).edit()
            .putString(KEY_LESSONS, lessons.joinToString("\n") {
                it.subject.replace("|", " ") + "|" + it.room.replace("|", " ")
            }).apply()
        WidgetUpdater.update(context)
    }

    fun lessons(context: Context): List<Lesson> =
        context.getSharedPreferences(PREFS, 0).getString(KEY_LESSONS, "").orEmpty()
            .lines().filter { it.isNotBlank() }.map {
                val p = it.split("|", limit = 2)
                Lesson(p[0], p.getOrElse(1) { "" })
            }

    fun busTime(context: Context) =
        context.getSharedPreferences(PREFS, 0).getString(KEY_BUS, "") ?: ""

    fun setBusTime(context: Context, value: String) {
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_BUS, value).apply()
        WidgetUpdater.update(context)
    }

    fun breakfastMinutes(context: Context) =
        context.getSharedPreferences(PREFS, 0).getInt(KEY_BREAKFAST, 10)

    fun setBreakfastMinutes(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, 0).edit()
            .putInt(KEY_BREAKFAST, value.coerceIn(5, 60)).apply()
        WidgetUpdater.update(context)
    }

    fun homework(context: Context, date: LocalDate = LocalDate.now()): String {
        val prefs = context.getSharedPreferences(PREFS, 0)
        return prefs.getString(KEY_HOMEWORK_DATE_PREFIX + date.toString(), null)
            ?: if (date == LocalDate.now()) prefs.getString(KEY_HOMEWORK, "").orEmpty() else ""
    }

    fun homeworkForSubject(
        context: Context,
        date: LocalDate = LocalDate.now(),
        subject: String
    ): String {
        val all = homework(context, date)
        if (all.isBlank()) return "Для «$subject» заданий нет"
        val wanted = normalizeSubject(subject)
        val matches = all.lines().filter { line ->
            val clean = line.removePrefix("•").trim()
            val title = clean.substringBefore(":").trim()
            title.isNotBlank() && normalizeSubject(title) == wanted
        }
        return matches.joinToString(System.lineSeparator()).ifBlank { "Для «$subject» заданий нет" }
    }

    private fun normalizeSubject(value: String): String =
        value.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    fun setHomework(context: Context, value: String, date: LocalDate = LocalDate.now()) {
        context.getSharedPreferences(PREFS, 0).edit()
            .putString(KEY_HOMEWORK_DATE_PREFIX + date.toString(), value)
            .apply()
        if (date == LocalDate.now()) {
            context.getSharedPreferences(PREFS, 0).edit().putString(KEY_HOMEWORK, value).apply()
        }
        WidgetUpdater.update(context)
    }

    fun nextBus(context: Context, now: LocalTime = LocalTime.now()): BusInfo? =
        BusScheduleRepository.next(context, now)

    fun busTimetableText(context: Context) = BusScheduleRepository.timetable(context)

    fun busScheduleUpdated(context: Context) = BusScheduleRepository.updated(context)

    fun widgetSchedule(context: Context, now: LocalTime = LocalTime.now()): WidgetSchedule {
        val ls = lessons(context)
        if (ls.isEmpty()) return WidgetSchedule(
            "РАСПИСАНИЕ", "Добавь уроки", "", "—", "Пока пусто", "", "—",
            "Открой приложение и добавь расписание"
        )

        val starts = mutableListOf<LocalTime>()
        var start = LocalTime.of(8, 30)
        ls.indices.forEach { i ->
            starts.add(start)
            val end = start.plusMinutes(45)
            if (i < ls.lastIndex) {
                val pause = when (i) {
                    1 -> breakfastMinutes(context)
                    3 -> 15
                    else -> 10
                }
                start = end.plusMinutes(pause.toLong())
            }
        }

        fun roomText(lesson: Lesson) =
            if (lesson.room.isBlank()) "Кабинет не указан" else "Каб. ${lesson.room}"
        fun remaining(until: LocalTime) = Duration.between(now, until).toMinutes().coerceAtLeast(0)

        val currentIndex = ls.indices.firstOrNull { i ->
            !now.isBefore(starts[i]) && now.isBefore(starts[i].plusMinutes(45))
        }
        if (currentIndex != null) {
            val lesson = ls[currentIndex]
            val nextIndex = currentIndex + 1
            return WidgetSchedule(
                "СЕЙЧАС · УРОК ${currentIndex + 1}",
                lesson.subject,
                roomText(lesson),
                "${remaining(starts[currentIndex].plusMinutes(45))} мин",
                ls.getOrNull(nextIndex)?.subject ?: "Занятия закончились",
                ls.getOrNull(nextIndex)?.let(::roomText) ?: "",
                starts.getOrNull(nextIndex)?.format(clockFormat) ?: "—",
                "Идёт урок"
            )
        }

        val nextIndex = ls.indices.firstOrNull { now.isBefore(starts[it]) }
        if (nextIndex != null) {
            val previousIndex = nextIndex - 1
            val breakLabel = when (previousIndex) {
                1 -> "ЗАВТРАК"
                3 -> "ОБЕД · ПЕРЕМЕНА"
                -1 -> "ДО НАЧАЛА УРОКОВ"
                else -> "ПЕРЕМЕНА"
            }
            val next = ls[nextIndex]
            return WidgetSchedule(
                breakLabel,
                "До следующего урока",
                "",
                "${remaining(starts[nextIndex])} мин",
                next.subject,
                roomText(next),
                starts[nextIndex].format(clockFormat),
                if (previousIndex == 1) "После 2-го урока"
                else if (previousIndex == 3) "После 4-го урока" else "Следующее занятие"
            )
        }

        return WidgetSchedule(
            "НА СЕГОДНЯ ВСЁ", "Уроки закончились", "", "✓",
            "До завтра", "", "08:30", "Хорошего дня!"
        )
    }

    fun status(context: Context, now: LocalTime = LocalTime.now()): String {
        val s = widgetSchedule(context, now)
        return "${s.heading}\n${s.subject}\n${s.timer}"
    }
}
