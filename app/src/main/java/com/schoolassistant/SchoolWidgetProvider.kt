package com.schoolassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.time.LocalTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class SchoolWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
        val intent = Intent(context, SchoolWidgetProvider::class.java).setAction(ACTION_TICK)
        val pending = PendingIntent.getBroadcast(context, 71, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + 60_000, 60_000, pending)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            val manager = AppWidgetManager.getInstance(context)
            updateAll(context, manager,
                manager.getAppWidgetIds(ComponentName(context, SchoolWidgetProvider::class.java)))
        }
    }

    companion object {
        private const val ACTION_TICK = "com.schoolassistant.WIDGET_TICK"
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.school_widget)
                val now = LocalTime.now()
                val todayDate = LocalDate.now()
                val todayLessons = ScheduleStore.lessons(context, todayDate)
                var todayEnd = LocalTime.of(8, 30)
                todayLessons.indices.forEach { index ->
                    todayEnd = todayEnd.plusMinutes(45)
                    if (index < todayLessons.lastIndex) {
                        val pause = when (index) {
                            1 -> ScheduleStore.breakfastMinutes(context)
                            3 -> 15
                            else -> 10
                        }
                        todayEnd = todayEnd.plusMinutes(pause.toLong())
                    }
                }
                val shouldShowNextDay = todayLessons.isEmpty() || !now.isBefore(todayEnd)
                val displayDate = if (shouldShowNextDay) {
                    (1L..7L).map { todayDate.plusDays(it) }
                        .firstOrNull { ScheduleStore.lessons(context, it).isNotEmpty() }
                        ?: todayDate
                } else todayDate
                val previewNextDay = displayDate.isAfter(todayDate)
                val schedule = ScheduleStore.widgetSchedule(context, now, displayDate)
                val lessons = ScheduleStore.lessons(context, displayDate)
                val heading = schedule.heading
                val currentNumber = Regex("(?:УРОК\\s*(\\d+)|(\\d+)\\s+УРОК)").find(heading)
                    ?.let { (it.groupValues[1].ifBlank { it.groupValues[2] }).toIntOrNull() }
                val isFinished = !previewNextDay && heading == "НА СЕГОДНЯ ВСЁ"
                val starts = mutableListOf<LocalTime>()
                var start = LocalTime.of(8, 30)
                lessons.indices.forEach { index ->
                    starts.add(start)
                    val end = start.plusMinutes(45)
                    if (index < lessons.lastIndex) {
                        val pause = when (index) {
                            1 -> ScheduleStore.breakfastMinutes(context)
                            3 -> 15
                            else -> 10
                        }
                        start = end.plusMinutes(pause.toLong())
                    }
                }

                val firstRealIndex = lessons.indices.firstOrNull {
                    !lessons[it].subject.equals("Нет урока", true) &&
                        lessons[it].subject != "—" &&
                        !lessons[it].subject.equals("Пропуск", true)
                }
                val firstRealStart = firstRealIndex?.let { starts.getOrNull(it) }
                val beforeSchool = displayDate == todayDate &&
                    firstRealStart != null && now.isBefore(firstRealStart)
                val isBreak = currentNumber == null && !isFinished && !beforeSchool &&
                    heading != "РАСПИСАНИЕ"

                val homework = ScheduleStore.homework(context, displayDate).ifBlank { "—" }
                fun homeworkFor(subject: String?): String {
                    val value = if (subject.isNullOrBlank()) homework
                    else ScheduleStore.homeworkForSubject(context, displayDate, subject)
                    return value.ifBlank { "—" }
                }
                val leftTitle: String
                val leftSubject: String
                val leftMeta: String
                val leftTimerLabel: String
                val leftTimer: String
                val rightTitle: String
                val rightSubject: String
                val rightMeta: String
                val rightHomeworkLabel: String
                val rightHomework: String

                when {
                    isFinished -> {
                        leftTitle = "УРОКИ ЗАКОНЧИЛИСЬ"
                        leftSubject = "На сегодня занятий нет"
                        leftMeta = ""
                        leftTimerLabel = "СТАТУС"
                        leftTimer = "✓"
                        rightTitle = "ДОМАШНЕЕ ЗАДАНИЕ"
                        rightSubject = "На сегодня"
                        rightMeta = ""
                        rightHomeworkLabel = "ЗАДАНИЯ"
                        rightHomework = homework
                    }
                    beforeSchool || previewNextDay -> {
                        val firstReal = firstRealIndex?.let { lessons[it] }
                        val firstRealTime = firstRealStart?.format(timeFormat) ?: "—"
                        val nextRealIndex = firstRealIndex?.let { firstIndex ->
                            ((firstIndex + 1) until lessons.size).firstOrNull { i ->
                                !lessons[i].subject.equals("Нет урока", true) &&
                                    lessons[i].subject != "—" &&
                                    !lessons[i].subject.equals("Пропуск", true)
                            }
                        }
                        val nextReal = nextRealIndex?.let { lessons[it] }
                        val nextRealStart = nextRealIndex?.let { starts.getOrNull(it) }
                        leftTitle = if (previewNextDay) "ЗАВТРА · ПЕРВЫЙ УРОК" else "ДО НАЧАЛА УРОКОВ"
                        leftSubject = firstReal?.subject ?: "Занятий нет"
                        leftMeta = firstReal?.let { lesson ->
                            val room = if (lesson.room.isBlank()) "Кабинет не указан" else "Кабинет ${lesson.room}"
                            "$room · $firstRealTime–${firstRealStart?.plusMinutes(45)?.format(timeFormat) ?: "—"}"
                        } ?: "Расписание свободное"
                        leftTimerLabel = if (firstRealIndex != null && firstRealIndex > 0) {
                            "ДО ${firstRealIndex + 1} УРОКА"
                        } else "ДО НАЧАЛА"
                        leftTimer = if (previewNextDay) firstRealTime else firstRealStart?.let {
                            "${java.time.Duration.between(now, it).toMinutes().coerceAtLeast(0)} мин"
                        } ?: "—"
                        rightTitle = if (nextReal == null) "ДОМАШНЕЕ ЗАДАНИЕ" else "СЛЕДУЮЩИЙ УРОК"
                        rightSubject = nextReal?.subject ?: if (firstReal == null) "Сегодня занятий нет" else "Других уроков сегодня нет"
                        rightMeta = nextReal?.let { lesson ->
                            val lessonStart = nextRealStart ?: LocalTime.of(8, 30)
                            val room = if (lesson.room.isBlank()) "Кабинет не указан" else "Кабинет ${lesson.room}"
                            "$room · ${lessonStart.format(timeFormat)}–${lessonStart.plusMinutes(45).format(timeFormat)}"
                        } ?: ""
                        rightHomeworkLabel = "ДОМАШНЕЕ ЗАДАНИЕ"
                        rightHomework = homeworkFor(nextReal?.subject ?: firstReal?.subject)
                    }
                    currentNumber != null -> {
                        val index = currentNumber - 1
                        val current = lessons.getOrNull(index)
                        val nextIndex = ((index + 1) until lessons.size).firstOrNull {
                            !lessons[it].subject.equals("Нет урока", true) &&
                                lessons[it].subject != "—" &&
                                !lessons[it].subject.equals("Пропуск", true)
                        }
                        val next = nextIndex?.let { lessons[it] }
                        val currentMissing = current == null || current.subject.equals("Нет урока", true) ||
                            current.subject == "—" || current.subject.equals("Пропуск", true)
                        leftTitle = if (currentMissing) "ОКНО · $currentNumber УРОК" else "СЕЙЧАС · $currentNumber УРОК"
                        leftSubject = if (currentMissing) "Урока нет" else current?.subject ?: schedule.subject
                        leftMeta = if (currentMissing) "Свободное окно" else current?.let {
                            val room = if (it.room.isBlank()) "Кабинет не указан" else "Кабинет ${it.room}"
                            val lessonStart = starts.getOrNull(index) ?: now
                            "$room · ${lessonStart.format(timeFormat)}–${lessonStart.plusMinutes(45).format(timeFormat)}"
                        } ?: schedule.room
                        leftTimerLabel = if (currentMissing) "ДО КОНЦА ОКНА" else "ДО ЗВОНКА"
                        leftTimer = schedule.timer
                        rightTitle = if (next == null) "ПОСЛЕДНИЙ УРОК" else "ДАЛЬШЕ · ${nextIndex!! + 1} УРОК"
                        rightSubject = next?.subject ?: "Больше уроков нет"
                        rightMeta = if (next != null) {
                            val nextStart = starts.getOrNull(nextIndex!!)
                            val room = if (next.room.isBlank()) " · Кабинет не указан" else " · Кабинет ${next.room}"
                            nextStart?.let { "${it.format(timeFormat)}–${it.plusMinutes(45).format(timeFormat)}$room" } ?: room
                        } else ""
                        rightHomeworkLabel = "ДОМАШНЕЕ ЗАДАНИЕ"
                        rightHomework = homeworkFor(next?.subject)
                    }
                    else -> {
                        val nextLessonIndex = lessons.indices.firstOrNull { i ->
                            now.isBefore(starts[i]) &&
                                !lessons[i].subject.equals("Нет урока", true) &&
                                lessons[i].subject != "—" &&
                                !lessons[i].subject.equals("Пропуск", true)
                        }
                        val nextLessonNumber = (nextLessonIndex ?: -1) + 1
                        val isMealBreak = heading == "ЗАВТРАК" || heading.startsWith("ОБЕД")
                        leftTitle = when {
                            heading == "ОКНО" -> "СЕЙЧАС · ОКНО"
                            isBreak -> "СЕЙЧАС · ПЕРЕМЕНА"
                            else -> heading
                        }
                        leftSubject = when {
                            heading == "ОКНО" -> "Урока нет"
                            heading == "ЗАВТРАК" -> "Завтрак"
                            heading.startsWith("ОБЕД") -> "Обед"
                            isBreak -> "Можно отдохнуть"
                            else -> schedule.subject
                        }
                        leftMeta = when {
                            heading == "ОКНО" -> "До следующего урока"
                            heading == "ЗАВТРАК" -> "После 2-го урока"
                            heading.startsWith("ОБЕД") -> "После 4-го урока · 15 минут"
                            isBreak -> "Время до следующего занятия"
                            else -> schedule.footer
                        }
                        leftTimerLabel = if (isBreak) "ДО СЛЕДУЮЩЕГО УРОКА" else "ОТСЧЁТ"
                        leftTimer = schedule.timer
                        rightTitle = if (nextLessonNumber > 0) "ПОТОМ · $nextLessonNumber УРОК" else "ПОТОМ"
                        rightSubject = schedule.nextSubject
                        rightMeta = listOf(schedule.nextTime, schedule.nextRoom).filter { it.isNotBlank() && it != "—" }.joinToString(" · ")
                        rightHomeworkLabel = if (isMealBreak) "ДОМАШНЕЕ ЗАДАНИЕ К СЛЕДУЮЩЕМУ УРОКУ" else "ДОМАШНЕЕ ЗАДАНИЕ"
                        rightHomework = homeworkFor(schedule.nextSubject)
                    }
                }

                views.setTextViewText(R.id.widget_left_title, leftTitle)
                views.setTextViewText(R.id.widget_left_subject, leftSubject)
                views.setTextViewText(R.id.widget_left_meta, leftMeta)
                views.setTextViewText(R.id.widget_left_timer_label, leftTimerLabel)
                views.setTextViewText(R.id.widget_left_timer, leftTimer)
                views.setTextViewText(R.id.widget_right_title, rightTitle)
                views.setTextViewText(R.id.widget_right_subject, rightSubject)
                views.setTextViewText(R.id.widget_right_meta, rightMeta)
                views.setTextViewText(R.id.widget_homework_label, rightHomeworkLabel)
                views.setTextViewText(R.id.widget_homework, rightHomework.take(180))

                val mealText = when {
                    currentNumber == 2 -> "ЗАВТРАК ПОСЛЕ 2 УРОКА"
                    currentNumber == 4 -> "ОБЕД ПОСЛЕ 4 УРОКА · ПЕРЕМЕНА 15 МИН"
                    heading == "ЗАВТРАК" -> "СЕЙЧАС ЗАВТРАК · ПРИЯТНОГО АППЕТИТА!"
                    heading.startsWith("ОБЕД") -> "СЕЙЧАС ОБЕД · ПЕРЕМЕНА 15 МИН"
                    else -> null
                }
                views.setViewVisibility(R.id.widget_meal, if (mealText == null) View.GONE else View.VISIBLE)
                if (mealText != null) views.setTextViewText(R.id.widget_meal, mealText)

                val firstArrivalIndex = firstRealIndex
                val arrivalText = firstArrivalIndex?.let { index ->
                    "ПРИЙТИ К ${index + 1} УРОКУ · ${starts[index].format(timeFormat)}"
                }
                val showArrival = beforeSchool && arrivalText != null
                views.setViewVisibility(
                    R.id.widget_arrival,
                    if (showArrival) View.VISIBLE else View.GONE
                )
                if (showArrival) views.setTextViewText(R.id.widget_arrival, arrivalText)

                val bus = ScheduleStore.nextBus(context)
                views.setViewVisibility(R.id.widget_bus, if (beforeSchool) View.VISIBLE else View.GONE)
                if (beforeSchool) {
                    views.setTextViewText(R.id.widget_bus,
                        if (bus != null) "АВТОБУС ${bus.route} · ${bus.departure} · Почта → Автостанция"
                        else "АВТОБУС · Почта → Автостанция Истра")
                    val busIntent = PendingIntent.getActivity(context, 73,
                        Intent(Intent.ACTION_VIEW, Uri.parse(BusScheduleRepository.URL)),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    views.setOnClickPendingIntent(R.id.widget_bus, busIntent)
                }

                val open = PendingIntent.getActivity(context, 72,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root, open)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
