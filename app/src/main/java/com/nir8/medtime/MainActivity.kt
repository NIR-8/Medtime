package com.nir8.medtime

import android.Manifest
import android.app.*
import android.app.DownloadManager
import android.net.Uri
import android.provider.Settings
import android.os.Environment
import java.net.HttpURLConnection
import java.net.URL
import android.content.*
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64
import java.io.File

private object Palette {
    const val ink = 0xFF183B32.toInt()
    const val green = 0xFF26745A.toInt()
    const val mint = 0xFFE5F2EA.toInt()
    const val paper = 0xFFF5F7F3.toInt()
    const val white = 0xFFFFFFFF.toInt()
    const val muted = 0xFF718078.toInt()
    const val line = 0xFFE4EAE5.toInt()
    const val amber = 0xFFF6EBD6.toInt()
    const val amberInk = 0xFF916321.toInt()
}
data class Medicine(val id: Long, val name: String, val instruction: String, val method: String, val morning: Boolean, val afternoon: Boolean, val evening: Boolean, val imageUri:String?)
class Store(c: Context) : SQLiteOpenHelper(c, "medtime.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE medicine(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT,instruction TEXT,method TEXT,morning INTEGER,afternoon INTEGER,evening INTEGER,image_uri TEXT)")
        db.execSQL("CREATE TABLE taken(medicine_id INTEGER,slot INTEGER,day TEXT,taken_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(medicine_id,slot,day))")
        db.execSQL("CREATE TABLE missed(medicine_id INTEGER,slot INTEGER,day TEXT,marked_at INTEGER,PRIMARY KEY(medicine_id,slot,day))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if(old<2) db.execSQL("ALTER TABLE medicine ADD COLUMN image_uri TEXT")
        if(old<3) db.execSQL("ALTER TABLE taken ADD COLUMN taken_at INTEGER NOT NULL DEFAULT 0")
        if(old<4) db.execSQL("CREATE TABLE missed(medicine_id INTEGER,slot INTEGER,day TEXT,marked_at INTEGER,PRIMARY KEY(medicine_id,slot,day))")
    }
    fun all(): List<Medicine> = readableDatabase.rawQuery("SELECT * FROM medicine ORDER BY name COLLATE NOCASE, id", null).use { c ->
        buildList { while(c.moveToNext()) add(Medicine(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4)==1,c.getInt(5)==1,c.getInt(6)==1,c.getString(7))) }
    }
    fun add(n:String,i:String,m:String,a:Boolean,b:Boolean,d:Boolean,image:String?):Long {
        val values=android.content.ContentValues().apply {
            put("name",n); put("instruction",i); put("method",m)
            put("morning",if(a)1 else 0); put("afternoon",if(b)1 else 0); put("evening",if(d)1 else 0)
            put("image_uri",image)
        }
        return writableDatabase.insert("medicine",null,values)
    }
    fun update(id:Long,n:String,i:String,m:String,a:Boolean,b:Boolean,d:Boolean,image:String?) {
        writableDatabase.execSQL("UPDATE medicine SET name=?,instruction=?,method=?,morning=?,afternoon=?,evening=?,image_uri=? WHERE id=?", arrayOf(n,i,m,if(a)1 else 0,if(b)1 else 0,if(d)1 else 0,image,id))
    }
    fun taken(id:Long,s:Int):Boolean = readableDatabase.rawQuery("SELECT 1 FROM taken WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString())).use{it.moveToFirst()}
    fun missed(id:Long,s:Int):Boolean = readableDatabase.rawQuery("SELECT 1 FROM missed WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString())).use{it.moveToFirst()}
    fun isDone(id:Long,s:Int)=taken(id,s)||missed(id,s)
    fun markMissed(id:Long,s:Int) { writableDatabase.execSQL("INSERT OR IGNORE INTO missed(medicine_id,slot,day,marked_at) VALUES(?,?,?,?)",arrayOf(id,s,LocalDate.now().toString(),System.currentTimeMillis())) }
    fun mark(id:Long,s:Int) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO taken(medicine_id,slot,day,taken_at) VALUES(?,?,?,?)",
            arrayOf(id,s,LocalDate.now().toString(),System.currentTimeMillis()))
    }
    fun unmark(id:Long,s:Int) {
        writableDatabase.delete("taken","medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString()))
        writableDatabase.delete("missed","medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString()))
    }
    fun history(): List<String> = readableDatabase.rawQuery(
        "SELECT medicine.name,events.slot,events.day,events.event_at,events.status FROM (" +
        "SELECT medicine_id,slot,day,taken_at AS event_at,'TAKEN' AS status FROM taken UNION ALL " +
        "SELECT medicine_id,slot,day,marked_at AS event_at,'MISSED' AS status FROM missed) events " +
        "LEFT JOIN medicine ON medicine.id=events.medicine_id ORDER BY events.day DESC,events.event_at DESC LIMIT 200",null
    ).use { cursor ->
        buildList {
            while(cursor.moveToNext()) {
                val name=cursor.getString(0) ?: "Deleted medicine"
                val slot=listOf("Morning","Afternoon","Evening").getOrElse(cursor.getInt(1)){"Dose"}
                val day=cursor.getString(2) ?: ""
                val at=cursor.getLong(3)
                val time=if(at>0) java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at)) else "Time not recorded"
                add("$day • $slot • $name • ${cursor.getString(4)} • $time")
            }
        }
    }
    fun remove(id:Long) { writableDatabase.delete("medicine","id=?",arrayOf("$id")); writableDatabase.delete("taken","medicine_id=?",arrayOf("$id")); writableDatabase.delete("missed","medicine_id=?",arrayOf("$id")) }
    fun clearAll() { writableDatabase.delete("taken",null,null); writableDatabase.delete("missed",null,null); writableDatabase.delete("medicine",null,null) }
}
object Alarms {
    private val defaults = listOf("08:00","13:00","19:00")
    fun prefs(c:Context)=c.getSharedPreferences("schedule",0)
    fun time(c:Context,s:Int)=LocalTime.parse(prefs(c).getString("time$s",defaults[s])!!)
    fun gap(c:Context)=prefs(c).getInt("gap",10)
    fun gapEnabled(c:Context)=prefs(c).getBoolean("gap_enabled",true)
    fun doseTime(c:Context,m:Medicine,s:Int):LocalTime {
        val group=Store(c).use { db -> db.all().filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} } }
        val index=group.indexOfFirst{it.id==m.id}.coerceAtLeast(0)
        return time(c,s).plusMinutes((if(gapEnabled(c)) index*gap(c) else 0).toLong())
    }
    fun cancelMedicine(c:Context,id:Long) {
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        for(s in 0..2) {
            val pi=PendingIntent.getBroadcast(c,(id*10+s).toInt(),Intent(c,ReminderReceiver::class.java),PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            if(pi!=null) { am.cancel(pi); pi.cancel() }
            nm.cancel((id*10+s).toInt())
        }
        c.stopService(Intent(c,AlarmSoundService::class.java))
    }
    fun schedule(c:Context) {
        val db=Store(c); val all=db.all()
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        all.forEach { m -> for(s in 0..2) {
            val pi=PendingIntent.getBroadcast(c,(m.id*10+s).toInt(),Intent(c,ReminderReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.cancel(pi)
        } }
        for(s in 0..2) {
            val group=all.filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} }
            val next=group.firstOrNull { !db.isDone(it.id,s) }
            if(next!=null) {
                val index=group.indexOfFirst { it.id==next.id }
                if(index==0) scheduleOne(c,next,s)
                else {
                    val saved=prefs(c).getLong("nextAt_$s",0L)
                    val savedId=prefs(c).getLong("nextId_$s",-1L)
                    val due=if(saved>0L && savedId==next.id) LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(saved),ZoneId.systemDefault())
                            else LocalDateTime.now().plusMinutes(if(gapEnabled(c)) gap(c).toLong() else 0L)
                    scheduleAt(c,next,s,due)
                }
            } else prefs(c).edit().remove("nextAt_$s").remove("nextId_$s").apply()
        }
        db.close()
        MedTimeWidget.updateAll(c)
    }
    fun scheduleOne(c:Context,m:Medicine,s:Int) {
        var dt=LocalDateTime.of(LocalDate.now(),time(c,s))
        if(!dt.isAfter(LocalDateTime.now())) dt=dt.plusDays(1)
        scheduleAt(c,m,s,dt)
    }
    private fun scheduleAt(c:Context,m:Medicine,s:Int,dt:LocalDateTime) {
        val i=Intent(c,ReminderReceiver::class.java).putExtra("id",m.id).putExtra("name",m.name).putExtra("instruction",m.instruction).putExtra("slot",s)
        val pi=PendingIntent.getBroadcast(c,(m.id*10+s).toInt(),i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val ms=dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        prefs(c).edit().putLong("nextAt_${s}",ms).putLong("nextId_${s}",m.id).apply()
        if(Build.VERSION.SDK_INT>=31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,ms,pi)
        } else {
            val show=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(ms,show),pi)
        }
        MedTimeWidget.updateAll(c)
    }
    fun afterMissed(c:Context,id:Long,slot:Int) {
        val db=Store(c)
        if(db.isDone(id,slot)) { db.close(); MedTimeWidget.updateAll(c); return }
        val group=db.all().filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }
        db.markMissed(id,slot)
        val index=group.indexOfFirst { it.id==id }
        val next=group.drop(index+1).firstOrNull { !db.isDone(it.id,slot) }
        if(next!=null) scheduleAt(c,next,slot,LocalDateTime.now().plusMinutes(if(gapEnabled(c)) gap(c).toLong() else 0L))
        else prefs(c).edit().remove("nextAt_$slot").remove("nextId_$slot").apply()
        db.close()
        MedTimeWidget.updateAll(c)
    }
    fun afterTaken(c:Context,id:Long,slot:Int) {
        val db=Store(c)
        if(db.isDone(id,slot)) { db.close(); MedTimeWidget.updateAll(c); return }
        val group=db.all().filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }
        db.mark(id,slot)
        val index=group.indexOfFirst { it.id==id }
        val next=group.drop(index+1).firstOrNull { !db.isDone(it.id,slot) }
        if(next!=null) scheduleAt(c,next,slot,LocalDateTime.now().plusMinutes(if(gapEnabled(c)) gap(c).toLong() else 0L))
        else prefs(c).edit().remove("nextAt_$slot").remove("nextId_$slot").apply()
        db.close()
        MedTimeWidget.updateAll(c)
    }
}
class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val id=i.getLongExtra("id",-1); val slot=i.getIntExtra("slot",0)
        val name=i.getStringExtra("name") ?: "Medicine"
        val instruction=i.getStringExtra("instruction") ?: ""
        val db=Store(c)
        val medicine=db.all().firstOrNull { it.id==id }
        val first=db.all().filter { when(slot){0->it.morning;1->it.afternoon;else->it.evening} }.firstOrNull()?.id==id
        db.close()
        if(first && medicine!=null) Alarms.scheduleOne(c,medicine,slot)
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) {
            val channel=NotificationChannel("medtime_alarm_v2","Medicine alarm reminders",NotificationManager.IMPORTANCE_HIGH)
            channel.setSound(null,null)
            nm.createNotificationChannel(channel)
        }
        val soundIntent=Intent(c,AlarmSoundService::class.java).putExtra("name",name)
        try {
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(soundIntent) else c.startService(soundIntent)
        } catch(_:Exception) { /* Keep the high-priority reminder notification even if playback is restricted. */ }
        val fullScreen=PendingIntent.getActivity(c,(id*10+slot).toInt(),
            Intent(c,AlarmScreenActivity::class.java).putExtra("id",id).putExtra("name",name)
                .putExtra("instruction",instruction).putExtra("slot",slot).putExtra("image",medicine?.imageUri),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openApp=PendingIntent.getActivity(c,800000+(id*10+slot).toInt(),
            Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val mark=PendingIntent.getBroadcast(c,(id*10+slot).toInt(),Intent(c,TakenReceiver::class.java).putExtra("id",id).putExtra("slot",slot),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,"medtime_alarm_v2") else Notification.Builder(c)
        nm.notify((id*10+slot).toInt(),b.setSmallIcon(R.drawable.ic_notification).setContentTitle("$name • ${listOf("Morning","Afternoon","Evening")[slot]}")
            .setContentText(instruction.ifBlank{"Time for your medicine"}).setContentIntent(openApp)
            .setFullScreenIntent(fullScreen,true).setCategory(Notification.CATEGORY_ALARM)
            .setPriority(Notification.PRIORITY_MAX).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setAutoCancel(false)
            .addAction(android.R.drawable.checkbox_on_background,"Taken",mark).build())
    }
}

class AlarmSoundService:Service() {
    private var player:MediaPlayer?=null
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val nm=getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) {
            val channel=NotificationChannel("medtime_playback","Active medicine alarm",NotificationManager.IMPORTANCE_LOW)
            channel.setSound(null,null)
            nm.createNotificationChannel(channel)
        }
        val notification=if(Build.VERSION.SDK_INT>=26) Notification.Builder(this,"medtime_playback") else Notification.Builder(this)
        startForeground(9001,notification.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("MedTime alarm is ringing")
            .setContentText("Open MedTime and tap Taken to stop the ringtone.")
            .setOngoing(true).build())
        if(player==null) try {
            val uri=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: throw IllegalStateException("No alarm ringtone is configured")
            player=MediaPlayer().apply {
                setWakeMode(this@AlarmSoundService, android.os.PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@AlarmSoundService,uri)
                isLooping=true
                setOnPreparedListener { mp -> try { mp.start() } catch(_:Exception) { stopSelf() } }
                setOnErrorListener { mp,_,_-> mp.release();player=null;stopSelf();true }
                prepareAsync()
            }
        } catch(_:Exception) { stopSelf() }
        return START_NOT_STICKY
    }
    override fun onDestroy() { player?.let { try{if(it.isPlaying)it.stop()}catch(_:Exception){};it.release() };player=null;super.onDestroy() }
}

class TakenReceiver:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ val id=i.getLongExtra("id",-1);val slot=i.getIntExtra("slot",0);Alarms.afterTaken(c,id,slot);c.stopService(Intent(c,AlarmSoundService::class.java));(c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((id*10+slot).toInt()) } }
class BootReceiver:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ Alarms.schedule(c) } }

class MainActivity:Activity() {
    private lateinit var db:Store
    private lateinit var root:LinearLayout
    private fun dp(n:Int)= (n*resources.displayMetrics.density).toInt()
    private fun shape(color:Int,radius:Float=18f,stroke:Int?=null)=GradientDrawable().apply{setColor(color);cornerRadius=dp(radius.toInt()).toFloat();if(stroke!=null)setStroke(dp(1),stroke)}
    private fun txt(t:String,size:Float=14f,color:Int=Palette.ink,bold:Boolean=false)=TextView(this).apply{text=t;textSize=size;setTextColor(color);if(bold)typeface=Typeface.DEFAULT_BOLD}
    private fun action(t:String,primary:Boolean=false,onClick:()->Unit)=TextView(this).apply{text=t;textSize=14f;typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(if(primary)Palette.white else Palette.green);background=shape(if(primary)Palette.green else Palette.mint,14f);setPadding(dp(16),dp(12),dp(16),dp(12));setOnClickListener{onClick()}}
    private fun section(t:String)=txt(t.uppercase(Locale.getDefault()),11f,Palette.muted,true).apply{letterSpacing=.12f;setPadding(0,dp(22),0,dp(10))}
    override fun onCreate(b:Bundle?){
        super.onCreate(b);db=Store(this);window.statusBarColor=Palette.ink;window.navigationBarColor=Palette.paper
        if(Build.VERSION.SDK_INT>=23)window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),8)
        render();requestExactAlarmAccessIfNeeded();requestFullScreenAlarmAccessIfNeeded();Alarms.schedule(this)
    }
    override fun onResume(){super.onResume();if(::root.isInitialized){render();if(Build.VERSION.SDK_INT>=31){val am=getSystemService(Context.ALARM_SERVICE) as AlarmManager;if(am.canScheduleExactAlarms())Alarms.schedule(this)}}}
    private fun requestExactAlarmAccessIfNeeded(){
        if(Build.VERSION.SDK_INT>=31){
            val am=getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if(!am.canScheduleExactAlarms()){
                AlertDialog.Builder(this).setTitle("Allow reliable medicine alarms")
                    .setMessage("MedTime needs permission to schedule exact alarms so reminders can ring close to the times you choose. Without it, Android may delay reminders.")
                    .setNegativeButton("Not now",null)
                    .setPositiveButton("Allow"){_,_->try{startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,android.net.Uri.parse("package:$packageName")))}catch(_:Exception){}}
                    .show()
            }
        }
    }
    private fun requestFullScreenAlarmAccessIfNeeded(){
        if(Build.VERSION.SDK_INT>=34 && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()){
            AlertDialog.Builder(this).setTitle("Allow full-screen medicine alarms")
                .setMessage("Allow MedTime to show the medicine alarm over your lock screen. Android may otherwise show only a notification.")
                .setNegativeButton("Later",null)
                .setPositiveButton("Allow"){_,_->try{startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,android.net.Uri.parse("package:$packageName")))}catch(_:Exception){}}
                .show()
        }
    }
    private fun render(){
        val scroll=ScrollView(this).apply{clipToPadding=false}
        root=LinearLayout(this).apply{orientation=1;setPadding(dp(18),dp(12),dp(18),dp(30));setBackgroundColor(Palette.paper)}
        scroll.addView(root);setContentView(scroll)
        val header=LinearLayout(this).apply{orientation=1;setPadding(dp(20),dp(18),dp(20),dp(20));background=shape(Palette.ink,24f)}
        val brand=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
        brand.addView(ImageView(this).apply{setImageResource(R.drawable.ic_medtime);layoutParams=LinearLayout.LayoutParams(dp(48),dp(48))})
        val brandText=LinearLayout(this).apply{orientation=1;setPadding(dp(12),0,0,0)}
        brandText.addView(txt("MedTime",23f,Palette.white,true));brandText.addView(txt("A calmer daily routine",12f,0xFFBBD5C7.toInt()))
        brand.addView(brandText);header.addView(brand)
        header.addView(txt(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM",Locale.getDefault())),13f,0xFFE2EEE7.toInt()).apply{setPadding(0,dp(18),0,0)})
        val medicines=db.all()
        val doses=medicines.sumOf{listOf(it.morning,it.afternoon,it.evening).count{v->v}}
        val done=medicines.sumOf{m->(0..2).count{s->(when(s){0->m.morning;1->m.afternoon;else->m.evening}) && db.taken(m.id,s)}}
        val progressCard=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));background=shape(0xFF315A4C.toInt(),16f)}
        progressCard.addView(txt("TODAY'S PROGRESS",10f,0xFFBBD5C7.toInt(),true))
        progressCard.addView(txt("$done of $doses reminders completed",17f,Palette.white,true).apply{setPadding(0,dp(5),0,dp(8))})
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=doses.coerceAtLeast(1);progress=done;progressTintList=android.content.res.ColorStateList.valueOf(0xFFB8E2C7.toInt());progressBackgroundTintList=android.content.res.ColorStateList.valueOf(0xFF527466.toInt())}
        progressCard.addView(bar,LinearLayout.LayoutParams(-1,dp(6)));header.addView(progressCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(18)})
        root.addView(header)
        root.addView(section("Daily reminder times"))
        val times=LinearLayout(this).apply{orientation=0}
        listOf("Morning","Afternoon","Evening").forEachIndexed{s,n->
            val tile=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(5),dp(12),dp(5),dp(12));background=shape(Palette.white,16f,Palette.line)}
            tile.addView(txt(listOf("☀","◷","☾")[s],18f,Palette.green,true))
            tile.addView(txt(n,11f,Palette.muted,true).apply{setPadding(0,dp(4),0,dp(3))})
            tile.addView(txt(Alarms.time(this@MainActivity,s).toString(),14f,Palette.ink,true))
            tile.setOnClickListener{val t=Alarms.time(this@MainActivity,s);TimePickerDialog(this@MainActivity,{_,h,m->Alarms.prefs(this@MainActivity).edit().putString("time$s","%02d:%02d".format(h,m)).apply();Alarms.schedule(this@MainActivity);render()},t.hour,t.minute,false).show()}
            times.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(if(s<2)8 else 0)})
        }
        root.addView(times)
        val gapRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(Palette.white,14f,Palette.line)}
        val gapText=LinearLayout(this).apply{orientation=1}
        gapText.addView(txt("Medicine-to-medicine gap",13f,Palette.ink,true))
        gapText.addView(txt(if(Alarms.gapEnabled(this)) "Next medicine waits after you tap Taken" else "OFF • Next medicine is reminded immediately after Taken",11f,Palette.muted))
        gapRow.addView(gapText,LinearLayout.LayoutParams(0,-2,1f))
        val gapSwitch=Switch(this).apply {
            text=""; isChecked=Alarms.gapEnabled(this@MainActivity)
            contentDescription="Enable medicine-to-medicine gap"
            setOnCheckedChangeListener { _, enabled ->
                Alarms.prefs(this@MainActivity).edit().putBoolean("gap_enabled",enabled)
                    .remove("nextAt_0").remove("nextAt_1").remove("nextAt_2")
                    .remove("nextId_0").remove("nextId_1").remove("nextId_2").apply()
                Alarms.schedule(this@MainActivity);render()
            }
        }
        gapRow.addView(gapSwitch)
        if(Alarms.gapEnabled(this)) gapRow.addView(action("${Alarms.gap(this)} min"){
            val picker=NumberPicker(this).apply{minValue=1;maxValue=120;value=Alarms.gap(this@MainActivity).coerceIn(1,120);wrapSelectorWheel=false}
            AlertDialog.Builder(this).setTitle("Gap between medicines").setMessage("Choose how long to wait after tapping Taken.").setView(picker)
                .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->Alarms.prefs(this).edit().putInt("gap",picker.value).remove("nextAt_0").remove("nextAt_1").remove("nextAt_2").remove("nextId_0").remove("nextId_1").remove("nextId_2").apply();Alarms.schedule(this);render()}.show()
        },LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(8)})
        root.addView(gapRow,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
        val titleRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
        titleRow.addView(txt("Your medicines",20f,Palette.ink,true),LinearLayout.LayoutParams(0,-2,1f))
        titleRow.addView(action("+ Add medicine",true){addDialog()})
        root.addView(titleRow,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(24);bottomMargin=dp(4)})
        if(medicines.isEmpty()){
            val empty=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(22),dp(28),dp(22),dp(28));background=shape(Palette.white,20f,Palette.line)}
            empty.addView(txt("＋",32f,Palette.green,true));empty.addView(txt("Start with your first medicine",16f,Palette.ink,true).apply{setPadding(0,dp(8),0,dp(5))})
            empty.addView(txt("Add its name, timing and how it should be taken.",13f,Palette.muted).apply{gravity=Gravity.CENTER})
            root.addView(empty,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        }
        val isComplete:(Medicine)->Boolean={m-> val active=(0..2).filter{s->when(s){0->m.morning;1->m.afternoon;else->m.evening}};active.isNotEmpty() && active.all{s->db.isDone(m.id,s)}}
        val pendingMedicines=medicines.filterNot(isComplete)
        val completedMedicines=medicines.filter(isComplete)
        root.addView(section("To take"))
        pendingMedicines.forEachIndexed{medicineNumber,m->
            val card=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(15),dp(16),dp(12));background=shape(Palette.white,20f,Palette.line)}
            val top=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
            top.addView(TextView(this).apply{
                text="${medicineNumber+1}."
                textSize=17f
                typeface=android.graphics.Typeface.DEFAULT_BOLD
                gravity=Gravity.CENTER
                setTextColor(Palette.muted)
                setPadding(0,0,dp(10),0)
            },LinearLayout.LayoutParams(dp(28),-2))
            val identity=LinearLayout(this).apply{orientation=1}
            identity.addView(txt(m.name,17f,Palette.ink,true))
            val method=when(m.method){"DIRECT"->"Directly on tongue";"WATER"->"Mix with water";else->m.instruction.ifBlank{"Custom instructions"}}
            identity.addView(txt(method,12f,Palette.muted).apply{setPadding(0,dp(3),0,0)})
            if(!m.imageUri.isNullOrBlank()) top.addView(ImageView(this).apply{setImageURI(android.net.Uri.parse(m.imageUri));scaleType=ImageView.ScaleType.CENTER_CROP},LinearLayout.LayoutParams(dp(52),dp(52)).apply{marginEnd=dp(10)})
            top.addView(identity,LinearLayout.LayoutParams(0,-2,1f))
            top.addView(TextView(this).apply{text="⋮";textSize=24f;gravity=Gravity.CENTER;setTextColor(Palette.muted);setPadding(dp(8),0,dp(8),0);setOnClickListener{
                AlertDialog.Builder(this@MainActivity).setTitle(m.name).setItems(arrayOf("Edit medicine","Remove medicine")){_,choice->if(choice==0)addDialog(m) else AlertDialog.Builder(this@MainActivity).setMessage("Remove ${m.name} and its reminder history?").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->Alarms.cancelMedicine(this@MainActivity,m.id);db.remove(m.id);Alarms.schedule(this@MainActivity);render()}.show()}.show()
            }})
            card.addView(top)
            if(m.instruction.isNotBlank() && m.method!="CUSTOM")card.addView(txt(m.instruction,12f,Palette.muted).apply{setPadding(0,dp(8),0,0)})
            listOf("Morning","Afternoon","Evening").forEachIndexed{s,n->
                val enabled=when(s){0->m.morning;1->m.afternoon;else->m.evening}
                if(enabled){
                    val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(11),0,0)}
                    val slot=TextView(this).apply{text=n;textSize=12f;typeface=Typeface.DEFAULT_BOLD;setTextColor(when(s){2->0xFF6E6599.toInt();1->Palette.amberInk;else->Palette.green});background=shape(when(s){2->0xFFF0EDFA.toInt();1->Palette.amber;else->Palette.mint},10f);setPadding(dp(10),dp(6),dp(10),dp(6))}
                    row.addView(slot)
                    val firstInSlot=medicines.filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} }.firstOrNull()?.id==m.id
                    val scheduleLabel=if(firstInSlot) Alarms.time(this@MainActivity,s).toString() else if(Alarms.gapEnabled(this@MainActivity)) "${Alarms.gap(this@MainActivity)} min after previous is taken" else "Immediately after previous is taken"
                    row.addView(txt(scheduleLabel,if(firstInSlot)14f else 11f,Palette.ink,firstInSlot).apply{setPadding(dp(10),0,0,0)},LinearLayout.LayoutParams(0,-2,1f))
                    val nextForSlot=medicines.filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} }.firstOrNull { !db.isDone(it.id,s) }
                    if(db.taken(m.id,s)) row.addView(txt("✓ Taken",12f,Palette.green,true))
                    else if(db.missed(m.id,s)) row.addView(txt("! Missed",12f,Palette.amberInk,true))
                    else if(nextForSlot?.id==m.id) {
                        val buttons=LinearLayout(this@MainActivity).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                        buttons.addView(action("Taken",true){Alarms.afterTaken(this@MainActivity,m.id,s);stopService(Intent(this@MainActivity,AlarmSoundService::class.java));(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((m.id*10+s).toInt());render()})
                        buttons.addView(action("Missed"){AlertDialog.Builder(this@MainActivity).setMessage("Record this dose as missed? Follow your healthcare professional's advice about what to do next.").setNegativeButton("Cancel",null).setPositiveButton("Mark missed"){_,_->Alarms.afterMissed(this@MainActivity,m.id,s);stopService(Intent(this@MainActivity,AlarmSoundService::class.java));(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((m.id*10+s).toInt());render()}.show()},LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(6)})
                        row.addView(buttons)
                    } else row.addView(txt("Waiting",11f,Palette.muted,true))
                    card.addView(row)
                }
            }
            root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        }
        if(completedMedicines.isNotEmpty()){
            root.addView(section("Completed"))
            completedMedicines.forEach { m ->
                val doneCard=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(Palette.white,16f,Palette.line)}
                val label=LinearLayout(this).apply{orientation=1}
                label.addView(txt(m.name,15f,Palette.ink,true));label.addView(txt("All scheduled doses recorded today",11f,Palette.green))
                doneCard.addView(label,LinearLayout.LayoutParams(0,-2,1f))
                doneCard.addView(action("Undo"){AlertDialog.Builder(this).setMessage("Mark today's doses for "+m.name+" as not taken?").setNegativeButton("Cancel",null).setPositiveButton("Undo"){_,_->(0..2).forEach{s->db.unmark(m.id,s)};Alarms.schedule(this);render()}.show()})
                doneCard.addView(action("Edit"){addDialog(m)})
                root.addView(doneCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
            }
        }
        root.addView(action("View dose history"){showHistory()},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(18)})
        val backupRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
        backupRow.addView(action("Back up medicines"){backupPicker()},LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(6)})
        backupRow.addView(action("Restore backup"){restorePicker()},LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(6)})
        root.addView(backupRow,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(20)})
        root.addView(action("Check for app updates"){checkForUpdates()},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        val privacy=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(14),dp(14),dp(14));background=shape(Palette.mint,16f)}
        privacy.addView(txt("✓",18f,Palette.green,true).apply{setPadding(0,0,dp(10),0)})
        privacy.addView(txt("Private by design  •  Your schedule stays on this device.",12f,Palette.ink))
        root.addView(privacy,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(22)})
        MedTimeWidget.updateAll(this)
        root.addView(txt("MedTime helps you follow the schedule you enter. Always follow the instructions given by your healthcare professional.",11f,Palette.muted).apply{setPadding(dp(3),dp(12),dp(3),0)})
    }

    private var updateDownloadId:Long=-1L
    private var updateReceiver:BroadcastReceiver?=null

    private fun checkForUpdates(){
        Toast.makeText(this,"Checking for updates…",Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val connection=(URL("https://api.github.com/repos/NIR-8/pickup/releases/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout=12000;readTimeout=12000
                    setRequestProperty("Accept","application/vnd.github+json")
                    setRequestProperty("User-Agent","MedTime-Android")
                }
                val body=connection.inputStream.bufferedReader().use{it.readText()}
                connection.disconnect()
                val release=JSONObject(body)
                val tag=release.optString("tag_name")
                val assets=release.optJSONArray("assets") ?: JSONArray()
                var apkUrl:String?=null
                for(i in 0 until assets.length()){
                    val asset=assets.getJSONObject(i)
                    if(asset.optString("name").endsWith(".apk",true)){
                        apkUrl=asset.optString("browser_download_url");break
                    }
                }
                val current=packageManager.getPackageInfo(packageName,0).versionName ?: "0"
                runOnUiThread {
                    if(tag.isBlank() || apkUrl.isNullOrBlank()){
                        AlertDialog.Builder(this).setMessage("No published MedTime APK is available yet.").setPositiveButton("OK",null).show()
                    } else if(tag.removePrefix("v")==current){
                        AlertDialog.Builder(this).setTitle("MedTime is up to date").setMessage("Installed version: $current").setPositiveButton("OK",null).show()
                    } else {
                        AlertDialog.Builder(this).setTitle("Update available: $tag")
                            .setMessage("Installed version: $current\nDownload and install the latest MedTime update?")
                            .setNegativeButton("Later",null)
                            .setPositiveButton("Download"){_,_->downloadUpdate(apkUrl!!,tag)}
                            .show()
                    }
                }
            } catch(e:Exception) {
                runOnUiThread { AlertDialog.Builder(this).setMessage("Could not check for updates. Check your internet connection and try again.").setPositiveButton("OK",null).show() }
            }
        }.start()
    }

    private fun downloadUpdate(url:String,tag:String){
        try{
            val manager=getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val request=DownloadManager.Request(Uri.parse(url))
                .setTitle("MedTime $tag")
                .setDescription("Downloading app update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this,Environment.DIRECTORY_DOWNLOADS,"MedTime-$tag.apk")
            updateDownloadId=manager.enqueue(request)
            updateReceiver?.let{try{unregisterReceiver(it)}catch(_:Exception){}}
            updateReceiver=object:BroadcastReceiver(){
                override fun onReceive(context:Context,intent:Intent){
                    if(intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1L)!=updateDownloadId)return
                    try{
                        val uri=manager.getUriForDownloadedFile(updateDownloadId)
                        if(uri==null)throw IllegalStateException("Download failed")
                        if(Build.VERSION.SDK_INT>=26 && !packageManager.canRequestPackageInstalls()){
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Allow MedTime updates")
                                .setMessage("Allow this app to install updates. Android will ask you to confirm the installation.")
                                .setNegativeButton("Cancel",null)
                                .setPositiveButton("Open settings"){_,_->startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName")))}
                                .show()
                            return
                        }
                        val install=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(install)
                    }catch(e:Exception){
                        Toast.makeText(this@MainActivity,"Could not open installer. Please try downloading the update again.",Toast.LENGTH_LONG).show()
                    }
                }
            }
            if(Build.VERSION.SDK_INT>=33)registerReceiver(updateReceiver,IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") registerReceiver(updateReceiver,IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
            Toast.makeText(this,"Update downloading. Android will prompt you to install it.",Toast.LENGTH_LONG).show()
        }catch(e:Exception){
            Toast.makeText(this,"Could not start update download: ${e.message}",Toast.LENGTH_LONG).show()
        }
    }

    private fun showHistory() {
        val entries=db.history()
        AlertDialog.Builder(this)
            .setTitle("Dose history")
            .setMessage(if(entries.isEmpty()) "No dose history has been recorded yet." else entries.joinToString("\n"))
            .setPositiveButton("Close",null)
            .show()
    }
    private var selectedImageUri:String?=null
    private var medicineImagePreview:ImageView?=null
    private var photoToolsContainer:LinearLayout?=null
    private fun refreshPhotoTools(){photoToolsContainer?.visibility=if(selectedImageUri.isNullOrBlank()) View.GONE else View.VISIBLE}
    private fun addDialog(existing:Medicine?=null){
        selectedImageUri=existing?.imageUri
        val box=LinearLayout(this).apply{orientation=1;setPadding(dp(18),0,dp(18),0)}
        val name=EditText(this).apply{hint="Medicine name";setText(existing?.name.orEmpty())}
        val note=EditText(this).apply{hint="Dose and instructions (optional)";setText(existing?.instruction.orEmpty())}
        val imagePreview=ImageView(this).apply{layoutParams=LinearLayout.LayoutParams(dp(76),dp(76));scaleType=ImageView.ScaleType.CENTER_CROP;if(!selectedImageUri.isNullOrBlank())setImageURI(android.net.Uri.parse(selectedImageUri))}
        medicineImagePreview=imagePreview
        val choosePhoto=action("Choose medicine photo"){val pick=Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="image/*";addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)};startActivityForResult(pick,41)}
        val photoTools=LinearLayout(this).apply{orientation=1;visibility=if(selectedImageUri.isNullOrBlank()) View.GONE else View.VISIBLE}
        photoToolsContainer=photoTools
        photoTools.addView(action("Remove photo"){selectedImageUri=null;imagePreview.setImageDrawable(null);refreshPhotoTools();Toast.makeText(this,"Photo removed from this medicine.",Toast.LENGTH_SHORT).show()})
        box.addView(txt("Add a clear photo of the medicine. The original image is kept without editing.",11f,Palette.muted))
        val method=RadioGroup(this).apply{orientation=1}
        val direct=RadioButton(this).apply{text="Take directly on tongue";id=1}
        val water=RadioButton(this).apply{text="Mix with water";id=2}
        val custom=RadioButton(this).apply{text="Custom instructions";id=3}
        method.addView(direct);method.addView(water);method.addView(custom);method.check(when(existing?.method){"WATER"->2;"CUSTOM"->3;else->1})
        val a=CheckBox(this).apply{text="Morning";isChecked=existing?.morning?:true};val b=CheckBox(this).apply{text="Afternoon";isChecked=existing?.afternoon?:true};val c=CheckBox(this).apply{text="Evening";isChecked=existing?.evening?:true}
        box.addView(name);box.addView(imagePreview);box.addView(choosePhoto);box.addView(photoTools);box.addView(method);box.addView(note);box.addView(txt("REMIND ME",11f,Palette.muted,true));box.addView(a);box.addView(b);box.addView(c)
        val d=AlertDialog.Builder(this).setTitle(if(existing==null)"Add medicine" else "Edit medicine").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
        d.setOnShowListener{d.getButton(-1).setOnClickListener{
            if(name.text.toString().isBlank()){name.error="Enter a name";return@setOnClickListener}
            if(!a.isChecked&&!b.isChecked&&!c.isChecked){Toast.makeText(this,"Choose at least one time",Toast.LENGTH_SHORT).show();return@setOnClickListener}
            val methodValue=when(method.checkedRadioButtonId){2->"WATER";3->"CUSTOM";else->"DIRECT"}
            if(existing==null) db.add(name.text.toString().trim(),note.text.toString().trim(),methodValue,a.isChecked,b.isChecked,c.isChecked,selectedImageUri)
            else db.update(existing.id,name.text.toString().trim(),note.text.toString().trim(),methodValue,a.isChecked,b.isChecked,c.isChecked,selectedImageUri)
            d.dismiss();medicineImagePreview=null;photoToolsContainer=null;Alarms.schedule(this);render()
        }}
        d.show()
    }
    private fun saveSelectedPhoto(uri:android.net.Uri) {
        try {
            selectedImageUri=copyImageToPrivate(uri)
            medicineImagePreview?.setImageURI(android.net.Uri.parse(selectedImageUri))
            refreshPhotoTools()
            Toast.makeText(this,"Medicine photo added.",Toast.LENGTH_SHORT).show()
        } catch(e:Exception) {
            Toast.makeText(this,"Could not save photo: ${e.message}",Toast.LENGTH_LONG).show()
        }
    }
    private fun copyImageToPrivate(uri:android.net.Uri):String {
        val dir=File(filesDir,"medicine_photos").apply{mkdirs()}
        val file=File(dir,"medicine_original_${System.currentTimeMillis()}.img")
        contentResolver.openInputStream(uri)?.use{input->file.outputStream().use{input.copyTo(it)}}
            ?:throw IllegalArgumentException("Photo could not be read")
        return android.net.Uri.fromFile(file).toString()
    }
    private fun backupPicker(){startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/json";putExtra(Intent.EXTRA_TITLE,"MedTime-backup.json")},42)}
    private fun restorePicker(){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/json";addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)},43)}
    private fun writeBackup(uri:android.net.Uri){
        val data=JSONObject()
        val meds=JSONArray()
        db.all().forEach { m ->
            val item=JSONObject().put("name",m.name).put("instruction",m.instruction).put("method",m.method)
                .put("morning",m.morning).put("afternoon",m.afternoon).put("evening",m.evening)
            if(!m.imageUri.isNullOrBlank()) try {
                val imageUri=android.net.Uri.parse(m.imageUri)
                val bytes=if(imageUri.scheme=="file") File(imageUri.path!!).readBytes() else contentResolver.openInputStream(imageUri)!!.use{it.readBytes()}
                item.put("image",Base64.encodeToString(bytes,Base64.NO_WRAP))
            } catch(_:Exception){}
            item.put("morningTaken",db.taken(m.id,0)).put("afternoonTaken",db.taken(m.id,1)).put("eveningTaken",db.taken(m.id,2))
                .put("morningMissed",db.missed(m.id,0)).put("afternoonMissed",db.missed(m.id,1)).put("eveningMissed",db.missed(m.id,2))
            meds.put(item)
        }
        data.put("format","MedTimeBackup").put("version",1).put("medicines",meds)
        val prefs=Alarms.prefs(this)
        data.put("morningTime",prefs.getString("time0","08:00")).put("afternoonTime",prefs.getString("time1","13:00"))
            .put("eveningTime",prefs.getString("time2","19:00")).put("gap",Alarms.gap(this)).put("gapEnabled",Alarms.gapEnabled(this))
        contentResolver.openOutputStream(uri)?.use{it.write(data.toString(2).toByteArray(Charsets.UTF_8))}
            ?: throw IllegalStateException("Could not write backup")
        Toast.makeText(this,"Backup saved. Keep this file somewhere safe.",Toast.LENGTH_LONG).show()
    }
    private fun restoreBackup(uri:android.net.Uri){
        val data=contentResolver.openInputStream(uri)?.bufferedReader()?.use{JSONObject(it.readText())}
            ?: throw IllegalArgumentException("Backup could not be opened")
        require(data.optString("format")=="MedTimeBackup"){"This is not a MedTime backup"}
        val medicines=data.getJSONArray("medicines")
        db.clearAll()
        for(i in 0 until medicines.length()){
            val item=medicines.getJSONObject(i)
            var image:String?=null
            val encoded=item.optString("image","")
            if(encoded.isNotBlank()){
                val dir=File(filesDir,"medicine_photos").apply{mkdirs()}
                val file=File(dir,"restored_${System.currentTimeMillis()}_${i}.png")
                file.writeBytes(Base64.decode(encoded,Base64.DEFAULT))
                image=android.net.Uri.fromFile(file).toString()
            }
            val restoredId=db.add(item.getString("name"),item.optString("instruction",""),item.optString("method","DIRECT"),
                item.optBoolean("morning"),item.optBoolean("afternoon"),item.optBoolean("evening"),image)
            if(restoredId!=null){
                if(item.optBoolean("morningTaken"))db.mark(restoredId,0)
                if(item.optBoolean("afternoonTaken"))db.mark(restoredId,1)
                if(item.optBoolean("eveningTaken"))db.mark(restoredId,2)
                if(item.optBoolean("morningMissed"))db.markMissed(restoredId,0)
                if(item.optBoolean("afternoonMissed"))db.markMissed(restoredId,1)
                if(item.optBoolean("eveningMissed"))db.markMissed(restoredId,2)
            }
        }
        val prefs=Alarms.prefs(this).edit().putString("time0",data.optString("morningTime","08:00"))
            .putString("time1",data.optString("afternoonTime","13:00")).putString("time2",data.optString("eveningTime","19:00"))
            .putInt("gap",data.optInt("gap",10)).putBoolean("gap_enabled",data.optBoolean("gapEnabled",true))
        prefs.apply()
        Alarms.schedule(this);render()
        Toast.makeText(this,"Medicines and photos restored.",Toast.LENGTH_LONG).show()
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK)return
        val uri=data?.data?:return
        when(requestCode){
            41->{try{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}catch(_:Exception){};saveSelectedPhoto(uri)}
            42->try{writeBackup(uri)}catch(e:Exception){Toast.makeText(this,"Backup failed: ${e.message}",Toast.LENGTH_LONG).show()}
            43->AlertDialog.Builder(this).setTitle("Restore MedTime backup?")
                .setMessage("This replaces the medicines currently in this app with the medicines in the selected backup.")
                .setNegativeButton("Cancel",null).setPositiveButton("Restore"){_,_->try{restoreBackup(uri)}catch(e:Exception){Toast.makeText(this,"Restore failed: ${e.message}",Toast.LENGTH_LONG).show()}}.show()
        }
    }
    override fun onDestroy(){medicineImagePreview=null;db.close();super.onDestroy()}
}
