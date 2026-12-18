package com.schoolassistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.RemoteViews

class SchoolWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, manager, ids)
        val intent = Intent(context, SchoolWidgetProvider::class.java).setAction(ACTION_TICK)
        val pending = PendingIntent.getBroadcast(context, 71, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarm.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 60_000, 60_000, pending)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TICK) {
            val manager = AppWidgetManager.getInstance(context)
            updateAll(context, manager, manager.getAppWidgetIds(android.content.ComponentName(context, SchoolWidgetProvider::class.java)))
        }
    }

    companion object {
        private const val ACTION_TICK = "com.schoolassistant.WIDGET_TICK"
        fun updateAll(context: Context, manager: AppWidgetManager, ids: IntArray) {
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.school_widget)
                views.setTextViewText(R.id.widget_status, ScheduleStore.status(context))
                val now = java.time.LocalTime.now()
                val bus = runCatching { java.time.LocalTime.parse(ScheduleStore.busTime(context)) }.getOrNull()
                val busText = if (bus != null && now.isBefore(java.time.LocalTime.of(8, 30)))
                    "Автобус: ${bus.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))}" else ""
                views.setTextViewText(R.id.widget_bus, busText)
                views.setTextViewText(R.id.widget_homework, ScheduleStore.homework(context).ifBlank { "Домашние задания: пока не добавлены" })
                val open = PendingIntent.getActivity(context, 72, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root, open)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
