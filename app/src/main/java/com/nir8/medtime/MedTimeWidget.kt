package com.nir8.medtime

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MedTimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_SESSION_REFRESH) updateAll(context)
    }
    companion object {
        private const val ACTION_SESSION_REFRESH = "com.nir8.medtime.WIDGET_SESSION_REFRESH"
        private val names = listOf("Morning", "Afternoon", "Evening")
        private val formatter = DateTimeFormatter.ofPattern("h:mm a")
        private fun scheduleRefresh(context: Context) {
            val manager=context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent=Intent(context,MedTimeWidget::class.java).setAction(ACTION_SESSION_REFRESH)
            val pending=PendingIntent.getBroadcast(context,719900,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val now=LocalDateTime.now()
            val next=(0..2).map { LocalDateTime.of(now.toLocalDate(),Alarms.time(context,it)) }
                .filter { it.isAfter(now) }.minOrNull()
                ?: LocalDateTime.of(now.toLocalDate().plusDays(1),(0..2).map{Alarms.time(context,it)}.minOrNull()!!)
            val at=next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if(Build.VERSION.SDK_INT>=23) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending)
            else manager.set(AlarmManager.RTC_WAKEUP,at,pending)
        }
        fun updateAll(context: Context) {
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,MedTimeWidget::class.java))
            if(ids.isEmpty()) return
            scheduleRefresh(context)
            val slot=Alarms.currentOrNextSlot(context)
            val db=Store(context)
            val all=db.all()
            val group=all.filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }
            val pending=group.filter { !db.isDone(it.id,slot) }
            val started=Alarms.sessionStarted(context,slot)
            val deferred=Alarms.sessionDeferred(context,slot)
            val prefs=Alarms.prefs(context)
            val next=pending.firstOrNull { it.category!="PHARMACY" }
            val due=next?.let { prefs.getLong("due_${it.id}_$slot",0L) } ?: 0L
            val taken=group.count { db.taken(it.id,slot) }
            db.close()
            ids.forEach { appWidgetId ->
                val views=RemoteViews(context.packageName,R.layout.widget_medtime)
                views.setTextViewText(R.id.widget_title,when {
                    all.isEmpty()->"MEDTIME"
                    started->"CURRENT SESSION • ${names[slot].uppercase()}"
                    deferred->"POSTPONED • ${names[slot].uppercase()}"
                    else->"UP NEXT • ${names[slot].uppercase()}"
                })
                views.setTextViewText(R.id.widget_medicine,when {
                    all.isEmpty()->"No medicines added"
                    pending.isEmpty()->"All medicines in this session are completed"
                    else->pending.mapIndexed { index,m ->
                        val stamp=if(m.category=="PHARMACY") 0L else if(started) prefs.getLong("due_${m.id}_$slot",0L)
                            else {
                                val ayurvedicIndex=group.filter { it.category!="PHARMACY" }.indexOfFirst { it.id==m.id }.coerceAtLeast(0)
                                LocalDateTime.of(LocalDateTime.now().toLocalDate(),Alarms.time(context,slot))
                                    .plusMinutes((if(Alarms.gapEnabled(context)) ayurvedicIndex*Alarms.gap(context) else 0).toLong())
                                    .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                            }
                        (if(prefs.contains("remembered_${m.id}_${slot}")) "↪ REMIND LATER: " else "• ") + "${m.name}" + when(m.mealTiming){"BEFORE_FOOD"->" • Before food";"AFTER_FOOD"->" • After food";else->""} + if(m.category=="PHARMACY") " • together" else if(stamp>0L) "  "+formatter.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(stamp),ZoneId.systemDefault())) else ""
                    }.joinToString("\n").let { if(it.length>220) it.take(217)+"…" else it }
                })
                views.setTextViewText(R.id.widget_detail,when {
                    all.isEmpty()->"Tap to open your schedule"
                    pending.isEmpty()->"Taken: $taken/${group.size}"
                    started && pending.any { prefs.contains("remembered_${it.id}_${slot}") }->"Reminded later items stay here without another alarm. Mark them taken when ready."
                    started && next==null && pending.any { it.category=="PHARMACY" }->"Pharmacy tablets are grouped together in one reminder."
                    started->"Next Ayurvedic medicine: ${next?.name ?: ""}" + if(due>0L) " • " + formatter.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(due),ZoneId.systemDefault())) else ""
                    deferred->"Session is waiting. Tap Start now whenever you're ready."
                    else->"Session starts at " + formatter.format(LocalDateTime.of(LocalDateTime.now().toLocalDate(),Alarms.time(context,slot)))
                })
                val activeGap=started && due>System.currentTimeMillis()
                if(activeGap && Build.VERSION.SDK_INT>=24) {
                    val remaining=due-System.currentTimeMillis()
                    views.setChronometer(R.id.widget_countdown,android.os.SystemClock.elapsedRealtime()+remaining,"%s",true)
                    views.setChronometerCountDown(R.id.widget_countdown,true)
                    views.setViewVisibility(R.id.widget_countdown,android.view.View.VISIBLE)
                } else views.setViewVisibility(R.id.widget_countdown,android.view.View.GONE)
                views.setViewVisibility(R.id.widget_taken,android.view.View.GONE)
                views.setViewVisibility(R.id.widget_start,if(!started && pending.isNotEmpty()) android.view.View.VISIBLE else android.view.View.GONE)
                views.setViewVisibility(R.id.widget_later,if(!started && !deferred && pending.isNotEmpty()) android.view.View.VISIBLE else android.view.View.GONE)
                val startIntent=Intent(context,SessionActionReceiver::class.java).setAction("com.nir8.medtime.START_SESSION").putExtra("slot",slot)
                val start=PendingIntent.getBroadcast(context,730000+appWidgetId,startIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_start,start)
                val laterIntent=Intent(context,SessionActionReceiver::class.java).setAction("com.nir8.medtime.LATER_SESSION").putExtra("slot",slot)
                val later=PendingIntent.getBroadcast(context,740000+appWidgetId,laterIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_later,later)
                val open=PendingIntent.getActivity(context,710000+appWidgetId,Intent(context,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root,open)
                manager.updateAppWidget(appWidgetId,views)
            }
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