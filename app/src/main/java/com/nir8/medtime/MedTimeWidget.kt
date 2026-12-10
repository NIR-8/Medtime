package com.nir8.medtime

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class MedTimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context)
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, MedTimeWidget::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val db = Store(context)
            val medicines = db.all()
            var chosen: Pair<Medicine, Int>? = null
            var chosenAt = Long.MAX_VALUE
            var chosenIsMedicineGap = false
            val now = System.currentTimeMillis()
            for (slot in 0..2) {
                val group = medicines.filter {
                    when (slot) { 0 -> it.morning; 1 -> it.afternoon; else -> it.evening }
                }
                val next = group.firstOrNull { !db.isDone(it.id, slot) } ?: continue
                val saved = Alarms.prefs(context).getLong("nextAt_$slot", 0L)
                val savedId = Alarms.prefs(context).getLong("nextId_$slot", -1L)
                val isMedicineGap = group.indexOfFirst { it.id == next.id } > 0 &&
                    saved > 0L && savedId == next.id && Alarms.gapEnabled(context)
                val at = if (isMedicineGap) saved
                         else Alarms.doseTime(context, next, slot).let { t ->
                             val today = java.time.LocalDate.now()
                             var dt = java.time.LocalDateTime.of(today, t)
                             if (dt.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() < now)
                                 dt = dt.plusDays(1)
                             dt.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                         }
                if (at < chosenAt) { chosenAt = at; chosen = next to slot; chosenIsMedicineGap = isMedicineGap }
            }
            db.close()

            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_medtime)
                if (chosen == null) {
                    views.setTextViewText(R.id.widget_title, "MedTime")
                    views.setTextViewText(R.id.widget_medicine, if (medicines.isEmpty()) "No medicines added" else "All caught up!")
                    views.setTextViewText(R.id.widget_detail, if (medicines.isEmpty()) "Tap to open your schedule" else "Today's scheduled doses are recorded.")
                    views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                } else {
                    val (medicine, slot) = chosen!!
                    val slotName = listOf("Morning", "Afternoon", "Evening")[slot]
                    views.setTextViewText(R.id.widget_title, "NEXT • $slotName")
                    views.setTextViewText(R.id.widget_medicine, medicine.name)
                    val timing = if (chosenAt == Long.MAX_VALUE) "" else
                        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(chosenAt))
                    views.setTextViewText(R.id.widget_detail, listOf(medicine.instruction, timing).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Time for your medicine" })
                    if (chosenIsMedicineGap) {
                        val remaining=(chosenAt-now).coerceAtLeast(0L)
                        if(remaining==0L) {
                            views.setTextViewText(R.id.widget_countdown,"Next medicine due now")
                        } else if(android.os.Build.VERSION.SDK_INT>=24) {
                            views.setChronometer(R.id.widget_countdown, android.os.SystemClock.elapsedRealtime()+remaining, "%s", true)
                            views.setChronometerCountDown(R.id.widget_countdown,true)
                        } else {
                            val mins=(remaining/60000L)
                            val hours=mins/60L
                            val rest=mins%60L
                            views.setTextViewText(R.id.widget_countdown,"Next medicine in ${hours}h ${rest}m")
                        }
                        views.setViewVisibility(R.id.widget_countdown, android.view.View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    }
                    views.setViewVisibility(R.id.widget_taken, android.view.View.VISIBLE)
                    val takenIntent = Intent(context, WidgetTakenReceiver::class.java)
                        .putExtra("id", medicine.id).putExtra("slot", slot)
                    val takenPending = PendingIntent.getBroadcast(
                        context, 700000 + id, takenIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_taken, takenPending)
                }
                val openIntent = PendingIntent.getActivity(
                    context, 710000 + id, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, openIntent)
                manager.updateAppWidget(id, views)
            }
        }
    }
}

class WidgetTakenReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1L)
        val slot = intent.getIntExtra("slot", 0)
        if (id <= 0L || slot !in 0..2) return
        Alarms.afterTaken(context, id, slot)
        context.stopService(Intent(context, AlarmSoundService::class.java))
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        notifications.cancel((id * 10 + slot).toInt())
        MedTimeWidget.updateAll(context)
    }
}
