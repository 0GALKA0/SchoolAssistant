package com.schoolassistant

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

object WidgetUpdater {
    fun update(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, SchoolWidgetProvider::class.java))
        if (ids.isNotEmpty()) SchoolWidgetProvider.updateAll(context, manager, ids)
    }
}
