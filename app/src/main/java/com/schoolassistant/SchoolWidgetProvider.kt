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
import android.widget.RemoteViews
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class SchoolWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
        val intent = Intent(context, SchoolWidgetProvider::class.java).setAction(ACTION_TICK)
        val pending = PendingIntent.getBroadcast(
            context, 71, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + 60_000,
            60_000,
            pending
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            val manager = AppWidgetManager.getInstance(context)
            updateAll(
                context,
                manager,
                manager.getAppWidgetIds(ComponentName(context, SchoolWidgetProvider::class.java))
            )
        }
    }

    companion object {
        private const val ACTION_TICK = "com.schoolassistant.WIDGET_TICK"

        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.school_widget)
                val schedule = ScheduleStore.widgetSchedule(context)
                val day = java.time.LocalDate.now()
                    .format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale("ru")))
                    .replaceFirstChar { it.uppercase(Locale("ru")) }
                views.setTextViewText(R.id.widget_status, "$day · РАСПИСАНИЕ 9Д")
                views.setTextViewText(R.id.widget_subject, "9Д")
                val lessons = ScheduleStore.lessons(context)
                val lessonIds = intArrayOf(
                    R.id.widget_lesson_1, R.id.widget_lesson_2, R.id.widget_lesson_3,
                    R.id.widget_lesson_4, R.id.widget_lesson_5, R.id.widget_lesson_6,
                    R.id.widget_lesson_7
                )
                lessonIds.forEachIndexed { index, viewId ->
                    views.setTextViewText(viewId, lessons.getOrNull(index)?.subject.orEmpty().ifBlank { "—" })
                }
                views.setTextViewText(
                    R.id.widget_timer,
                    if (schedule.heading == "РАСПИСАНИЕ") "Добавь расписание в приложении"
                    else "${schedule.heading} · ${schedule.subject} · ${schedule.timer}"
                )

                val bus = ScheduleStore.nextBus(context)
                val beforeSchool = LocalTime.now().isBefore(LocalTime.of(8, 30))
                if (beforeSchool) {
                    views.setViewVisibility(R.id.widget_bus, android.view.View.VISIBLE)
                    views.setTextViewText(
                        R.id.widget_bus,
                        if (bus != null) "АВТОБУС ${bus.route} · ${bus.departure} · Почта → Автостанция"
                        else "АВТОБУС №3 · Почта → Автостанция · обнови расписание"
                    )
                    val busIntent = PendingIntent.getActivity(
                        context, 73,
                        Intent(Intent.ACTION_VIEW, Uri.parse(BusScheduleRepository.URL)),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_bus, busIntent)
                } else {
                    views.setViewVisibility(R.id.widget_bus, android.view.View.GONE)
                }

                val homework = ScheduleStore.homework(context).ifBlank { "пока не добавлено" }
                views.setTextViewText(R.id.widget_homework, "ДЗ · $homework".take(90))

                val open = PendingIntent.getActivity(
                    context, 72, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, open)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
