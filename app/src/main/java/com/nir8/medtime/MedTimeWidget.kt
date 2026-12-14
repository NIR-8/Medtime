package com.nir8.medtime

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class MedTimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)

    companion object {
        private val names = listOf("Morning", "Afternoon", "Evening")
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, MedTimeWidget::class.java))
            if (ids.isEmpty()) return
            val db = Store(context)
            try {
                val all = db.all()
                ids.forEach { appWidgetId ->
                    val views = RemoteViews(context.packageName, R.layout.widget_medtime)
                    views.setTextViewText(R.id.widget_title, "TODAY")
                    var totalCompleted = 0
                    var totalScheduled = 0
                    var totalMissed = 0
                    for (slot in 0..2) {
                        val group = all.filter { medicine -> when (slot) { 0 -> medicine.morning; 1 -> medicine.afternoon; else -> medicine.evening } }
                        val taken = group.count { db.taken(it.id, slot) }
                        val missed = group.count { db.missed(it.id, slot) }
                        val remaining = (group.size - taken - missed).coerceAtLeast(0)
                        val completed = taken
                        val rowId = when (slot) { 0 -> R.id.widget_morning; 1 -> R.id.widget_afternoon; else -> R.id.widget_evening }
                        val countId = when (slot) { 0 -> R.id.widget_morning_count; 1 -> R.id.widget_afternoon_count; else -> R.id.widget_evening_count }
                        val leftId = when (slot) { 0 -> R.id.widget_morning_left; 1 -> R.id.widget_afternoon_left; else -> R.id.widget_evening_left }
                        val progressId = when (slot) { 0 -> R.id.widget_morning_progress; 1 -> R.id.widget_afternoon_progress; else -> R.id.widget_evening_progress }
                        val open = Intent(context, MainActivity::class.java).putExtra("session_slot", slot)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        val pi = android.app.PendingIntent.getActivity(context, 720000 + appWidgetId * 3 + slot, open,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                        views.setTextViewText(rowId, names[slot])
                        views.setTextViewText(countId, "$taken / ${group.size}")
                        views.setTextViewText(leftId, remaining.toString())
                        views.setProgressBar(progressId, 100, if (group.isEmpty()) 0 else (completed * 100 / group.size).coerceIn(0, 100), false)
                        views.setOnClickPendingIntent(rowId, pi)
                        totalCompleted += completed
                        totalScheduled += group.size
                        totalMissed += missed
                    }
                    val open = android.app.PendingIntent.getActivity(context, 710000 + appWidgetId,
                        Intent(context, MainActivity::class.java),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    views.setTextViewText(R.id.widget_detail, "$totalCompleted / $totalScheduled taken • $totalMissed missed • Tap a session to open")
                    views.setOnClickPendingIntent(R.id.widget_root, open)
                    manager.updateAppWidget(appWidgetId, views)
                }
            } finally { db.close() }
        }
    }
}

class WidgetTakenReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1L)
        val slot = intent.getIntExtra("slot", 0)
        if (id <= 0L || slot !in 0..2) return
        Alarms.afterTaken(context, id, slot)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel((id * 10 + slot).toInt())
        AlarmAudio.stopIfNoActive(context)
        MedTimeWidget.updateAll(context)
    }
}