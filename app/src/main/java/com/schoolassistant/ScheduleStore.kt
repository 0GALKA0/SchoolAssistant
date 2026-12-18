package com.schoolassistant

import android.content.Context
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class Lesson(val subject: String, val room: String = "")

object ScheduleStore {
    private const val PREFS = "school_assistant"
    private const val KEY_LESSONS = "lessons"
    private const val KEY_BUS = "bus_time"
    private const val KEY_BREAKFAST = "breakfast_minutes"
    private const val KEY_HOMEWORK = "homework"

    fun saveLessons(context: Context, lessons: List<Lesson>) {
        context.getSharedPreferences(PREFS, 0).edit()
            .putString(KEY_LESSONS, lessons.joinToString("\n") { it.subject.replace("|", " ") + "|" + it.room.replace("|", " ") })
            .apply()
        WidgetUpdater.update(context)
    }

    fun lessons(context: Context): List<Lesson> =
        context.getSharedPreferences(PREFS, 0).getString(KEY_LESSONS, "")!!
            .lines().filter { it.isNotBlank() }.map {
                val p = it.split("|", limit = 2)
                Lesson(p[0], p.getOrElse(1) { "" })
            }

    fun busTime(context: Context) = context.getSharedPreferences(PREFS, 0).getString(KEY_BUS, "07:45") ?: "07:45"
    fun setBusTime(context: Context, value: String) {
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_BUS, value).apply()
        WidgetUpdater.update(context)
    }

    fun breakfastMinutes(context: Context) = context.getSharedPreferences(PREFS, 0).getInt(KEY_BREAKFAST, 10)
    fun setBreakfastMinutes(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, 0).edit().putInt(KEY_BREAKFAST, value.coerceIn(5, 60)).apply()
        WidgetUpdater.update(context)
    }

    fun homework(context: Context) = context.getSharedPreferences(PREFS, 0).getString(KEY_HOMEWORK, "") ?: ""
    fun setHomework(context: Context, value: String) {
        context.getSharedPreferences(PREFS, 0).edit().putString(KEY_HOMEWORK, value).apply()
        WidgetUpdater.update(context)
    }

    fun status(context: Context, now: LocalTime = LocalTime.now()): String {
        val ls = lessons(context)
        if (ls.isEmpty()) return "Добавь расписание в приложении"
        var start = LocalTime.of(8, 30)
        for (i in ls.indices) {
            val end = start.plusMinutes(45)
            if (!now.isBefore(start) && now.isBefore(end))
                return "Урок ${i + 1}: ${ls[i].subject}\nДо конца: ${java.time.Duration.between(now, end).toMinutes()} мин."
            if (now.isBefore(start)) return "До урока ${i + 1}: ${java.time.Duration.between(now, start).toMinutes()} мин."
            if (i < ls.lastIndex) {
                val breakMinutes = when (i) {
                    1 -> breakfastMinutes(context)
                    3 -> 15
                    else -> 10
                }
                val next = end.plusMinutes(breakMinutes.toLong())
                if (now.isBefore(next)) {
                    val label = if (i == 1) "Завтрак" else if (i == 3) "Обед / перемена" else "Перемена"
                    return "$label\nДо следующего урока: ${java.time.Duration.between(now, next).toMinutes()} мин."
                }
                start = next
            }
        }
        return "Уроки на сегодня закончились"
    }
}
