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
        private val rowIds = listOf(R.id.widget_morning, R.id.widget_afternoon, R.id.widget_evening)
        private val labelIds = listOf(R.id.widget_morning_label, R.id.widget_afternoon_label, R.id.widget_evening_label)
        private val countIds = listOf(R.id.widget_morning_count, R.id.widget_afternoon_count, R.id.widget_evening_count)
        private val progressIds = listOf(R.id.widget_morning_progress, R.id.widget_afternoon_progress, R.id.widget_evening_progress)

        fun updateAll(context: Context) {
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,MedTimeWidget::class.java))
            if(ids.isEmpty()) return
            val db=Store(context)
            try {
                val all=db.all()
                ids.forEach { appWidgetId ->
                    val views=RemoteViews(context.packageName,R.layout.widget_medtime)
                    views.setTextViewText(R.id.widget_title,"MEDTIME • DAILY PROGRESS")
                    for(slot in 0..2) {
                        val group=all.filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }
                        val taken=group.count { db.taken(it.id,slot) }
                        val percent=if(group.isEmpty()) 0 else taken*100/group.size
                        views.setTextViewText(labelIds[slot],names[slot])
                        views.setTextViewText(countIds[slot],"$taken/${group.size}")
                        views.setProgressBar(progressIds[slot],100,percent,false)
                        val open=Intent(context,MainActivity::class.java).putExtra("session_slot",slot)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        val pi=android.app.PendingIntent.getActivity(context,720000+appWidgetId*3+slot,open,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                        views.setOnClickPendingIntent(rowIds[slot],pi)
                    }
                    val pending=all.sumOf { medicine -> (0..2).count { slot ->
                        val enabled=when(slot){0->medicine.morning;1->medicine.afternoon;else->medicine.evening}
                        enabled && !db.isDone(medicine.id,slot)
                    } }
                    val before=all.count { it.mealTiming=="BEFORE_FOOD" }
                    val after=all.count { it.mealTiming=="AFTER_FOOD" }
                    val missed=all.sumOf { medicine -> (0..2).count { slot ->
                        val enabled=when(slot){0->medicine.morning;1->medicine.afternoon;else->medicine.evening}
                        enabled && db.missed(medicine.id,slot)
                    } }
                    views.setTextViewText(R.id.widget_detail,
                        if(all.isEmpty()) "Add medicines to see your daily progress."
                        else "${all.size} medicines • $pending pending • $missed missed • $before before food • $after after food")
                    val open=android.app.PendingIntent.getActivity(context,710000+appWidgetId,
                        Intent(context,MainActivity::class.java),android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    views.setOnClickPendingIntent(R.id.widget_root,open)
                    manager.updateAppWidget(appWidgetId,views)
                }
            } finally { db.close() }
        }
    }
}

class WidgetTakenReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id=intent.getLongExtra("id",-1L)
        val slot=intent.getIntExtra("slot",0)
        if(id<=0L || slot !in 0..2) return
        Alarms.afterTaken(context,id,slot)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel((id*10+slot).toInt())
        AlarmAudio.stopIfNoActive(context)
        MedTimeWidget.updateAll(context)
    }
}
