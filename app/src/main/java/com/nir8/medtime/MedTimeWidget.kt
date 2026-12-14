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
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,MedTimeWidget::class.java))
            if(ids.isEmpty()) return
            val db=Store(context)
            val all=db.all()
            ids.forEach { appWidgetId ->
                val views=RemoteViews(context.packageName,R.layout.widget_medtime)
                views.setTextViewText(R.id.widget_title,"MEDTIME • DAILY OVERVIEW")
                for(slot in 0..2) {
                    val group=all.filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }
                    val pending=group.filter { !db.isDone(it.id,slot) }
                    val taken=group.count { db.taken(it.id,slot) }
                    val before=pending.count { it.mealTiming=="BEFORE_FOOD" }
                    val after=pending.count { it.mealTiming=="AFTER_FOOD" }
                    val paused=pending.count { Alarms.isPaused(context,it.id,slot) || Alarms.prefs(context).contains("remembered_${it.id}_${slot}") }
                    val summary=if(group.isEmpty()) "No medicines scheduled" else
                        "$taken/${group.size} completed • ${pending.size} remaining\nBefore food: $before  •  After food: $after" + if(paused>0) "\nPaused: $paused" else ""
                    val viewId=when(slot){0->R.id.widget_morning;1->R.id.widget_afternoon;else->R.id.widget_evening}
                    views.setTextViewText(viewId,"${names[slot]}  •  ${if(group.isEmpty()) "—" else if(pending.isEmpty()) "COMPLETED" else "PENDING"}\n$summary")
                    val open=Intent(context,MainActivity::class.java).putExtra("session_slot",slot).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    val pi=android.app.PendingIntent.getActivity(context,720000+appWidgetId*3+slot,open,android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    views.setOnClickPendingIntent(viewId,pi)
                }
                views.setTextViewText(R.id.widget_detail,if(all.isEmpty()) "Add medicines in MedTime to see your daily plan." else "${all.size} medicines in your library • Tap a session to view its tablets.")
                val open=android.app.PendingIntent.getActivity(context,710000+appWidgetId,Intent(context,MainActivity::class.java),android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root,open)
                manager.updateAppWidget(appWidgetId,views)
            }
            db.close()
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