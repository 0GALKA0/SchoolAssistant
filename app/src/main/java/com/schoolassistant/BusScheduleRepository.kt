package com.schoolassistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object BusScheduleRepository {
    private const val PREFS = "bus_schedule_cache"
    private const val KEY_TIMES = "route3_times"
    private const val KEY_DATE = "route3_date"
    private const val KEY_UPDATED = "route3_updated"
    const val URL = "https://rasp.yandex.ru/station/9743168/"
    private val format = DateTimeFormatter.ofPattern("HH:mm")

    suspend fun refresh(context: Context): Int = withContext(Dispatchers.IO) {
        val page = Jsoup.connect(URL)
            .userAgent("Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .timeout(18000)
            .get()
        val text = page.text()
        val marker = Regex(
            """№\s*3\s+Истра\s*\(Автостанция Истра\)\s*/\s*кольцевой""",
            RegexOption.IGNORE_CASE
        ).find(text) ?: error("На странице остановки не найдено расписание кольцевого маршрута №3")
        val start = marker.range.last + 1
        val nextRoute = Regex("""№\s*\d+""").find(text, start)?.range?.first ?: text.length
        val section = text.substring(start, nextRoute)
        val times = Regex("""(?<!\d)(?:[01]\d|2[0-3]):[0-5]\d(?!\d)""")
            .findAll(section).map { it.value }.distinct().toList()
        check(times.isNotEmpty()) { "Не удалось прочитать время отправлений маршрута №3" }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TIMES, times.joinToString("|"))
            .putString(KEY_DATE, LocalDate.now().toString())
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .apply()
        times.size
    }

    fun next(context: Context, now: LocalTime = LocalTime.now()): BusInfo? {
        if (!now.isBefore(LocalTime.of(8, 30))) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val times = prefs.getString(KEY_TIMES, "").orEmpty().split("|")
            .mapNotNull { runCatching { LocalTime.parse(it, format) }.getOrNull() }
        val departure = times.firstOrNull { it.isAfter(now) && it.isBefore(LocalTime.of(8, 30)) }
            ?: return null
        return BusInfo("№ 3", departure.format(format), "Яндекс Расписания")
    }

    fun timetable(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TIMES, "").orEmpty().split("|").filter { it.isNotBlank() }
            .joinToString(" · ")

    fun updated(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val date = prefs.getString(KEY_DATE, null) ?: return "Расписание ещё не загружено"
        val millis = prefs.getLong(KEY_UPDATED, 0L)
        return if (millis == 0L) "Дата расписания: $date"
        else "Обновлено: $date, ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))}"
    }
}
