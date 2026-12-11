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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

class MedTimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_SESSION_REFRESH) updateAll(context)
    }

    companion object {
        private const val ACTION_SESSION_REFRESH = "com.nir8.medtime.WIDGET_SESSION_REFRESH"
        private val slotNames = listOf("Morning", "Afternoon", "Evening")
        private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a")

        private fun slotTime(context: Context, slot: Int): LocalTime = Alarms.time(context, slot)

        private fun scheduleSessionRefresh(context: Context, now: LocalDateTime) {
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, MedTimeWidget::class.java).setAction(ACTION_SESSION_REFRESH)
            val pending = PendingIntent.getBroadcast(
                context, 719900, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val times = (0..2).map { slotTime(context, it) }
            val today = LocalDate.now()
            val next = times.map { LocalDateTime.of(today, it) }.filter { it.isAfter(now) }.minOrNull()
                ?: LocalDateTime.of(today.plusDays(1), times.minOrNull()!!)
            val trigger = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (Build.VERSION.SDK_INT >= 23) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            else manager.set(AlarmManager.RTC_WAKEUP, trigger, pending)
        }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, MedTimeWidget::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val now = LocalDateTime.now()
            scheduleSessionRefresh(context, now)
            val times = (0..2).map { slotTime(context, it) }
            val today = LocalDate.now()
            val activeSlot = (0..2).filter { !LocalDateTime.of(today, times[it]).isAfter(now) }
                .maxByOrNull { times[it] }
            val upcomingSlot = if (activeSlot == null) {
                times.indices.minByOrNull { times[it] }!!
            } else {
                (activeSlot + 1).takeIf { it <= 2 }
            }

            val db = Store(context)
            val medicines = db.all()
            val sessionSlot = activeSlot ?: upcomingSlot!!
            val group = medicines.filter {
                when (sessionSlot) { 0 -> it.morning; 1 -> it.afternoon; else -> it.evening }
            }
            val pendingMedicines = group.filter { !db.isDone(it.id, sessionSlot) }
            val nextMedicine = pendingMedicines.minByOrNull { medicine ->\n                Alarms.prefs(context).getLong("due_${medicine.id}_$sessionSlot", Long.MAX_VALUE).let { if (it > 0L) it else Long.MAX_VALUE }\n            }
            val sessionTaken = group.count { db.taken(it.id, sessionSlot) }
            val sessionMissed = group.count { db.missed(it.id, sessionSlot) }
            val sessionTotal = group.size
            val isSessionStarted = activeSlot != null
            val allRecorded = nextMedicine == null
            var chosenAt = 0L
            var chosenIsMedicineGap = false
            if (nextMedicine != null) {
                val saved = Alarms.prefs(context).getLong("nextAt_$sessionSlot", 0L)
                val savedId = Alarms.prefs(context).getLong("nextId_$sessionSlot", -1L)
                val isMedicineGap = group.indexOfFirst { it.id == nextMedicine.id } > 0 &&
                    saved > 0L && savedId == nextMedicine.id && Alarms.gapEnabled(context)
                chosenAt = if (isMedicineGap) saved else {
                    val due = LocalDateTime.of(today, Alarms.doseTime(context, nextMedicine, sessionSlot))
                    due.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                chosenIsMedicineGap = isMedicineGap
            }
            db.close()

            val nextSessionSlot = if (activeSlot == null) sessionSlot else upcomingSlot
            val nextSessionText = if (nextSessionSlot != null) {
                "Next session starts at " + times[nextSessionSlot].format(timeFormatter)
            } else {
                "Next session starts tomorrow at " + times.minOrNull()!!.format(timeFormatter)
            }

            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_medtime)
                if (medicines.isEmpty()) {
                    views.setTextViewText(R.id.widget_title, "MEDTIME")
                    views.setTextViewText(R.id.widget_medicine, "No medicines added")
                    views.setTextViewText(R.id.widget_detail, "Tap to open your schedule")
                    views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_start, android.view.View.GONE)
                } else if (allRecorded && isSessionStarted && group.isNotEmpty()) {
                    views.setTextViewText(R.id.widget_title, "SESSION COMPLETE")
                    views.setTextViewText(R.id.widget_medicine, "Congratulations! ${slotNames[sessionSlot]} session completed")
                    val nextText = if (nextSessionSlot != null) nextSessionText
                        else "Next session starts tomorrow at ${times.minOrNull()!!.format(timeFormatter)}"
                    views.setTextViewText(R.id.widget_detail,
                        "Taken: $sessionTaken/$sessionTotal\nMissed: $sessionMissed\n$nextText")
                    views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_start, android.view.View.GONE)
                } else if (isSessionStarted && group.isEmpty()) {
                    views.setTextViewText(R.id.widget_title, "CURRENT SESSION • ${slotNames[sessionSlot]}")
                    views.setTextViewText(R.id.widget_medicine, "No medicines scheduled")
                    views.setTextViewText(
                        R.id.widget_detail,
                        if (nextSessionSlot != null) nextSessionText
                        else "All sessions for today are completed. Next session starts tomorrow at ${times.minOrNull()!!.format(timeFormatter)}."
                    )
                    views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_start, android.view.View.GONE)
                } else if (nextMedicine != null) {
                    val slotName = slotNames[sessionSlot]
                    views.setTextViewText(R.id.widget_title, if (isSessionStarted) "CURRENT SESSION • $slotName" else "UP NEXT • $slotName")
                    views.setTextViewText(R.id.widget_medicine, pendingMedicines.joinToString("\n") { "• " + it.name }.let { names -> if (names.length > 180) names.take(177) + "…" else names })
                    val timing = if (chosenAt > 0L) DateTimeFormatter.ofPattern("h:mm a")
                        .format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(chosenAt), ZoneId.systemDefault())) else ""
                    val detail = if (!isSessionStarted) {
                        "Session starts at " + times[sessionSlot].format(timeFormatter)
                    } else {
                        listOf(nextMedicine.instruction, timing).filter { it.isNotBlank() }.joinToString(" • ")
                            .ifBlank { "Time for your medicine" }
                    }
                    views.setTextViewText(R.id.widget_detail, detail)
                    if (chosenIsMedicineGap) {
                        val remaining = (chosenAt - System.currentTimeMillis()).coerceAtLeast(0L)
                        if (remaining == 0L) {
                            views.setTextViewText(R.id.widget_countdown, "Next medicine due now")
                        } else if (Build.VERSION.SDK_INT >= 24) {
                            views.setChronometer(R.id.widget_countdown, android.os.SystemClock.elapsedRealtime() + remaining, "%s", true)
                            views.setChronometerCountDown(R.id.widget_countdown, true)
                        } else {
                            val mins = remaining / 60000L
                            views.setTextViewText(R.id.widget_countdown, "Next medicine in ${mins / 60}h ${mins % 60}m")
                        }
                        views.setViewVisibility(R.id.widget_countdown, android.view.View.VISIBLE)
                    } else {
                        views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    }
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_start, android.view.View.VISIBLE)
                    val startIntent = PendingIntent.getActivity(
                        context, 730000 + id,
                        Intent(context, MainActivity::class.java).putExtra("start_session", sessionSlot).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_start, startIntent)
                    val takenIntent = Intent(context, WidgetTakenReceiver::class.java)
                        .putExtra("id", nextMedicine.id).putExtra("slot", sessionSlot)
                    val takenPending = PendingIntent.getBroadcast(
                        context, 700000 + id, takenIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_taken, takenPending)
                } else {
                    // Before the first session starts, show its upcoming start rather than tomorrow's doses.
                    views.setTextViewText(R.id.widget_title, "UP NEXT • ${slotNames[sessionSlot]}")
                    views.setTextViewText(R.id.widget_medicine, "${slotNames[sessionSlot]} session")
                    views.setTextViewText(R.id.widget_detail, "Starts at " + times[sessionSlot].format(timeFormatter))
                    views.setViewVisibility(R.id.widget_countdown, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_taken, android.view.View.GONE)
                    views.setViewVisibility(R.id.widget_start, android.view.View.GONE)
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
        val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        notifications.cancel((id * 10 + slot).toInt())
        AlarmAudio.stopIfNoActive(context)
        MedTimeWidget.updateAll(context)
    }
}
