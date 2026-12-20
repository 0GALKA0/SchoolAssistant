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
    private const val KEY_LESSONS_DAY_PREFIX = "lessons_day_"
    private const val KEY_BUS = "bus_time"
    private const val KEY_BREAKFAST = "breakfast_minutes"
    private const val KEY_HOMEWORK = "homework"
    private const val KEY_HOMEWORK_DATE_PREFIX = "homework_date_"
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

    const val BUS_URL = "https://rasp.yandex.ru/station/9743168/"
    const val BUS_ROUTE = "№ 3"
    const val BUS_FROM = "Почта, Истра"
    const val BUS_TO = "Автостанция Истра"


    fun saveLessons(
        context: Context,
        lessons: List<Lesson>,
        date: LocalDate = LocalDate.now()
    ) {
        val encoded = lessons.joinToString("\n") {
            it.subject.replace("|", " ") + "|" + it.room.replace("|", " ")
        }
        val editor = context.getSharedPreferences(PREFS, 0).edit()
            .putString(KEY_LESSONS_DAY_PREFIX + date.dayOfWeek.value, encoded)
        if (date == LocalDate.now()) editor.putString(KEY_LESSONS, encoded)
        editor.apply()
        WidgetUpdater.update(context)
    }

    fun lessons(context: Context, date: LocalDate = LocalDate.now()): List<Lesson> {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val dayKey = KEY_LESSONS_DAY_PREFIX + date.dayOfWeek.value
        val saved = prefs.getString(dayKey, null)
            ?: if (date.dayOfWeek == LocalDate.now().dayOfWeek) prefs.getString(KEY_LESSONS, null) else null
        return saved.orEmpty().lines().filter { it.isNotBlank() }.map {
            val p = it.split("|", limit = 2)
            Lesson(p[0], p.getOrElse(1) { "" })
        }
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
        if (all.isBlank()) return ""
        val wanted = normalizeSubject(subject)
        val matches = all.lines().filter { line ->
            val clean = line.removePrefix("•").trim()
            val title = clean.substringBefore(":").trim()
            title.isNotBlank() && normalizeSubject(title) == wanted
        }
        return matches.joinToString(System.lineSeparator())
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

    fun nextBus(context: Context, now: LocalTime = LocalTime.now()): BusInfo? {
        val todayLessons = lessons(context, LocalDate.now())
        val firstRealIndex = todayLessons.indices.firstOrNull { index ->
            val subject = todayLessons[index].subject
            !subject.equals("Нет урока", true) &&
                subject != "—" &&
                !subject.equals("Пропуск", true)
        }
        val firstLessonStart = if (firstRealIndex == null) {
            LocalTime.of(8, 30)
        } else {
            var start = LocalTime.of(8, 30)
            for (index in 0 until firstRealIndex) {
                val pause = when (index) {
                    1 -> breakfastMinutes(context)
                    3 -> 15
                    else -> 10
                }
                start = start.plusMinutes(45L + pause)
            }
            start
        }
        return BusScheduleRepository.next(context, now, firstLessonStart)
    }

    fun busTimetableText(context: Context) = BusScheduleRepository.timetable(context)

    fun busScheduleUpdated(context: Context) = BusScheduleRepository.updated(context)

    fun widgetSchedule(
        context: Context,
        now: LocalTime = LocalTime.now(),
        date: LocalDate = LocalDate.now()
    ): WidgetSchedule {
        val ls = lessons(context, date)
        if (ls.isEmpty()) return WidgetSchedule(
            "РАСПИСАНИЕ", "Добавь уроки", "", "—", "Пока пусто", "", "—",
            "Открой приложение и добавь расписание"
        )
        fun isEmptySlot(lesson: Lesson) =
            lesson.subject.equals("Нет урока", true) ||
            lesson.subject == "—" || lesson.subject.equals("Пропуск", true)

        val realIndices = ls.indices.filter { !isEmptySlot(ls[it]) }
        if (realIndices.isEmpty()) return WidgetSchedule(
            "НА СЕГОДНЯ ВСЁ", "Сегодня занятий нет", "", "✓",
            "До завтра", "", "08:30", "Расписание свободное"
        )

        val starts = mutableListOf<LocalTime>()
        var start = LocalTime.of(8, 30)
        ls.indices.forEach { i ->
            starts.add(start)
            if (i < ls.lastIndex) {
                val pause = when (i) {
                    1 -> breakfastMinutes(context)
                    3 -> 15
                    else -> 10
                }
                start = start.plusMinutes(45L + pause)
            }
        }
        fun roomText(lesson: Lesson) =
            if (lesson.room.isBlank()) "Кабинет не указан" else "Кабинет ${lesson.room}"
        fun remaining(until: LocalTime) = Duration.between(now, until).toMinutes().coerceAtLeast(0)
        fun nextIndex(after: Int) = realIndices.firstOrNull { it > after }
        fun nextValues(index: Int?): Triple<String, String, String> {
            if (index == null) return Triple("Занятия закончились", "", "—")
            return Triple(ls[index].subject, roomText(ls[index]), starts[index].format(clockFormat))
        }

        val currentIndex = ls.indices.firstOrNull { i ->
            !now.isBefore(starts[i]) && now.isBefore(starts[i].plusMinutes(45))
        }
        if (currentIndex != null) {
            val current = ls[currentIndex]
            val upcoming = nextValues(nextIndex(currentIndex))
            val empty = isEmptySlot(current)
            return WidgetSchedule(
                if (empty) "ОКНО · ${currentIndex + 1} УРОК" else "СЕЙЧАС · УРОК ${currentIndex + 1}",
                if (empty) "Урока нет" else current.subject,
                if (empty) "Свободное окно" else roomText(current),
                "${remaining(starts[currentIndex].plusMinutes(45))} мин",
                upcoming.first, upcoming.second, upcoming.third,
                if (empty) "Следующее занятие" else "Идёт урок"
            )
        }

        val upcomingIndex = realIndices.firstOrNull { now.isBefore(starts[it]) }
        if (upcomingIndex != null) {
            val previousIndex = ls.indices.lastOrNull {
                it < upcomingIndex && !now.isBefore(starts[it].plusMinutes(45))
            }
            val previousReal = previousIndex?.takeIf { !isEmptySlot(ls[it]) }
            val heading = when (previousReal) {
                1 -> "ЗАВТРАК"
                3 -> "ОБЕД · ПЕРЕМЕНА"
                else -> if (previousIndex != null && isEmptySlot(ls[previousIndex])) "ОКНО" else "ПЕРЕМЕНА"
            }
            val next = nextValues(upcomingIndex)
            return WidgetSchedule(
                if (now.isBefore(starts.first())) "ДО НАЧАЛА УРОКОВ" else heading,
                if (now.isBefore(starts.first()) && ls.firstOrNull()?.let(::isEmptySlot) == true)
                    "Первого урока нет" else "До следующего урока",
                "",
                "${remaining(starts[upcomingIndex])} мин",
                next.first, next.second, next.third,
                if (previousReal == 1) "После 2-го урока"
                else if (previousReal == 3) "После 4-го урока"
                else "Следующее занятие"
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
