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
    private const val KEY_TIMES = "route_departures"
    private const val KEY_DATE = "route_date"
    private const val KEY_UPDATED = "route_updated"
    const val URL = "https://rasp.yandex.ru/station/9743168/"
    private val format = DateTimeFormatter.ofPattern("HH:mm")
    private val timePattern = Regex("""(?<!\d)(?:[01]\d|2[0-3]):[0-5]\d(?!\d)""")
    private val routePattern = Regex("""№\s*(\d+[а-яА-Яa-zA-Z]?)""")

    suspend fun refresh(context: Context): Int = withContext(Dispatchers.IO) {
        val page = Jsoup.connect(URL)
            .userAgent("Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .timeout(18000)
            .get()
        val text = page.text()
        val routeMatches = routePattern.findAll(text).toList()
        val departures = mutableListOf<Pair<String, String>>()

        routeMatches.forEachIndexed { index, routeMatch ->
            val start = routeMatch.range.last + 1
            val end = routeMatches.getOrNull(index + 1)?.range?.first ?: text.length
            val segment = text.substring(start, end)
            val firstTime = timePattern.find(segment)?.value
            val heading = segment.substringBefore(firstTime ?: "\u0000").trim()
            val normalizedHeading = heading
                .replace('—', '-')
                .replace('–', '-')
                .replace(Regex("""\s+"""), " ")

            // The stop page lists buses in both directions. Keep only routes
            // whose destination is the Istra bus station, plus the ring route.
            val isRingRoute = normalizedHeading.contains("кольцевой", ignoreCase = true)
            val destination = normalizedHeading.substringAfterLast(" - ", "")
            val goesToBusStation = destination.contains("Автостанция Истра", ignoreCase = true)
            if (!isRingRoute && !goesToBusStation) return@forEachIndexed

            val route = routeMatch.groupValues[1]
            timePattern.findAll(segment).forEach { time ->
                departures.add(route to time.value)
            }
        }

        val unique = departures.distinct().sortedBy { LocalTime.parse(it.second, format) }
        check(unique.isNotEmpty()) {
            "На остановке «Почта» не найдены рейсы в сторону Автостанции Истра"
        }

        val packed = unique.joinToString(";") { "${it.first}|${it.second}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TIMES, packed)
            .putString(KEY_DATE, LocalDate.now().toString())
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .apply()
        unique.size
    }

    fun next(
        context: Context,
        now: LocalTime = LocalTime.now(),
        latestDepartureExclusive: LocalTime = LocalTime.of(8, 30)
    ): BusInfo? {
        if (!now.isBefore(latestDepartureExclusive)) return null
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Never show yesterday's cached departure as if it were today's bus.
        if (prefs.getString(KEY_DATE, null) != LocalDate.now().toString()) return null
        val departures = readDepartures(context)
        val next = departures
            .filter { it.second.isAfter(now) && it.second.isBefore(latestDepartureExclusive) }
            .minByOrNull { it.second }
            ?: return null
        return BusInfo("№ ${next.first}", next.second.format(format), "Яндекс Расписания")
    }

    fun timetable(context: Context): String =
        readDepartures(context).joinToString(" · ") { "№${it.first} ${it.second.format(format)}" }

    private fun readDepartures(context: Context): List<Pair<String, LocalTime>> {
        val packed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TIMES, "").orEmpty()
        return packed.split(";").mapNotNull { item ->
            val parts = item.split("|", limit = 2)
            if (parts.size != 2) null
            else runCatching { parts[0] to LocalTime.parse(parts[1], format) }.getOrNull()
        }
    }

    fun updated(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val date = prefs.getString(KEY_DATE, null) ?: return "Расписание ещё не загружено"
        val millis = prefs.getLong(KEY_UPDATED, 0L)
        val freshness = if (date == LocalDate.now().toString()) "На сегодня" else "Устарело: $date"
        return if (millis == 0L) freshness
        else "$freshness · обновлено: " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))
    }
}
