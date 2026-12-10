package com.nir8.medtime

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import java.time.*

data class Medicine(val id: Long, val name: String, val instruction: String, val method: String,
                    val morning: Boolean, val afternoon: Boolean, val evening: Boolean)

class Store(c: Context) : SQLiteOpenHelper(c, "medtime.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE medicine(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT,instruction TEXT,method TEXT,morning INTEGER,afternoon INTEGER,evening INTEGER)")
        db.execSQL("CREATE TABLE taken(medicine_id INTEGER,slot INTEGER,day TEXT,PRIMARY KEY(medicine_id,slot,day))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}
    fun all(): List<Medicine> = readableDatabase.rawQuery("SELECT * FROM medicine ORDER BY id", null).use { c ->
        buildList { while(c.moveToNext()) add(Medicine(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4)==1,c.getInt(5)==1,c.getInt(6)==1)) }
    }
    fun add(n:String,i:String,m:String,a:Boolean,b:Boolean,d:Boolean) {
        writableDatabase.execSQL("INSERT INTO medicine(name,instruction,method,morning,afternoon,evening) VALUES(?,?,?,?,?,?)",
            arrayOf(n,i,m,if(a)1 else 0,if(b)1 else 0,if(d)1 else 0))
    }
    fun taken(id:Long,s:Int):Boolean = readableDatabase.rawQuery("SELECT 1 FROM taken WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString())).use{it.moveToFirst()}
    fun mark(id:Long,s:Int) { writableDatabase.execSQL("INSERT OR REPLACE INTO taken VALUES(?,?,?)",arrayOf(id,s,LocalDate.now().toString())) }
    fun remove(id:Long) { writableDatabase.delete("medicine","id=?",arrayOf("$id")); writableDatabase.delete("taken","medicine_id=?",arrayOf("$id")) }
}

object Alarms {
    private val defaults = listOf("08:00","13:00","19:00")
    fun prefs(c:Context)=c.getSharedPreferences("schedule",0)
    fun time(c:Context,s:Int)=LocalTime.parse(prefs(c).getString("time$s",defaults[s])!!)
    fun gap(c:Context)=prefs(c).getInt("gap",15)
    fun doseTime(c:Context,m:Medicine,s:Int):LocalTime {
        val group=Store(c).use { db -> db.all().filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} } }
        val index=group.indexOfFirst{it.id==m.id}.coerceAtLeast(0)
        return time(c,s).plusMinutes((index*gap(c)).toLong())
    }
    fun schedule(c:Context) {
        val db=Store(c)
        db.all().forEach { m -> for(s in 0..2) {
            val enabled=when(s){0->m.morning;1->m.afternoon;else->m.evening}
            if(enabled) scheduleOne(c,m,s)
        }}
        db.close()
    }
    fun scheduleOne(c:Context,m:Medicine,s:Int) {
        var dt=LocalDateTime.of(LocalDate.now(),doseTime(c,m,s))
        if(!dt.isAfter(LocalDateTime.now())) dt=dt.plusDays(1)
        val i=Intent(c,ReminderReceiver::class.java).putExtra("id",m.id).putExtra("name",m.name).putExtra("instruction",m.instruction).putExtra("slot",s)
        val pi=PendingIntent.getBroadcast(c,(m.id*10+s).toInt(),i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val ms=dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if(Build.VERSION.SDK_INT>=31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,ms,pi)
        else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,ms,pi)
    }
}

class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val id=i.getLongExtra("id",-1); val slot=i.getIntExtra("slot",0)
        val name=i.getStringExtra("name") ?: "Medicine"
        val instruction=i.getStringExtra("instruction") ?: ""
        val db=Store(c)
        db.all().firstOrNull { it.id==id }?.let { Alarms.scheduleOne(c,it,slot) }
        db.close()
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) nm.createNotificationChannel(NotificationChannel("medtime","Medicine reminders",NotificationManager.IMPORTANCE_HIGH))
        val open=PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val mark=PendingIntent.getBroadcast(c,(id*10+slot).toInt(),Intent(c,TakenReceiver::class.java).putExtra("id",id).putExtra("slot",slot),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,"medtime") else Notification.Builder(c)
        nm.notify((id*10+slot).toInt(),b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("$name • ${listOf("Morning","Afternoon","Evening")[slot]}")
            .setContentText(instruction.ifBlank{"Time for your medicine"}).setContentIntent(open).setAutoCancel(true)
            .addAction(android.R.drawable.checkbox_on_background,"Taken",mark).build())
    }
}
class TakenReceiver:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ Store(c).use{it.mark(i.getLongExtra("id",-1),i.getIntExtra("slot",0))}; (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((i.getLongExtra("id",-1)*10+i.getIntExtra("slot",0)).toInt()) } }
class BootReceiver:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ Alarms.schedule(c) } }

class MainActivity:Activity() {
    private lateinit var db:Store
    private lateinit var root:LinearLayout
    private fun dp(n:Int)= (n*resources.displayMetrics.density).toInt()
    private fun label(t:String,size:Float=15f)=TextView(this).apply{ text=t;textSize=size;setTextColor(0xFF203040.toInt()) }
    override fun onCreate(b:Bundle?){super.onCreate(b);db=Store(this);if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),8);render();Alarms.schedule(this)}
    private fun render(){
        val scroll=ScrollView(this);root=LinearLayout(this).apply{orientation=1;setPadding(dp(18),dp(25),dp(18),dp(25));setBackgroundColor(0xFFF4F7FA.toInt())};scroll.addView(root);setContentView(scroll)
        root.addView(label("MedTime",30f));root.addView(label("Medicine reminders • Offline and private",14f))
        root.addView(label("DAILY REMINDER TIMES",12f).apply{setPadding(0,dp(20),0,dp(6))})
        val row=LinearLayout(this).apply{orientation=0}
        listOf("Morning","Afternoon","Evening").forEachIndexed{s,n->row.addView(Button(this).apply{text="$n\n"+Alarms.time(this@MainActivity,s).toString();setOnClickListener{val t=Alarms.time(this@MainActivity,s);TimePickerDialog(this@MainActivity,{_,h,m->Alarms.prefs(this@MainActivity).edit().putString("time$s","%02d:%02d".format(h,m)).apply();Alarms.schedule(this@MainActivity);render()},t.hour,t.minute,false).show()}},LinearLayout.LayoutParams(0,dp(64),1f))}
        root.addView(row)
        root.addView(Button(this).apply{text="Gap between medicines: ${Alarms.gap(this@MainActivity)} min";setOnClickListener{val opts=(10..15).map{"$it minutes"}.toTypedArray();AlertDialog.Builder(this@MainActivity).setTitle("Choose gap").setItems(opts){_,n->Alarms.prefs(this@MainActivity).edit().putInt("gap",n+10).apply();Alarms.schedule(this@MainActivity);render()}.show()}})
        root.addView(Button(this).apply{text="+ Add medicine";setOnClickListener{addDialog()}})
        root.addView(label("TODAY'S MEDICINES",12f).apply{setPadding(0,dp(20),0,dp(8))})
        val list=db.all()
        if(list.isEmpty())root.addView(label("No medicines yet. Tap Add medicine to begin."))
        list.forEach{m->
            val card=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(12),dp(14),dp(8));setBackgroundColor(-1);elevation=dp(2).toFloat()}
            card.addView(label(m.name,19f));card.addView(label(when(m.method){"DIRECT"->"Directly on tongue";"WATER"->"Mix with water";else->m.instruction.ifBlank{"Custom instructions"}},13f))
            listOf(m.morning,m.afternoon,m.evening).forEachIndexed{s,on->if(on){
                val line=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
                line.addView(label("${listOf("Morning","Afternoon","Evening")[s]} • ${Alarms.doseTime(this@MainActivity,m,s)}"),LinearLayout.LayoutParams(0,dp(42),1f))
                if(db.taken(m.id,s))line.addView(label("Taken ✓")) else line.addView(Button(this).apply{text="Taken";setOnClickListener{db.mark(m.id,s);render()}})
                card.addView(line)
            }}
            card.addView(Button(this).apply{text="Remove";setOnClickListener{AlertDialog.Builder(this@MainActivity).setMessage("Remove ${m.name}?").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->db.remove(m.id);Alarms.schedule(this@MainActivity);render()}.show()}})
            root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        }
        root.addView(label("Your schedules stay on this device. No internet or account required.",12f).apply{setPadding(0,dp(24),0,0)})
    }
    private fun addDialog(){
        val box=LinearLayout(this).apply{orientation=1;setPadding(dp(18),0,dp(18),0)}
        val name=EditText(this).apply{hint="Medicine name"}
        val note=EditText(this).apply{hint="Extra instructions (optional)"}
        val method=RadioGroup(this).apply{orientation=1}
        val direct=RadioButton(this).apply{text="Take directly on tongue";id=1}
        val water=RadioButton(this).apply{text="Mix with water";id=2}
        val custom=RadioButton(this).apply{text="Custom instructions";id=3}
        method.addView(direct);method.addView(water);method.addView(custom);method.check(1)
        val a=CheckBox(this).apply{text="Morning";isChecked=true};val b=CheckBox(this).apply{text="Afternoon";isChecked=true};val c=CheckBox(this).apply{text="Evening";isChecked=true}
        box.addView(name);box.addView(method);box.addView(note);box.addView(label("REMIND ME",12f));box.addView(a);box.addView(b);box.addView(c)
        val d=AlertDialog.Builder(this).setTitle("Add medicine").setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
        d.setOnShowListener{d.getButton(-1).setOnClickListener{
            if(name.text.toString().isBlank()){name.error="Enter a name";return@setOnClickListener}
            if(!a.isChecked&&!b.isChecked&&!c.isChecked){Toast.makeText(this,"Choose at least one time",Toast.LENGTH_SHORT).show();return@setOnClickListener}
            db.add(name.text.toString().trim(),note.text.toString().trim(),when(method.checkedRadioButtonId){2->"WATER";3->"CUSTOM";else->"DIRECT"},a.isChecked,b.isChecked,c.isChecked)
            d.dismiss();Alarms.schedule(this);render()
        }}
        d.show()
    }
    override fun onDestroy(){db.close();super.onDestroy()}
}
