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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.provider.MediaStore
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
import java.io.ByteArrayOutputStream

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
data class Medicine(val id: Long, val name: String, val instruction: String, val method: String, val morning: Boolean, val afternoon: Boolean, val evening: Boolean, val imageUri:String?, val category:String, val mealTiming:String)
data class DoseRecord(val medicineId:Long, val name:String, val instruction:String, val method:String, val slot:Int, val day:String, val eventAt:Long, val status:String)
data class HistoryRecord(val medicineId:Long, val name:String, val slot:Int, val day:String, val eventAt:Long, val status:String)
class Store(c: Context) : SQLiteOpenHelper(c, "medtime.db", null, 9) {
    private val appContext=c.applicationContext
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE medicine(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT,instruction TEXT,method TEXT,morning INTEGER,afternoon INTEGER,evening INTEGER,image_uri TEXT,category TEXT NOT NULL DEFAULT 'AYURVEDIC',sync_id TEXT NOT NULL,updated_at INTEGER NOT NULL DEFAULT 0,deleted INTEGER NOT NULL DEFAULT 0,meal_timing TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE taken(medicine_id INTEGER,slot INTEGER,day TEXT,taken_at INTEGER NOT NULL DEFAULT 0,pinned INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(medicine_id,slot,day))")
        db.execSQL("CREATE TABLE missed(medicine_id INTEGER,slot INTEGER,day TEXT,marked_at INTEGER,pinned INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(medicine_id,slot,day))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if(old<2) db.execSQL("ALTER TABLE medicine ADD COLUMN image_uri TEXT")
        if(old<3) db.execSQL("ALTER TABLE taken ADD COLUMN taken_at INTEGER NOT NULL DEFAULT 0")
        if(old<4) db.execSQL("CREATE TABLE missed(medicine_id INTEGER,slot INTEGER,day TEXT,marked_at INTEGER,PRIMARY KEY(medicine_id,slot,day))")
        if(old<5) db.execSQL("ALTER TABLE medicine ADD COLUMN category TEXT NOT NULL DEFAULT 'AYURVEDIC'")
        if(old<6) {
            db.execSQL("ALTER TABLE taken ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE missed ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        }
        if(old<7) {
            db.execSQL("ALTER TABLE medicine ADD COLUMN sync_id TEXT")
            db.execSQL("UPDATE medicine SET sync_id=lower(hex(randomblob(16))) WHERE sync_id IS NULL OR sync_id=''")
        }
        if(old<8) {
            db.execSQL("ALTER TABLE medicine ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE medicine ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE medicine SET updated_at=CAST(strftime('%s','now') AS INTEGER)*1000 WHERE updated_at=0")
        }
        if(old<9) db.execSQL("ALTER TABLE medicine ADD COLUMN meal_timing TEXT NOT NULL DEFAULT ''")
    }
    init { trimHistory() }
    fun all(): List<Medicine> = readableDatabase.rawQuery("SELECT * FROM medicine WHERE deleted=0 ORDER BY name COLLATE NOCASE, id", null).use { c ->
        buildList { while(c.moveToNext()) add(Medicine(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4)==1,c.getInt(5)==1,c.getInt(6)==1,c.getString(7),if(c.getColumnCount()>8)c.getString(8) ?: "AYURVEDIC" else "AYURVEDIC",c.getString(c.getColumnIndexOrThrow("meal_timing")) ?: "")) }
    }
    fun add(n:String,i:String,m:String,a:Boolean,b:Boolean,d:Boolean,image:String?,category:String="AYURVEDIC",mealTiming:String="",syncId:String?=null):Long {
        val values=android.content.ContentValues().apply {
            put("name",n); put("instruction",i); put("method",m)
            put("morning",if(a)1 else 0); put("afternoon",if(b)1 else 0); put("evening",if(d)1 else 0)
            put("image_uri",image); put("category",if(category=="PHARMACY") "PHARMACY" else "AYURVEDIC"); put("meal_timing",if(mealTiming in listOf("BEFORE_FOOD","AFTER_FOOD")) mealTiming else "")
            put("sync_id",syncId?.takeIf{it.isNotBlank()} ?: java.util.UUID.randomUUID().toString()); put("updated_at",System.currentTimeMillis()); put("deleted",0)
        }
        return writableDatabase.insert("medicine",null,values)
    }
    fun update(id:Long,n:String,i:String,m:String,a:Boolean,b:Boolean,d:Boolean,image:String?,category:String="AYURVEDIC",mealTiming:String="") {
        writableDatabase.execSQL("UPDATE medicine SET name=?,instruction=?,method=?,morning=?,afternoon=?,evening=?,image_uri=?,category=?,meal_timing=?,updated_at=?,deleted=0 WHERE id=?", arrayOf(n,i,m,if(a)1 else 0,if(b)1 else 0,if(d)1 else 0,image,if(category=="PHARMACY") "PHARMACY" else "AYURVEDIC",if(mealTiming in listOf("BEFORE_FOOD","AFTER_FOOD")) mealTiming else "",System.currentTimeMillis(),id))
    }
    fun taken(id:Long,s:Int):Boolean = readableDatabase.rawQuery("SELECT 1 FROM taken WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString())).use{it.moveToFirst()}
    fun missed(id:Long,s:Int):Boolean = readableDatabase.rawQuery("SELECT 1 FROM missed WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString())).use{it.moveToFirst()}
    fun isDone(id:Long,s:Int)=taken(id,s)||missed(id,s)
    fun latestEventAt(slot:Int):Long = readableDatabase.rawQuery(
        "SELECT t.taken_at FROM taken t JOIN medicine m ON m.id=t.medicine_id " +
        "WHERE t.slot=? AND t.day=? AND m.category!='PHARMACY' " +
        "ORDER BY t.taken_at DESC LIMIT 1",
        arrayOf("$slot",LocalDate.now().toString())
    ).use { cursor -> if(cursor.moveToFirst()) cursor.getLong(0) else 0L }
    fun markMissed(id:Long,s:Int) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO missed(medicine_id,slot,day,marked_at) VALUES(?,?,?,?)",arrayOf(id,s,LocalDate.now().toString(),System.currentTimeMillis()))
        trimHistory()
    }
    fun mark(id:Long,s:Int) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO taken(medicine_id,slot,day,taken_at) VALUES(?,?,?,?)",
            arrayOf(id,s,LocalDate.now().toString(),System.currentTimeMillis()))
        trimHistory()
    }
    fun markLateTaken(id:Long,s:Int) {
        val db=writableDatabase
        val day=LocalDate.now().toString()
        db.beginTransaction()
        try {
            db.delete("missed","medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",day))
            db.execSQL("INSERT OR IGNORE INTO taken(medicine_id,slot,day,taken_at) VALUES(?,?,?,?)",
                arrayOf(id,s,day,System.currentTimeMillis()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        trimHistory()
    }
    private fun trimHistory() {
        val cutoff=System.currentTimeMillis()-6L*24L*60L*60L*1000L
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.delete("taken","taken_at>0 AND taken_at<?",arrayOf("$cutoff"))
            db.delete("missed","marked_at>0 AND marked_at<?",arrayOf("$cutoff"))
            db.delete("taken","taken_at<=0",null)
            db.delete("missed","marked_at IS NULL OR marked_at<=0",null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun completedToday(): List<DoseRecord> = readableDatabase.rawQuery(
        "SELECT events.medicine_id,COALESCE(medicine.name,'Deleted medicine'),COALESCE(medicine.instruction,'')," +
        "COALESCE(medicine.method,'DIRECT'),events.slot,events.day,events.event_at,events.status FROM (" +
        "SELECT medicine_id,slot,day,taken_at AS event_at,'TAKEN' AS status FROM taken UNION ALL " +
        "SELECT medicine_id,slot,day,marked_at AS event_at,'MISSED' AS status FROM missed) events " +
        "LEFT JOIN medicine ON medicine.id=events.medicine_id WHERE events.day=? ORDER BY events.event_at ASC,events.medicine_id ASC",
        arrayOf(LocalDate.now().toString())
    ).use { c ->
        buildList {
            while(c.moveToNext()) add(DoseRecord(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),
                c.getInt(4),c.getString(5),c.getLong(6),c.getString(7)))
        }
    }
    fun unmark(id:Long,s:Int) {
        writableDatabase.delete("taken","medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString()))
        writableDatabase.delete("missed","medicine_id=? AND slot=? AND day=?",arrayOf("$id","$s",LocalDate.now().toString()))
    }
    fun syncIdForMedicine(id:Long):String = readableDatabase.rawQuery(
        "SELECT sync_id FROM medicine WHERE id=?",arrayOf("$id")
    ).use { if(it.moveToFirst()) it.getString(0) ?: "" else "" }

    fun exportHistoryForBackup():JSONArray = readableDatabase.rawQuery(
        "SELECT COALESCE(m.sync_id,''),e.slot,e.day,e.event_at,e.status,COALESCE(m.name,'Deleted medicine') FROM (" +
        "SELECT medicine_id,slot,day,taken_at AS event_at,'TAKEN' AS status FROM taken UNION ALL " +
        "SELECT medicine_id,slot,day,marked_at AS event_at,'MISSED' AS status FROM missed) e " +
        "LEFT JOIN medicine m ON m.id=e.medicine_id ORDER BY e.event_at DESC",null
    ).use { c ->
        JSONArray().apply {
            while(c.moveToNext()) put(JSONObject()
                .put("medicineSyncId",c.getString(0))
                .put("slot",c.getInt(1))
                .put("day",c.getString(2))
                .put("eventAt",c.getLong(3))
                .put("status",c.getString(4))
                .put("medicineName",c.getString(5)))
        }
    }

    fun restoreHistoryFromBackup(items:JSONArray, medicineIds:Map<String,Long>) {
        val database=writableDatabase
        val cutoff=System.currentTimeMillis()-6L*24L*60L*60L*1000L
        database.beginTransaction()
        try {
            for(i in 0 until items.length()) {
                val item=items.optJSONObject(i) ?: continue
                val syncId=item.optString("medicineSyncId","")
                val medicineId=medicineIds[syncId] ?: continue
                val slot=item.optInt("slot",-1)
                val day=item.optString("day","")
                val eventAt=item.optLong("eventAt",0L)
                val status=item.optString("status","")
                if(slot !in 0..2 || eventAt<cutoff || eventAt<=0L || status !in listOf("TAKEN","MISSED")) continue
                try { LocalDate.parse(day) } catch(_:Exception) { continue }
                val table=if(status=="TAKEN") "taken" else "missed"
                val opposite=if(status=="TAKEN") "missed" else "taken"
                val timeColumn=if(status=="TAKEN") "taken_at" else "marked_at"
                val values=android.content.ContentValues().apply {
                    put("medicine_id",medicineId);put("slot",slot);put("day",day);put(timeColumn,eventAt)
                }
                database.delete(opposite,"medicine_id=? AND slot=? AND day=?",arrayOf("$medicineId","$slot",day))
                database.insertWithOnConflict(table,null,values,SQLiteDatabase.CONFLICT_REPLACE)
            }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
        trimHistory()
    }

    fun history(): List<HistoryRecord> {
        trimHistory()
        return readableDatabase.rawQuery(
            "SELECT events.medicine_id,COALESCE(medicine.name,'Deleted medicine'),events.slot,events.day,events.event_at,events.status FROM (" +
            "SELECT medicine_id,slot,day,taken_at AS event_at,'TAKEN' AS status FROM taken UNION ALL " +
            "SELECT medicine_id,slot,day,marked_at AS event_at,'MISSED' AS status FROM missed) events " +
            "LEFT JOIN medicine ON medicine.id=events.medicine_id ORDER BY events.event_at DESC",null
        ).use { cursor ->
            buildList {
                while(cursor.moveToNext()) add(HistoryRecord(cursor.getLong(0),cursor.getString(1),cursor.getInt(2),cursor.getString(3),cursor.getLong(4),cursor.getString(5)))
            }
        }
    }
    fun remove(id:Long) { writableDatabase.execSQL("UPDATE medicine SET deleted=1,updated_at=? WHERE id=?",arrayOf(System.currentTimeMillis(),id)) }
    fun exportForVault(): JSONArray = readableDatabase.rawQuery(
        "SELECT name,instruction,method,morning,afternoon,evening,category,sync_id,updated_at,deleted,meal_timing FROM medicine ORDER BY id", null
    ).use { c ->
        JSONArray().apply {
            while(c.moveToNext()) put(JSONObject()
                .put("name",c.getString(0) ?: "")
                .put("instruction",c.getString(1) ?: "")
                .put("method",c.getString(2) ?: "DIRECT")
                .put("morning",c.getInt(3)==1).put("afternoon",c.getInt(4)==1).put("evening",c.getInt(5)==1)
                .put("category",c.getString(6) ?: "AYURVEDIC")
                .put("syncId",c.getString(7) ?: "").put("updatedAt",c.getLong(8)).put("deleted",c.getInt(9)==1).put("mealTiming",c.getString(10) ?: ""))
        }
    }
    fun exportPhotosForVault():JSONArray = readableDatabase.rawQuery(
        "SELECT sync_id,image_uri,updated_at,deleted FROM medicine ORDER BY id",null
    ).use { c ->
        JSONArray().apply {
            while(c.moveToNext()) {
                val syncId=c.getString(0) ?: ""
                if(syncId.isBlank()) continue
                val imageUri=c.getString(1)
                val updatedAt=c.getLong(2)
                val medicineDeleted=c.getInt(3)==1
                val item=JSONObject().put("medicineSyncId",syncId)
                    .put("updatedAt",updatedAt)
                    .put("medicineDeleted",medicineDeleted)
                    .put("imageDeleted",imageUri.isNullOrBlank() || medicineDeleted)
                if(!imageUri.isNullOrBlank() && !medicineDeleted) {
                    val parsed=Uri.parse(imageUri)
                    val bytes=if(parsed.scheme=="file") File(parsed.path ?: "").readBytes()
                        else appContext.contentResolver.openInputStream(parsed)?.use{it.readBytes()}
                            ?: throw IllegalStateException("Medicine photo is unavailable for cloud backup")
                    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                    var sample=1
                    while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1600) sample*=2
                    val options=BitmapFactory.Options().apply{inSampleSize=sample}
                    val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                        ?: throw IllegalStateException("Medicine photo could not be decoded for cloud backup")
                    val maxDimension=maxOf(decoded.width,decoded.height)
                    val scale=minOf(1f,900f/maxDimension.toFloat())
                    val compressed=if(scale<1f) Bitmap.createScaledBitmap(decoded,
                        (decoded.width*scale).toInt().coerceAtLeast(1),
                        (decoded.height*scale).toInt().coerceAtLeast(1),true) else decoded
                    val output=ByteArrayOutputStream()
                    var quality=82
                    do {
                        output.reset()
                        compressed.compress(Bitmap.CompressFormat.JPEG,quality,output)
                        quality-=8
                    } while(output.size()>480_000 && quality>=42)
                    if(compressed!==decoded) compressed.recycle()
                    decoded.recycle()
                    require(output.size()<=480_000) { "Medicine photo is too large to sync securely" }
                    item.put("imageBase64",Base64.encodeToString(output.toByteArray(),Base64.NO_WRAP))
                }
                put(item)
            }
        }
    }

    fun mergePhotosFromVault(items:JSONArray) {
        val directory=File(appContext.filesDir,"medicine_photos").apply{mkdirs()}
        val database=writableDatabase
        database.beginTransaction()
        try {
            for(i in 0 until items.length()) {
                val item=items.optJSONObject(i) ?: continue
                val syncId=item.optString("medicineSyncId","")
                if(syncId.isBlank()) continue
                val remoteUpdated=item.optLong("updatedAt",0L)
                val local=database.rawQuery("SELECT id,updated_at FROM medicine WHERE sync_id=?",arrayOf(syncId)).use { c ->
                    if(c.moveToFirst()) c.getLong(0) to c.getLong(1) else null
                } ?: continue
                if(remoteUpdated<local.second) continue
                val deleted=item.optBoolean("imageDeleted") || item.optBoolean("medicineDeleted")
                val imageUri=if(deleted) null else {
                    val encoded=item.optString("imageBase64","")
                    if(encoded.isBlank()) continue
                    val bytes=Base64.decode(encoded,Base64.DEFAULT)
                    val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                        ?: throw IllegalStateException("OneVault returned a damaged medicine photo")
                    bitmap.recycle()
                    val file=File(directory,"vault_${syncId}.jpg")
                    file.writeBytes(bytes)
                    Uri.fromFile(file).toString()
                }
                val values=android.content.ContentValues().apply {
                    put("image_uri",imageUri)
                    put("updated_at",maxOf(local.second,remoteUpdated))
                }
                database.update("medicine",values,"id=?",arrayOf("${local.first}"))
            }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
    }

    fun mergeFromVault(items: JSONArray) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            for(i in 0 until items.length()) {
                val j=items.optJSONObject(i) ?: continue
                val syncId=j.optString("syncId","")
                if(syncId.isBlank()) continue
                val remoteUpdated=j.optLong("updatedAt",0L)
                val localUpdated=db.rawQuery("SELECT updated_at FROM medicine WHERE sync_id=?",arrayOf(syncId)).use { if(it.moveToFirst()) it.getLong(0) else -1L }
                if(localUpdated>remoteUpdated) continue
                val values=android.content.ContentValues().apply {
                    put("name",j.optString("name",""))
                    put("instruction",j.optString("instruction",""))
                    put("method",j.optString("method","DIRECT"))
                    put("morning",if(j.optBoolean("morning"))1 else 0)
                    put("afternoon",if(j.optBoolean("afternoon"))1 else 0)
                    put("evening",if(j.optBoolean("evening"))1 else 0)
                    put("category",if(j.optString("category")=="PHARMACY") "PHARMACY" else "AYURVEDIC")
                    put("meal_timing",if(j.optString("mealTiming") in listOf("BEFORE_FOOD","AFTER_FOOD")) j.optString("mealTiming") else "")
                    put("sync_id",syncId);put("updated_at",remoteUpdated);put("deleted",if(j.optBoolean("deleted"))1 else 0)
                }
                if(localUpdated>=0) db.update("medicine",values,"sync_id=?",arrayOf(syncId))
                else db.insert("medicine",null,values)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun exportHistoryForVault(): JSONArray = readableDatabase.rawQuery(
        "SELECT COALESCE(m.sync_id,''),e.slot,e.day,e.event_at,e.status,COALESCE(m.name,'Deleted medicine') FROM (" +
        "SELECT medicine_id,slot,day,taken_at AS event_at,'TAKEN' AS status FROM taken UNION ALL " +
        "SELECT medicine_id,slot,day,marked_at AS event_at,'MISSED' AS status FROM missed) e " +
        "LEFT JOIN medicine m ON m.id=e.medicine_id ORDER BY e.event_at DESC", null
    ).use { c ->
        JSONArray().apply {
            while(c.moveToNext()) put(JSONObject().put("medicineSyncId",c.getString(0))
                .put("slot",c.getInt(1)).put("day",c.getString(2)).put("eventAt",c.getLong(3))
                .put("status",c.getString(4)).put("medicineName",c.getString(5)))
        }
    }
    fun mergeHistoryFromVault(items: JSONArray) {
        val db=writableDatabase
        val cutoff=System.currentTimeMillis()-6L*24L*60L*60L*1000L
        db.beginTransaction()
        try {
            for(i in 0 until items.length()) {
                val j=items.optJSONObject(i) ?: continue
                val syncId=j.optString("medicineSyncId","")
                val day=j.optString("day","")
                val slot=j.optInt("slot",-1)
                val status=j.optString("status","")
                val eventAt=j.optLong("eventAt",0L)
                if(syncId.isBlank() || day.isBlank() || slot !in 0..2 || status !in listOf("TAKEN","MISSED")) continue
                if(eventAt<cutoff) continue
                val medicineId=db.rawQuery("SELECT id FROM medicine WHERE sync_id=?",arrayOf(syncId)).use { c -> if(c.moveToFirst()) c.getLong(0) else -1L }
                if(medicineId<0) continue
                val table=if(status=="TAKEN") "taken" else "missed"
                val timeColumn=if(status=="TAKEN") "taken_at" else "marked_at"
                val existing=db.rawQuery("SELECT $timeColumn FROM $table WHERE medicine_id=? AND slot=? AND day=?",arrayOf("$medicineId","$slot",day)).use { c ->
                    if(c.moveToFirst()) c.getLong(0) else null
                }
                val values=android.content.ContentValues().apply {
                    put("medicine_id",medicineId);put("slot",slot);put("day",day)
                    put(timeColumn,maxOf(eventAt,existing ?: 0L))
                }
                db.insertWithOnConflict(table,null,values,SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        trimHistory()
    }
    fun clearAll() { writableDatabase.delete("taken",null,null); writableDatabase.delete("missed",null,null); writableDatabase.delete("medicine",null,null) }
}
object Alarms {
    private val defaults = listOf("08:00","13:00","19:00")
    private val names = listOf("Morning","Afternoon","Evening")
    fun prefs(c:Context)=c.getSharedPreferences("schedule",0)
    fun time(c:Context,s:Int)=LocalTime.parse(prefs(c).getString("time$s",defaults[s])!!)
    fun gap(c:Context)=prefs(c).getInt("gap",10).coerceIn(1,120)
    fun gapEnabled(c:Context)=prefs(c).getBoolean("gap_enabled",true)
    fun isPaused(c:Context,id:Long,slot:Int)=prefs(c).contains("paused_${id}_${slot}")
    fun isRemembered(c:Context,id:Long,slot:Int)=prefs(c).contains("remembered_${id}_${slot}")
    fun pauseMedicine(c:Context,id:Long,slot:Int,remember:Boolean=false) {
        if(slot !in 0..2) return
        val edit=prefs(c).edit()
        if(remember) edit.putBoolean("remembered_${id}_${slot}",true) else edit.putBoolean("paused_${id}_${slot}",true)
        edit.apply()
        val db=Store(c)
        if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        db.close(); MedTimeWidget.updateAll(c)
    }
    fun resumeMedicine(c:Context,id:Long,slot:Int) {
        if(slot !in 0..2) return
        prefs(c).edit().remove("paused_${id}_${slot}").remove("remembered_${id}_${slot}").apply()
        val db=Store(c)
        if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        db.close(); MedTimeWidget.updateAll(c)
    }
    private fun enabled(m:Medicine,s:Int)=when(s){0->m.morning;1->m.afternoon;else->m.evening}
    fun enabledForSession(m:Medicine,s:Int)=enabled(m,s)
    fun refreshAfterPharmacyTaken(c:Context,slot:Int) {
        val db=Store(c)
        if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        showPharmacyReminder(c,slot,db)
        db.close()
        MedTimeWidget.updateAll(c)
    }
    private fun startedKey(s:Int)="session_started_$s"
    private fun deferredKey(s:Int)="session_deferred_$s"
    private fun today()=LocalDate.now().toString()
    fun sessionStarted(c:Context,s:Int)=prefs(c).getString(startedKey(s),null)==today()
    fun sessionDeferred(c:Context,s:Int)=prefs(c).getString(deferredKey(s),null)==today()
    fun currentOrNextSlot(c:Context):Int {
        val db=Store(c)
        val all=db.all()
        val deferred=(0..2).filter { slot ->
            sessionDeferred(c,slot) && all.any { medicine -> enabled(medicine,slot) && !db.isDone(medicine.id,slot) }
        }.minByOrNull { time(c,it) }
        val active=(0..2).filter { slot ->
            sessionStarted(c,slot) && all.any { medicine -> enabled(medicine,slot) && !db.isDone(medicine.id,slot) }
        }.maxOrNull()
        db.close()
        if(deferred!=null) return deferred
        if(active!=null) return active
        val now=LocalTime.now()
        return (0..2).filter { time(c,it)<=now }.maxByOrNull { time(c,it) }
            ?: (0..2).minByOrNull { time(c,it) } ?: 0
    }
    fun doseTime(c:Context,m:Medicine,s:Int):LocalTime {
        if(m.category=="PHARMACY") return time(c,s)
        val group=Store(c).use { db -> db.all().filter { enabled(it,s) && it.category!="PHARMACY" } }
        val index=group.indexOfFirst{it.id==m.id}.coerceAtLeast(0)
        return time(c,s).plusMinutes((if(gapEnabled(c)) index*gap(c) else 0).toLong())
    }
    private fun requestCode(id:Long,slot:Int)=(id*10+slot).toInt()
    private fun medicinePending(c:Context,id:Long,slot:Int,flags:Int):PendingIntent? =
        PendingIntent.getBroadcast(c,requestCode(id,slot),Intent(c,ReminderReceiver::class.java),flags or PendingIntent.FLAG_IMMUTABLE)
    private fun sessionNotificationId(slot:Int)=51000+slot
    private fun pharmacyNotificationId(slot:Int,mealTiming:String)=56500+slot*10+when(mealTiming){"BEFORE_FOOD"->0;"AFTER_FOOD"->1;else->2}
    private fun pharmacyActionRequestCode(slot:Int,mealTiming:String)=57500+slot*10+when(mealTiming){"BEFORE_FOOD"->0;"AFTER_FOOD"->1;else->2}
    private fun sessionAlarmCode(slot:Int)=52000+slot
    private fun cancelMedicineAlarm(c:Context,id:Long,slot:Int) {
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        medicinePending(c,id,slot,PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it);it.cancel() }
    }
    fun cancelMedicine(c:Context,id:Long) {
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        for(s in 0..2) {
            cancelMedicineAlarm(c,id,s)
            prefs(c).edit().remove("due_${id}_$s").apply()
            nm.cancel(requestCode(id,s))
        }
        val db=Store(c)
        for(s in 0..2) if(sessionStarted(c,s)) scheduleSequence(c,s,false,db)
        db.close()
        AlarmAudio.stopIfNoActive(c)
        MedTimeWidget.updateAll(c)
    }
    /** Remove alarms, notifications and per-dose flags before replacing the medicine database. */
    fun clearForRestore(c:Context,medicines:List<Medicine>) {
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val edit=prefs(c).edit()
        medicines.forEach { medicine ->
            for(slot in 0..2) {
                medicinePending(c,medicine.id,slot,PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it);it.cancel() }
                nm.cancel(requestCode(medicine.id,slot))
                edit.remove("due_${medicine.id}_${slot}")
                    .remove("lastFired_${medicine.id}_${slot}")
                    .remove("paused_${medicine.id}_${slot}")
                    .remove("remembered_${medicine.id}_${slot}")
            }
        }
        for(slot in 0..2) {
            val sessionIntent=Intent(c,SessionStartReceiver::class.java).putExtra("slot",slot)
            PendingIntent.getBroadcast(c,sessionAlarmCode(slot),sessionIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { am.cancel(it);it.cancel() }
            nm.cancel(sessionNotificationId(slot))
            nm.cancel(56000+slot)
            listOf("BEFORE_FOOD","AFTER_FOOD","").forEach { nm.cancel(pharmacyNotificationId(slot,it)) }
            edit.remove(startedKey(slot)).remove(deferredKey(slot))
                .remove("session_notice_${slot}").remove("nextAt_${slot}").remove("nextId_${slot}")
        }
        edit.apply()
        AlarmAudio.stopIfNoActive(c)
    }

    fun schedule(c:Context,reset:Boolean=false) {
        markPreviousSessionsMissed(c)
        val db=Store(c)
        val all=db.all()
        val now=LocalDateTime.now()
        if(reset) {
            val editor=prefs(c).edit()
            all.forEach { m -> for(slot in 0..2) editor.remove("due_${m.id}_$slot") }
            editor.apply()
            for(m in all) for(slot in 0..2) cancelMedicineAlarm(c,m.id,slot)
        }
        for(slot in 0..2) {
            val group=all.filter { enabled(it,slot) }
            if(sessionStarted(c,slot)) {
                ensureSequence(c,slot,db)
                showPharmacyReminder(c,slot,db)
                scheduleNextSessionStart(c,slot,now)
            } else {
                group.forEach { cancelMedicineAlarm(c,it.id,slot) }
                if(group.any { !db.isDone(it.id,slot) }) {
                    if(sessionDeferred(c,slot)) {
                        showSessionNotification(c,slot,true)
                    } else {
                        val startAt=LocalDateTime.of(LocalDate.now(),time(c,slot))
                        if(!startAt.isAfter(now) && prefs(c).getString("session_notice_$slot",null)!=today()) {
                            showSessionNotification(c,slot,false)
                        }
                    }
                }
                scheduleNextSessionStart(c,slot,now)
            }
        }
        db.close()
        MedTimeWidget.updateAll(c)
    }
    /**
     * Schedule as an exact wake-up whenever Android grants the special access.
     * If access is missing/revoked, retain a best-effort inexact wake-up and
     * persist the degraded state instead of silently pretending the alarm is exact.
     */
    private fun setReliableWakeup(c:Context,am:AlarmManager,at:Long,pi:PendingIntent) {
        val exactAllowed = try {
            Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        } catch(_:Exception) { false }

        if(exactAllowed) {
            try {
                if(Build.VERSION.SDK_INT>=23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)
                else am.setExact(AlarmManager.RTC_WAKEUP,at,pi)
                prefs(c).edit().putBoolean("exact_alarm_degraded",false)
                    .putBoolean("alarm_schedule_failed",false).apply()
                return
            } catch(_:Exception) {
                // Exact access may be revoked between the capability check and this call.
            }
        }

        // Best-effort fallback; the UI continues to request exact-alarm access.
        prefs(c).edit().putBoolean("exact_alarm_degraded",true).apply()
        try {
            if(Build.VERSION.SDK_INT>=23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pi)
            else am.set(AlarmManager.RTC_WAKEUP,at,pi)
            prefs(c).edit().putBoolean("alarm_schedule_failed",false).apply()
        } catch(_:Exception) {
            prefs(c).edit().putBoolean("alarm_schedule_failed",true).apply()
        }
    }
    private fun scheduleNextSessionStart(c:Context,slot:Int,now:LocalDateTime) {
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent=Intent(c,SessionStartReceiver::class.java).putExtra("slot",slot)
        val pi=PendingIntent.getBroadcast(c,sessionAlarmCode(slot),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val todayStart=LocalDateTime.of(now.toLocalDate(),time(c,slot))
        val target=if(!sessionStarted(c,slot) && !sessionDeferred(c,slot) && todayStart.isAfter(now)) todayStart else LocalDateTime.of(now.toLocalDate().plusDays(1),time(c,slot))
        val at=target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        setReliableWakeup(c,am,at,pi)
    }
    fun showSessionNotification(c:Context,slot:Int,deferred:Boolean) {
        // Use a new channel ID so devices that already created the old DEFAULT
        // channel can receive the upgraded HIGH-importance behavior.
        val sessionChannelId = "medtime_session_v2"
        if(Build.VERSION.SDK_INT>=26) {
            val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel=NotificationChannel(
                sessionChannelId,
                "Medicine session alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description="Time-sensitive prompts to start your scheduled medicine session"
                enableVibration(true)
                vibrationPattern=longArrayOf(0,350,180,350)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
            nm.createNotificationChannel(channel)
        }
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val startIntent=Intent(c,SessionActionReceiver::class.java).setAction("com.nir8.medtime.START_SESSION").putExtra("slot",slot)
        val start=PendingIntent.getBroadcast(c,53000+slot,startIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val laterIntent=Intent(c,SessionActionReceiver::class.java).setAction("com.nir8.medtime.LATER_SESSION").putExtra("slot",slot)
        val later=PendingIntent.getBroadcast(c,54000+slot,laterIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(c,55000+slot,Intent(c,MainActivity::class.java).putExtra("session_slot",slot).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,sessionChannelId) else Notification.Builder(c)
        val notification=builder.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if(deferred) "${names[slot]} session is waiting" else "${names[slot]} session is ready")
            .setContentText(if(deferred) "Your session is postponed. Start whenever you're ready." else "Start your medicine session when you're ready.")
            .setContentIntent(open).setCategory(Notification.CATEGORY_REMINDER)
            .setPriority(Notification.PRIORITY_DEFAULT).setAutoCancel(false).setOngoing(deferred)
            .addAction(android.R.drawable.ic_media_play,"Start now",start)
            .apply { if(!deferred) addAction(android.R.drawable.ic_menu_recent_history,"Later",later) }
            .build()
        nm.notify(sessionNotificationId(slot),notification)
        prefs(c).edit().putString("session_notice_$slot",today()).apply()
        MedTimeWidget.updateAll(c)
    }
    fun deferSession(c:Context,slot:Int) {
        if(slot !in 0..2 || sessionStarted(c,slot)) return
        prefs(c).edit().putString(deferredKey(slot),today()).apply()
        scheduleNextSessionStart(c,slot,LocalDateTime.now())
        showSessionNotification(c,slot,true)
    }
    private fun markSessionMissed(c:Context,slot:Int) {
        if(slot !in 0..2) return
        val db=Store(c)
        val notifications=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val all=db.all()
        val pending=all.filter { enabled(it,slot) && !db.isDone(it.id,slot) }
        val wasStarted=prefs(c).getString(startedKey(slot),null)==today()
        val wasDeferred=prefs(c).getString(deferredKey(slot),null)==today()
        if(pending.isEmpty() && !wasStarted && !wasDeferred) {
            db.close()
            return
        }
        pending.forEach { medicine ->
            db.markMissed(medicine.id,slot)
            cancelMedicineAlarm(c,medicine.id,slot)
            notifications.cancel(requestCode(medicine.id,slot))
            prefs(c).edit()
                .remove("due_${medicine.id}_${slot}")
                .remove("lastFired_${medicine.id}_${slot}")
                .remove("remembered_${medicine.id}_${slot}")
                .remove("paused_${medicine.id}_${slot}")
                .apply()
        }
        // Close the session card and every grouped Pharmacy/session reminder.
        notifications.cancel(sessionNotificationId(slot))
        listOf("BEFORE_FOOD","AFTER_FOOD","").forEach { notifications.cancel(pharmacyNotificationId(slot,it)) }
        prefs(c).edit().remove(startedKey(slot)).remove(deferredKey(slot))
            .putString("session_notice_${slot}",today()).apply()
        db.close()
        AlarmAudio.stopIfNoActive(c)
        MedTimeWidget.updateAll(c)
    }
    fun markPreviousSessionsMissed(c:Context) {
        val now=LocalTime.now()
        if(now>=time(c,1)) markSessionMissed(c,0)
        if(now>=time(c,2)) markSessionMissed(c,1)
    }
    fun startSession(c:Context,slot:Int) {
        if(slot !in 0..2) return
        markPreviousSessionsMissed(c)
        prefs(c).edit().putString(startedKey(slot),today()).remove(deferredKey(slot)).apply()
        (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(sessionNotificationId(slot))
        val db=Store(c)
        scheduleSequence(c,slot,true,db)
        db.close()
        scheduleNextSessionStart(c,slot,LocalDateTime.now())
        MedTimeWidget.updateAll(c)
    }
    private fun scheduleAt(c:Context,m:Medicine,s:Int,at:Long) {
        val intent=Intent(c,ReminderReceiver::class.java).putExtra("id",m.id).putExtra("name",m.name).putExtra("instruction",m.instruction).putExtra("mealTiming",m.mealTiming).putExtra("slot",s)
        val pi=PendingIntent.getBroadcast(c,requestCode(m.id,s),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am=c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        prefs(c).edit().putLong("due_${m.id}_$s",at).apply()
        setReliableWakeup(c,am,at,pi)
    }
    private fun ensureSequence(c:Context,slot:Int,db:Store) {
        val all=db.all()
        val first=all.firstOrNull { enabled(it,slot) && it.category!="PHARMACY" && !db.isDone(it.id,slot) && !isPaused(c,it.id,slot) && !prefs(c).contains("remembered_${it.id}_${slot}") }
        if(first==null) { scheduleSequence(c,slot,false,db); return }
        val due=prefs(c).getLong("due_${first.id}_$slot",0L)
        val fired=prefs(c).getLong("lastFired_${first.id}_$slot",0L)
        if(due<=0L) scheduleSequence(c,slot,true,db)
        else if(due>System.currentTimeMillis() || fired<due) scheduleAt(c,first,slot,maxOf(due,System.currentTimeMillis()+1000L))
    }
    @Synchronized private fun scheduleSequence(c:Context,slot:Int,firstNow:Boolean,db:Store) {
        val all=db.all()
        val group=all.filter { enabled(it,slot) && it.category!="PHARMACY" }
        group.forEach { cancelMedicineAlarm(c,it.id,slot) }
        val pending=group.filter { !db.isDone(it.id,slot) && !prefs(c).contains("remembered_${it.id}_${slot}") && !isPaused(c,it.id,slot) }
        val edit=prefs(c).edit()
        group.forEach { edit.remove("due_${it.id}_$slot") }
        if(pending.isEmpty()) {
            edit.remove("nextAt_$slot").remove("nextId_$slot").apply()
            showPharmacyReminder(c,slot,db)
            MedTimeWidget.updateAll(c)
            return
        }
        val now=System.currentTimeMillis()
        // Anchor the next reminder to the latest recorded dose, not the original session clock.
        val lastRecordedAt=if(firstNow) 0L else db.latestEventAt(slot)
        val dueTimes=ScheduleMath.sequentialDueTimes(
            now,lastRecordedAt,pending.size,gap(c),gapEnabled(c),firstNow
        )
        pending.forEachIndexed { index,m -> edit.putLong("due_${m.id}_$slot",dueTimes[index]) }
        val firstAt=dueTimes.first()
        edit.putLong("nextAt_$slot",firstAt).putLong("nextId_$slot",pending.first().id).apply()
        scheduleAt(c,pending.first(),slot,firstAt)
        showPharmacyReminder(c,slot,db)
        MedTimeWidget.updateAll(c)
    }
    private fun showPharmacyReminder(c:Context,slot:Int,db:Store) {
        val pharmacy=db.all().filter { enabled(it,slot) && it.category=="PHARMACY" && !db.isDone(it.id,slot) && !isPaused(c,it.id,slot) && !prefs(c).contains("remembered_${it.id}_${slot}") }
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Remove the previous combined notification and rebuild three independent
        // meal groups. Each group has its own ID and its own completion action.
        nm.cancel(56000+slot)
        if(Build.VERSION.SDK_INT>=26) nm.createNotificationChannel(NotificationChannel("medtime_pharmacy","Pharmacy tablet reminders",NotificationManager.IMPORTANCE_HIGH))
        val open=PendingIntent.getActivity(c,58000+slot,Intent(c,MainActivity::class.java).putExtra("session_slot",slot),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val sessionName=listOf("Morning","Afternoon","Evening")[slot]
        listOf("BEFORE_FOOD","AFTER_FOOD","").forEach { mealTiming ->
            val group=pharmacy.filter { it.mealTiming==mealTiming }
                .sortedBy { it.name.lowercase(Locale.getDefault()) }
            val notificationId=pharmacyNotificationId(slot,mealTiming)
            if(group.isEmpty()) {
                nm.cancel(notificationId)
            } else {
                val mealLabel=when(mealTiming){"BEFORE_FOOD"->"Before food";"AFTER_FOOD"->"After food";else->"Meal timing not set"}
                val names=group.joinToString("\n") { "• " + it.name }
                val taken=PendingIntent.getBroadcast(c,pharmacyActionRequestCode(slot,mealTiming),
                    Intent(c,PharmacyTakenReceiver::class.java).putExtra("slot",slot).putExtra("mealTiming",mealTiming),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val builder=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,"medtime_pharmacy") else Notification.Builder(c)
                val notification=builder.setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("$sessionName • $mealLabel")
                    .setContentText(group.joinToString(", ") { it.name })
                    .setStyle(Notification.BigTextStyle().bigText(names))
                    .setContentIntent(open).setCategory(Notification.CATEGORY_REMINDER).setPriority(Notification.PRIORITY_HIGH)
                    .setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true)
                    .addAction(android.R.drawable.checkbox_on_background,"Mark this group taken",taken).build()
                nm.notify(notificationId,notification)
            }
        }
    }
    @Synchronized fun onAlarmFired(c:Context,id:Long,slot:Int):Boolean {
        if(slot !in 0..2 || !sessionStarted(c,slot)) return false
        val db=Store(c)
        val all=db.all()
        val medicine=all.firstOrNull { it.id==id && enabled(it,slot) }
        val pending=all.filter { enabled(it,slot) && it.category!="PHARMACY" && !db.isDone(it.id,slot) && !prefs(c).contains("remembered_${it.id}_${slot}") && !isPaused(c,it.id,slot) }
        val isNext=pending.firstOrNull()?.id==id
        val deferred=prefs(c).contains("remembered_${id}_${slot}") || isPaused(c,id,slot)
        val done=medicine==null || db.isDone(id,slot) || deferred
        val now=System.currentTimeMillis()
        val due=prefs(c).getLong("due_${id}_$slot",0L)
        val lastFired=prefs(c).getLong("lastFired_${id}_$slot",0L)
        // Reject stale or duplicate PendingIntents before showing an alarm.
        if(medicine!=null && !done && isNext && due>now) {
            scheduleAt(c,medicine,slot,due)
            db.close()
            return false
        }
        val validDue=due>0L && now>=due && lastFired<due
        db.close()
        if(medicine!=null && !done && isNext && validDue) prefs(c).edit().putLong("lastFired_${id}_$slot",now).apply()
        return medicine!=null && !done && isNext && validDue
    }
    fun afterTaken(c:Context,id:Long,slot:Int) {
        if(slot !in 0..2) return
        val db=Store(c)
        if(!db.isDone(id,slot)) db.mark(id,slot)
        prefs(c).edit().remove("remembered_${id}_${slot}").remove("paused_${id}_${slot}").apply()
        if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        db.close()
        MedTimeWidget.updateAll(c)
    }
    fun afterMissed(c:Context,id:Long,slot:Int) {
        if(slot !in 0..2) return
        val db=Store(c)
        if(!db.isDone(id,slot)) db.markMissed(id,slot)
        prefs(c).edit().remove("remembered_${id}_${slot}").apply()
        if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        db.close()
        MedTimeWidget.updateAll(c)
    }
    fun afterUndo(c:Context,id:Long) {
        val db=Store(c)
        // Undo restores the dose to the pending queue; it must not restart the
        // queue with firstNow=true, which would fire the restored dose immediately.
        // Re-anchor it to the most recent recorded dose and honour the configured gap.
        for(slot in 0..2) if(sessionStarted(c,slot)) scheduleSequence(c,slot,false,db)
        db.close()
        MedTimeWidget.updateAll(c)
    }
    fun restoreAfterBoot(c:Context) {
        val db=Store(c)
        val edit=prefs(c).edit()
        db.all().forEach { medicine -> for(slot in 0..2) edit.remove("lastFired_${medicine.id}_$slot") }
        edit.apply()
        db.close()
        schedule(c)
    }
}
object AlarmAudio {
    // The service owns one looping player. Stop it explicitly when the user
    // pauses or completes a reminder; persistent notifications are not alarms.
    fun stopIfNoActive(c:Context) {
        c.stopService(Intent(c,AlarmSoundService::class.java))
    }
}
class PharmacyTakenReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val slot=intent.getIntExtra("slot",-1)
        if(slot !in 0..2) return
        val mealTiming=intent.getStringExtra("mealTiming") ?: ""
        val db=Store(context)
        db.all().filter {
            Alarms.enabledForSession(it,slot) && it.category=="PHARMACY" &&
                it.mealTiming==mealTiming && !db.isDone(it.id,slot) &&
            !Alarms.isPaused(context,it.id,slot) && !Alarms.isRemembered(context,it.id,slot)
        }.forEach { db.mark(it.id,slot) }
        db.close()
        Alarms.refreshAfterPharmacyTaken(context,slot)
    }
}

class ReminderReceiver: BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val id=i.getLongExtra("id",-1); val slot=i.getIntExtra("slot",0)
        val name=i.getStringExtra("name") ?: "Medicine"
        val instruction=i.getStringExtra("instruction") ?: ""
        if(id<=0L || slot !in 0..2 || !Alarms.onAlarmFired(c,id,slot)) return
        val db=Store(c)
        val medicine=db.all().firstOrNull { it.id==id }
        db.close()
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if(Build.VERSION.SDK_INT>=26) {
            val channel=NotificationChannel("medtime_alarm_v3","Medicine alarm reminders",NotificationManager.IMPORTANCE_HIGH)
            val reminderSound=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            channel.setSound(reminderSound,AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            nm.createNotificationChannel(channel)
        }
        val soundIntent=Intent(c,AlarmSoundService::class.java).putExtra("name",name)
        try {
            if(Build.VERSION.SDK_INT>=26) c.startForegroundService(soundIntent) else c.startService(soundIntent)
        } catch(_:Exception) { /* Keep the high-priority reminder notification even if playback is restricted. */ }
        val mealLabel=when(medicine?.mealTiming){"BEFORE_FOOD"->"Before food";"AFTER_FOOD"->"After food";else->""}
        val fullScreen=PendingIntent.getActivity(c,(id*10+slot).toInt(),
            Intent(c,AlarmScreenActivity::class.java).putExtra("id",id).putExtra("name",name)
                .putExtra("instruction",instruction).putExtra("mealTiming",medicine?.mealTiming ?: "").putExtra("slot",slot).putExtra("image",medicine?.imageUri),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openApp=PendingIntent.getActivity(c,800000+(id*10+slot).toInt(),
            Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val takenIntent=Intent(c,TakenReceiver::class.java).setAction("com.nir8.medtime.ACTION_TAKEN").setData(android.net.Uri.parse("medtime://taken/$id/$slot")).putExtra("id",id).putExtra("slot",slot)
        val mark=PendingIntent.getBroadcast(c,(id*10+slot).toInt(),takenIntent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val pause=PendingIntent.getBroadcast(c,910000+(id*10+slot).toInt(),Intent(c,ReminderActionReceiver::class.java).putExtra("id",id).putExtra("slot",slot).putExtra("name",name).putExtra("label","Paused").putExtra("mealTiming",medicine?.mealTiming ?: ""),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,"medtime_alarm_v3") else Notification.Builder(c)
        nm.notify((id*10+slot).toInt(),b.setSmallIcon(R.drawable.ic_notification).setContentTitle("$name • ${listOf("Morning","Afternoon","Evening")[slot]}")
            .setContentText(instruction.ifBlank{"Time for your medicine"} + if(mealLabel.isBlank()) "" else " • $mealLabel").setContentIntent(fullScreen)
            .setFullScreenIntent(fullScreen,true).setCategory(Notification.CATEGORY_ALARM)
            .setPriority(Notification.PRIORITY_MAX).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setAutoCancel(false)
            .addAction(android.R.drawable.checkbox_on_background,"Taken",mark)
            .addAction(android.R.drawable.ic_media_pause,"Pause",pause)
            .build())
    }
}

class ReminderActionReceiver:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val id=i.getLongExtra("id",-1L)
        val slot=i.getIntExtra("slot",0).coerceIn(0,2)
        if(id<=0L) return
        AlarmAudio.stopIfNoActive(c)
        val name=i.getStringExtra("name") ?: "Medicine"
        val label=i.getStringExtra("label") ?: "Paused"
        val mealLabel=when(i.getStringExtra("mealTiming")){"BEFORE_FOOD"->"Before food";"AFTER_FOOD"->"After food";else->""}
        Alarms.pauseMedicine(c,id,slot,label=="Remember later")
        val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel((id*10+slot).toInt())
        return
        val open=PendingIntent.getActivity(c,800000+(id*10+slot).toInt(),Intent(c,MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val mark=PendingIntent.getBroadcast(c,(id*10+slot).toInt(),
            Intent(c,TakenReceiver::class.java).putExtra("id",id).putExtra("slot",slot),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder=if(Build.VERSION.SDK_INT>=26) Notification.Builder(c,"medtime_alarm_v2") else Notification.Builder(c)
        MedTimeWidget.updateAll(c)
        nm.notify((id*10+slot).toInt(),builder.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$name • reminder")
            .setContentText((if(label=="Remember later") "Saved for later. Tap to open MedTime when convenient." else "Paused. This reminder will stay here until you mark it taken.") + if(mealLabel.isBlank()) "" else " • $mealLabel")
            .setContentIntent(open).setCategory(Notification.CATEGORY_REMINDER)
            .setPriority(Notification.PRIORITY_DEFAULT).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true).setAutoCancel(false)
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
            .setContentTitle("MedTime medicine reminder")
            .setContentText("A gentle reminder is playing. Mark this dose as taken when ready.")
            .setOngoing(true).build())
        if(player==null) try {
            // Prefer the device's softer notification chime over an alarm tone.
            val uri=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: throw IllegalStateException("No reminder sound is configured")
            player=MediaPlayer().apply {
                setWakeMode(this@AlarmSoundService, android.os.PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setVolume(0.8f,0.8f)
                setDataSource(this@AlarmSoundService,uri)
                isLooping=false
                setOnPreparedListener { mp -> try { mp.start() } catch(_:Exception) { stopSelf() } }
                // The foreground playback notification is temporary; remove it as soon as the chime ends.
                setOnCompletionListener { stopSelf() }
                setOnErrorListener { mp,_,_-> mp.release();player=null;stopSelf();true }
                prepareAsync()
            }
        } catch(_:Exception) { stopSelf() }
        return START_NOT_STICKY
    }
    override fun onDestroy() { player?.let { try{if(it.isPlaying)it.stop()}catch(_:Exception){};it.release() };player=null;super.onDestroy() }
}

class TakenReceiver:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ val id=i.getLongExtra("id",-1);val slot=i.getIntExtra("slot",0);Alarms.afterTaken(c,id,slot);(c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((id*10+slot).toInt());AlarmAudio.stopIfNoActive(c) } }
class BootReceiver:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent) {
        when(i.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Alarms.restoreAfterBoot(c)
            else -> Alarms.schedule(c)
        }
    }
}
class SessionStartReceiver:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val slot=i.getIntExtra("slot",-1)
        if(slot !in 0..2) return
        Alarms.markPreviousSessionsMissed(c)
        if(Alarms.sessionStarted(c,slot) || Alarms.sessionDeferred(c,slot)) return
        val db=Store(c)
        val hasPending=db.all().any { medicine ->
            (when(slot) { 0->medicine.morning;1->medicine.afternoon;else->medicine.evening }) && !db.isDone(medicine.id,slot)
        }
        db.close()
        if(hasPending) Alarms.showSessionNotification(c,slot,false)
        Alarms.schedule(c)
    }
}
class SessionActionReceiver:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        val slot=i.getIntExtra("slot",-1)
        if(slot !in 0..2) return
        when(i.action) {
            "com.nir8.medtime.START_SESSION" -> Alarms.startSession(c,slot)
            "com.nir8.medtime.LATER_SESSION" -> Alarms.deferSession(c,slot)
        }
    }
}
class MainActivity:Activity() {
    private lateinit var db:Store
    private lateinit var root:LinearLayout
    private var redirectingToLogin=false
    private fun dp(n:Int)= (n*resources.displayMetrics.density).toInt()
    // Shared by onCreate and onResume so every dashboard entry uses one policy.
    private fun requireLogin():Boolean {
        if(VaultSync.hasAccount(this)) return false
        if(!redirectingToLogin) {
            redirectingToLogin=true
            startActivity(Intent(this,LoginGateActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
        finish()
        return true
    }
    private fun shape(color:Int,radius:Float=18f,stroke:Int?=null)=GradientDrawable().apply{setColor(color);cornerRadius=dp(radius.toInt()).toFloat();if(stroke!=null)setStroke(dp(1),stroke)}
    private fun txt(t:String,size:Float=14f,color:Int=Palette.ink,bold:Boolean=false)=TextView(this).apply{text=t;textSize=size;setTextColor(color);if(bold)typeface=Typeface.DEFAULT_BOLD}
    private fun action(t:String,primary:Boolean=false,onClick:()->Unit)=TextView(this).apply{text=t;textSize=14f;typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(if(primary)Palette.white else Palette.green);background=shape(if(primary)Palette.green else Palette.mint,14f);setPadding(dp(16),dp(12),dp(16),dp(12));setOnClickListener{onClick()}}
    private fun section(t:String)=txt(t.uppercase(Locale.getDefault()),11f,Palette.muted,true).apply{letterSpacing=.12f;setPadding(0,dp(22),0,dp(10))}
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        // Widgets and reminder notifications can target MainActivity directly.
        // Enforce the mandatory OneVault login here as well as at the launcher gate.
        if(requireLogin()) return
        getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE).edit().putBoolean("skipped", false).apply()
        db=Store(this);window.statusBarColor=Palette.ink;window.navigationBarColor=Palette.paper
        if(Build.VERSION.SDK_INT>=23)window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        // The first-run OneVault page must be the launch screen, never an overlay
        // displayed after the dashboard. Permission prompts and background sync
        // are deferred until the user enters the app.
        if(showVaultWelcomeIfNeeded()) return

        enterDashboard()
    }

    private fun enterDashboard(){
        render()
        // Ask for notification permission before relying on scheduled reminders.
        // Rebuild all pending alarms immediately after the user grants permission.
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),8)
        } else {
            Alarms.schedule(this)
        }
        requestExactAlarmAccessIfNeeded()
        requestFullScreenAlarmAccessIfNeeded()
        VaultSync.restoreAndSync(this) { ok, _ ->
            if(ok) runOnUiThread { Alarms.schedule(this); render() }
        }
    }

    /** First launch is a full-screen OneVault sign-in, with a persistent guest option. */
    private fun showVaultWelcomeIfNeeded(): Boolean {
        val prefs = getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE)
        val state = VaultSync.connectionStatus(this)
        if (VaultSync.hasAccount(this) || state == "connected" || state == "synced" ||
            prefs.getBoolean("skipped", false) || prefs.getInt("onboarding_version", 0) >= 2) return false

        val dialog = Dialog(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26), dp(28), dp(26), dp(24))
            setBackgroundColor(Palette.paper)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_medtime)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        page.addView(icon, LinearLayout.LayoutParams(dp(76), dp(76)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        })
        page.addView(TextView(this).apply {
            text = "WELCOME TO MEDTIME"
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Palette.ink)
        })
        page.addView(TextView(this).apply {
            text = "Right Medicine. Right Time. Every Time."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Palette.muted)
            setPadding(0, dp(7), 0, dp(20))
        })

        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = shape(Palette.white, 18f, Palette.line)
        }
        intro.addView(TextView(this).apply {
            text = "Your routine, connected."
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Palette.ink)
        })
        intro.addView(TextView(this).apply {
            text = "Sign in with your OneVault ID to securely sync your medicines and session timings across supported NIR8 apps. OneVault does not need to be installed."
            textSize = 13f
            setTextColor(Palette.muted)
            setPadding(0, dp(7), 0, dp(14))
        })
        val user = EditText(this).apply {
            hint = "OneVault ID"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(14), 0, dp(14), 0)
            background = shape(Palette.paper, 12f, Palette.line)
        }
        val pass = EditText(this).apply {
            hint = "OneVault password"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(14), 0, dp(14), 0)
            background = shape(Palette.paper, 12f, Palette.line)
        }
        intro.addView(user, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(10) })
        intro.addView(pass, LinearLayout.LayoutParams(-1, dp(52)))
        page.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val signIn = Button(this).apply {
            text = "Sign in & sync securely"
            isAllCaps = false
            textSize = 15f
            setTextColor(Palette.white)
            background = shape(Palette.green, 14f)
        }
        page.addView(signIn, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(9) })
        page.addView(Button(this).apply {
            text = "Create a new Vault ID"
            isAllCaps = false
            textSize = 14f
            setTextColor(Palette.green)
            background = shape(Palette.mint, 14f)
            setOnClickListener { dialog.dismiss(); showVaultRegistration() }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(8) })
        page.addView(TextView(this).apply {
            text = "Continue without login"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Palette.muted)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener {
                prefs.edit().putBoolean("skipped", true).putInt("onboarding_version", 2).apply()
                dialog.dismiss()
                render()
            }
        }, LinearLayout.LayoutParams(-1, dp(50)))
        page.addView(TextView(this).apply {
            text = "Your medicines and reminders stay on this device when you continue as a guest. You can connect later at any time."
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Palette.muted)
            setPadding(dp(8), dp(8), dp(8), 0)
        })

        signIn.setOnClickListener {
            val id = user.text.toString().trim()
            val password = pass.text.toString()
            if (id.isBlank() || password.isBlank()) {
                Toast.makeText(this, "Enter your OneVault ID and password.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            signIn.isEnabled = false
            signIn.text = "Connecting…"
            VaultSync.connectAndSync(this, id, password) { ok, message ->
                runOnUiThread {
                    if (ok) {
                        prefs.edit().putBoolean("skipped", false).putInt("onboarding_version", 2).apply()
                        dialog.dismiss()
                        Alarms.schedule(this)
                        render()
                    } else {
                        signIn.isEnabled = true
                        signIn.text = "Sign in & sync securely"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }

        dialog.setContentView(scroll)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT
        )
        dialog.window?.setStatusBarColor(Palette.paper)
        dialog.window?.setNavigationBarColor(Palette.paper)
        return true
    }

    /** Guest users are not interrupted again; this CTA takes them straight to OneVault registration. */
    private fun openVaultConnection() {
        val prefs = getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE)
        if (prefs.getBoolean("skipped", false)) showVaultRegistration() else vaultDialog()
    }

    override fun onResume(){
        super.onResume()
        // Existing activities can survive sign-out; enforce the gate on every resume.
        if(requireLogin()) return
        if(::root.isInitialized){
            render()
            Alarms.schedule(this)
            autoCheckForUpdates()
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==8){
            // Re-schedule after permission resolution; a denied permission is
            // surfaced clearly instead of silently treating reminders as active.
            if(grantResults.isNotEmpty() && grantResults[0]==PackageManager.PERMISSION_GRANTED){
                Alarms.schedule(this)
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Medicine notifications are turned off")
                    .setMessage("Android is blocking MedTime notifications. Enable notifications for MedTime in Settings to receive session and dose reminders.")
                    .setPositiveButton("Open settings"){_,_->try{
                        startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName))
                    }catch(_:Exception){}}
                    .setNegativeButton("Later",null)
                    .show()
            }
        }
    }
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
    private fun showVaultRegistration() {
        val dialog = Dialog(this)
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Palette.paper) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(12), dp(8)); setBackgroundColor(Palette.ink) }
        header.addView(TextView(this).apply { text = "ONEVAULT REGISTRATION"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Palette.white) }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(Button(this).apply { text = "Close"; isAllCaps = false; setOnClickListener { dialog.dismiss() } })
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            webChromeClient = android.webkit.WebChromeClient()
            webViewClient = android.webkit.WebViewClient()
            loadUrl("https://nir-8.github.io/OneVault/?create=1")
        }
        shell.addView(header)
        shell.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        dialog.setContentView(shell)
        dialog.setOnDismissListener {
            web.destroy()
            // Registration can be opened from the first-launch page before the
            // dashboard exists. Return to the usable guest dashboard when closed.
            if(!::root.isInitialized) enterDashboard()
        }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
    }

    /** Full-screen OneVault sign-in. Preserves the existing secure sync implementation. */
    private fun vaultDialog() {
        val dialog = Dialog(this)
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(24), dp(24), dp(24)); setBackgroundColor(Palette.paper) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = "Connect OneVault"; textSize = 25f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Palette.ink) }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(Button(this).apply { text = "Close"; isAllCaps = false; setOnClickListener { dialog.dismiss() } })
        page.addView(top)
        page.addView(TextView(this).apply { text = "One Vault. One Password. All Your Logins."; textSize = 14f; setTextColor(Palette.muted); setPadding(0, dp(10), 0, dp(8)) })
        page.addView(TextView(this).apply { text = "Sign in with your existing Vault ID to securely sync your medicine list and session timings across supported NIR8 apps."; textSize = 15f; setTextColor(Palette.ink); setPadding(0, 0, 0, dp(24)) })
        val user = EditText(this).apply { hint = "Vault user ID"; setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val pass = EditText(this).apply { hint = "Vault password"; setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        page.addView(user, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(12) })
        page.addView(pass, LinearLayout.LayoutParams(-1, dp(56)).apply { bottomMargin = dp(18) })
        val connect = Button(this).apply { text = "Connect & sync"; isAllCaps = false }
        page.addView(connect, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(10) })
        page.addView(Button(this).apply { text = "Create a new Vault ID"; isAllCaps = false; setOnClickListener { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://nir-8.github.io/OneVault/?create=1"))) } }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })
        page.addView(Button(this).apply { text = "Sign out of this device"; isAllCaps = false; setOnClickListener { VaultSync.signOut(this@MainActivity); Toast.makeText(this@MainActivity, "OneVault disconnected on this device.", Toast.LENGTH_SHORT).show(); dialog.dismiss(); render() } }, LinearLayout.LayoutParams(-1, dp(50)))
        page.addView(TextView(this).apply { text = "Your medicines and reminders remain available on this device if you continue without connecting."; textSize = 12f; setTextColor(Palette.muted); setPadding(0, dp(22), 0, 0) })
        connect.setOnClickListener {
            val id = user.text.toString().trim()
            val password = pass.text.toString()
            if (id.isBlank() || password.isBlank()) { Toast.makeText(this, "Enter your Vault user ID and password.", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            connect.isEnabled = false; connect.text = "Connecting…"
            VaultSync.connectAndSync(this, id, password) { ok, message ->
                runOnUiThread { dialog.dismiss(); Toast.makeText(this, message, Toast.LENGTH_LONG).show(); if (ok) Alarms.schedule(this); render() }
            }
        }
        dialog.setContentView(page); dialog.setCancelable(true); dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
    }

    private fun vaultStatusBadge():View {
        val state=VaultSync.connectionStatus(this)
        val label=when(state) {
            "syncing" -> "Vault syncing"
            "synced" -> "Vault connected · synced"
            "error" -> "Vault sync issue"
            "connected" -> "Vault connected"
            else -> "Vault not connected"
        }
        val row=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(10),dp(7),dp(12),dp(7))
            background=shape(0xFF243B32.toInt(),18f)
            isClickable=true
            setOnClickListener { openVaultConnection() }
        }
        val dot=TextView(this).apply {
            text="●";textSize=12f
            setTextColor(when(state){"syncing"->0xFFFFC857.toInt();"error"->0xFFFF6B6B.toInt();"synced","connected"->0xFFB8E2C7.toInt();else->0xFF87918B.toInt()})
        }
        if(state=="synced") android.animation.ObjectAnimator.ofFloat(dot,"alpha",0.35f,1f).apply {
            duration=833;repeatCount=android.animation.ValueAnimator.INFINITE;repeatMode=android.animation.ValueAnimator.REVERSE;start()
        }
        row.addView(dot)
        row.addView(txt(label,11f,Palette.white,true).apply { setPadding(dp(7),0,0,0) })
        return row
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
        header.addView(vaultStatusBadge(),LinearLayout.LayoutParams(-2,-2).apply{topMargin=dp(12)})
        header.addView(txt(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM",Locale.getDefault())),13f,0xFFE2EEE7.toInt()).apply{setPadding(0,dp(18),0,0)})
        val appInfo = packageManager.getPackageInfo(packageName, 0)
        header.addView(txt("Version ${appInfo.versionName}  •  Released ${BuildConfig.RELEASE_DATE}",11f,0xFFBBD5C7.toInt()).apply{setPadding(0,dp(7),0,0)})
        val guestMode = getSharedPreferences("medtime_vault_onboarding", MODE_PRIVATE).getBoolean("skipped", false)
        header.addView(action(if (guestMode) "Stay connected & sync your data" else "OneVault sync"){openVaultConnection()},LinearLayout.LayoutParams(-2,-2).apply{topMargin=dp(12)})
        Alarms.markPreviousSessionsMissed(this)
        val medicines=db.all()
        val doses=medicines.sumOf{listOf(it.morning,it.afternoon,it.evening).count{v->v}}
        val done=medicines.sumOf{m->(0..2).count{s->(when(s){0->m.morning;1->m.afternoon;else->m.evening}) && db.taken(m.id,s)}}
        val progressCard=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(14),dp(14),dp(14));background=shape(0xFF315A4C.toInt(),16f)}
        progressCard.addView(txt("TODAY'S PROGRESS",10f,0xFFBBD5C7.toInt(),true))
        progressCard.addView(txt("$done of $doses reminders completed",17f,Palette.white,true).apply{setPadding(0,dp(5),0,dp(8))})
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=doses.coerceAtLeast(1);progress=done;progressTintList=android.content.res.ColorStateList.valueOf(0xFFB8E2C7.toInt());progressBackgroundTintList=android.content.res.ColorStateList.valueOf(0xFF527466.toInt())}
        progressCard.addView(bar,LinearLayout.LayoutParams(-1,dp(6)));header.addView(progressCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(18)})
        root.addView(header)

        // Make Android's delivery gates visible: exact-alarm denial silently
        // degrades to inexact alarms, which can arrive late under Doze.
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactAllowed = Build.VERSION.SDK_INT < 31 || try {
            alarmManager.canScheduleExactAlarms()
        } catch (_: Exception) { false }
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationsAllowed = Build.VERSION.SDK_INT < 24 || notificationManager.areNotificationsEnabled()
        val fullScreenAllowed = Build.VERSION.SDK_INT < 34 || try {
            notificationManager.canUseFullScreenIntent()
        } catch (_: Exception) { false }
        val batteryUnrestricted = Build.VERSION.SDK_INT < 23 || try {
            getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) { false }
        if (!exactAllowed || !notificationsAllowed || !fullScreenAllowed || !batteryUnrestricted) {
            val warning = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(13), dp(15), dp(13))
                background = shape(0xFFFFF2D9.toInt(), 16f, 0xFFE9C77D.toInt())
            }
            warning.addView(txt("REMINDER DELIVERY NEEDS ATTENTION", 11f, 0xFF805313.toInt(), true))
            val details = buildList {
                if (!exactAllowed) add("Exact alarms are off. Android may delay medicine reminders.")
                if (!notificationsAllowed) add("MedTime notifications are blocked. Reminder alerts may not appear.")
                if (!fullScreenAllowed) add("Full-screen alarm access is off. Alarms may appear only as notifications.")
                if (!batteryUnrestricted) add("Battery optimization may restrict background reminder delivery on this phone.")
            }
            warning.addView(txt(details.joinToString("\n"), 12f, Palette.ink).apply {
                setPadding(0, dp(6), 0, dp(9))
            })
            if (!notificationsAllowed) warning.addView(action("Enable MedTime notifications", true) {
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (!exactAllowed && Build.VERSION.SDK_INT >= 31) warning.addView(action("Allow exact alarms", true) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (!fullScreenAllowed && Build.VERSION.SDK_INT >= 34) warning.addView(action("Allow full-screen alarms") {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (!batteryUnrestricted && Build.VERSION.SDK_INT >= 23) warning.addView(action("Allow unrestricted background activity") {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            warning.addView(action("Refresh reminder schedule") {
                Alarms.schedule(this@MainActivity)
                Toast.makeText(this@MainActivity, "Pending reminders refreshed", Toast.LENGTH_SHORT).show()
                render()
            })
            root.addView(warning, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        val sessionSlot=Alarms.currentOrNextSlot(this)
        val sessionGroup=medicines.filter { (when(sessionSlot){0->it.morning;1->it.afternoon;else->it.evening}) && !db.isDone(it.id,sessionSlot) }
        if(sessionGroup.isNotEmpty()) {
            val started=Alarms.sessionStarted(this,sessionSlot)
            val deferred=Alarms.sessionDeferred(this,sessionSlot)
            val sessionCard=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(14),dp(16),dp(14));background=shape(Palette.white,18f,Palette.line)}
            sessionCard.addView(txt("${listOf("Morning","Afternoon","Evening")[sessionSlot]} session",16f,Palette.ink,true))
            sessionCard.addView(txt(if(started) "Session in progress • ${sessionGroup.size} medicines remaining" else if(deferred) "Postponed • Start whenever you're ready" else "Starts at ${Alarms.time(this,sessionSlot)}",12f,Palette.muted).apply{setPadding(0,dp(4),0,dp(10))})
            if(!started) {
                val buttons=LinearLayout(this).apply{orientation=0}
                buttons.addView(action("Start now",true){Alarms.startSession(this@MainActivity,sessionSlot);render()},LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(6)})
                if(!deferred) buttons.addView(action("Later"){Alarms.deferSession(this@MainActivity,sessionSlot);render()},LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(6)})
                sessionCard.addView(buttons)
            } else {
                sessionGroup.forEach { medicine ->
                    val due=Alarms.prefs(this).getLong("due_${medicine.id}_$sessionSlot",0L)
                    val stamp=if(due>0L) DateTimeFormatter.ofPattern("h:mm a").format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(due),ZoneId.systemDefault())) else "Pending"
                    sessionCard.addView(txt("${medicine.name} • $stamp" + when(medicine.mealTiming){"BEFORE_FOOD"->" • Before food";"AFTER_FOOD"->" • After food";else->""},12f,Palette.muted).apply{setPadding(0,dp(4),0,0)})
                }
            }
            root.addView(sessionCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        }
        // Show the next session after the currently displayed session.
        val pendingSlots = (0..2).filter { slot -> slot != sessionSlot && medicines.any { medicine ->
            (when(slot){0->medicine.morning;1->medicine.afternoon;else->medicine.evening}) && !db.isDone(medicine.id,slot)
        } }
        val laterSlots = pendingSlots.filter { Alarms.time(this,it) > Alarms.time(this,sessionSlot) }
        val nextSessionSlot = if(medicines.isEmpty()) null else laterSlots.minByOrNull { Alarms.time(this,it) } ?: pendingSlots.minByOrNull { Alarms.time(this,it) }
        if(nextSessionSlot != null) {
            val nextName=listOf("Morning","Afternoon","Evening")[nextSessionSlot]
            val nextMedicines=medicines.filter { medicine -> (when(nextSessionSlot){0->medicine.morning;1->medicine.afternoon;else->medicine.evening}) && !db.isDone(medicine.id,nextSessionSlot) }
            val tomorrow=Alarms.time(this,nextSessionSlot) <= Alarms.time(this,sessionSlot)
            val nextCard=LinearLayout(this).apply { orientation=1;setPadding(dp(16),dp(14),dp(16),dp(14));background=shape(Palette.mint,18f) }
            nextCard.addView(txt("NEXT SESSION",10f,Palette.green,true))
            nextCard.addView(txt("$nextName • ${if(tomorrow) "Tomorrow" else "Today"} at ${Alarms.time(this,nextSessionSlot)}",16f,Palette.ink,true).apply { setPadding(0,dp(5),0,dp(4)) })
            nextCard.addView(txt("${nextMedicines.size} ${if(nextMedicines.size==1) "medicine" else "medicines"} scheduled",12f,Palette.muted))
            nextMedicines.take(3).forEach { medicine -> nextCard.addView(txt("• ${medicine.name}" + when(medicine.mealTiming){"BEFORE_FOOD"->" • Before food";"AFTER_FOOD"->" • After food";else->""},12f,Palette.ink).apply { setPadding(0,dp(4),0,0) }) }
            if(nextMedicines.size>3) nextCard.addView(txt("+ ${nextMedicines.size-3} more",11f,Palette.muted).apply { setPadding(0,dp(3),0,0) })
            root.addView(nextCard,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        } else if(medicines.isNotEmpty()) {
            root.addView(txt("No later sessions are pending today.",12f,Palette.green,true).apply { setPadding(dp(4),dp(12),dp(4),dp(4)) })
        }
        root.addView(section("Daily reminder times"))
        val times=LinearLayout(this).apply{orientation=0}
        listOf("Morning","Afternoon","Evening").forEachIndexed{s,n->
            val tile=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(5),dp(12),dp(5),dp(12));background=shape(Palette.white,16f,Palette.line)}
            tile.addView(txt(listOf("☀","◷","☾")[s],18f,Palette.green,true))
            tile.addView(txt(n,11f,Palette.muted,true).apply{setPadding(0,dp(4),0,dp(3))})
            tile.addView(txt(Alarms.time(this@MainActivity,s).toString(),14f,Palette.ink,true))
            tile.setOnClickListener{val t=Alarms.time(this@MainActivity,s);TimePickerDialog(this@MainActivity,{_,h,m->Alarms.prefs(this@MainActivity).edit().putString("time$s","%02d:%02d".format(h,m)).apply();Alarms.schedule(this@MainActivity,true);render()},t.hour,t.minute,false).show()}
            times.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(if(s<2)8 else 0)})
        }
        root.addView(times)
        val titleRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
        titleRow.addView(txt("Your medicines",20f,Palette.ink,true),LinearLayout.LayoutParams(0,-2,1f))
        titleRow.addView(action("+ Add medicine",true){addDialog()})
        root.addView(titleRow,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(24);bottomMargin=dp(4)})
        root.addView(action("My medicine library  ·  View all ${medicines.size} medicines"){showMedicineLibrary()},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
        root.addView(action("Search tablet library  ·  Uses, how it works and cautions"){tabletLibraryDialog()},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(7)})
        root.addView(action("3D Anatomy Explorer  ·  See medicine target organs"){anatomyExplorerDialog()},LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(7)})
        if(medicines.isEmpty()){
            val empty=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(22),dp(28),dp(22),dp(28));background=shape(Palette.white,20f,Palette.line)}
            empty.addView(txt("＋",32f,Palette.green,true));empty.addView(txt("Start with your first medicine",16f,Palette.ink,true).apply{setPadding(0,dp(8),0,dp(5))})
            empty.addView(txt("Add its name, timing and how it should be taken.",13f,Palette.muted).apply{gravity=Gravity.CENTER})
            root.addView(empty,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        }
        // The dashboard is session-focused: a dose is completed for this session
        // as soon as its current session slot is recorded, even if later sessions remain.
        val displaySlot=intent.getIntExtra("session_slot",Alarms.currentOrNextSlot(this)).coerceIn(0,2)
        val sessionName=listOf("Morning","Afternoon","Evening").getOrElse(displaySlot){"Current"}
        val pendingMedicines=medicines.filter { m ->
            val scheduled=when(displaySlot){0->m.morning;1->m.afternoon;else->m.evening}
            scheduled && !db.isDone(m.id,displaySlot)
        }.sortedWith(compareBy<Medicine>(
            { if(it.category=="PHARMACY") 1 else 0 },
            { if(it.category!="PHARMACY") 0 else when(it.mealTiming){"BEFORE_FOOD"->0;"AFTER_FOOD"->1;else->2} },
            { it.name.lowercase(Locale.getDefault()) }
        ))
        val completedDoses=db.completedToday().filter { it.slot==displaySlot }
        root.addView(section("To take • $sessionName session"))
        pendingMedicines.forEachIndexed{medicineNumber,m->
            if(m.category!="PHARMACY" && (medicineNumber==0 || pendingMedicines.getOrNull(medicineNumber-1)?.category=="PHARMACY")) {
                root.addView(txt("AYURVEDIC • SEQUENTIAL REMINDERS",11f,Palette.green,true).apply{setPadding(dp(4),dp(12),dp(4),dp(2))})
            }
            if(m.category=="PHARMACY") {
                val previous=pendingMedicines.getOrNull(medicineNumber-1)
                if(previous?.category!="PHARMACY" || previous.mealTiming!=m.mealTiming) {
                    val mealHeading=when(m.mealTiming){"BEFORE_FOOD"->"PHARMACY • BEFORE FOOD";"AFTER_FOOD"->"PHARMACY • AFTER FOOD";else->"PHARMACY • MEAL TIMING NOT SET"}
                    root.addView(txt(mealHeading,11f,Palette.green,true).apply{setPadding(dp(4),dp(12),dp(4),dp(2))})
                }
            }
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
            identity.addView(txt(if(m.category=="PHARMACY") "Pharmacy • grouped session reminder" else "Ayurvedic • sequential reminder",11f,Palette.green).apply{setPadding(0,dp(2),0,0)})
            when(m.mealTiming){"BEFORE_FOOD"->identity.addView(txt("Before food",12f,Palette.amberInk,true).apply{setPadding(0,dp(4),0,0)});"AFTER_FOOD"->identity.addView(txt("After food",12f,Palette.green,true).apply{setPadding(0,dp(4),0,0)})}
            if(!m.imageUri.isNullOrBlank()) top.addView(ImageView(this).apply{setImageURI(android.net.Uri.parse(m.imageUri));scaleType=ImageView.ScaleType.CENTER_CROP;background=shape(Palette.mint,8f);clipToOutline=true},LinearLayout.LayoutParams(dp(112),dp(56)).apply{marginEnd=dp(10)})
            top.addView(identity,LinearLayout.LayoutParams(0,-2,1f))
            top.addView(TextView(this).apply{text="⋮";textSize=24f;gravity=Gravity.CENTER;setTextColor(Palette.muted);setPadding(dp(8),0,dp(8),0);setOnClickListener{
                AlertDialog.Builder(this@MainActivity).setTitle(m.name).setItems(arrayOf("Edit medicine","Remove medicine")){_,choice->if(choice==0)addDialog(m) else AlertDialog.Builder(this@MainActivity).setMessage("Remove ${m.name} and its reminder history?").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->Alarms.cancelMedicine(this@MainActivity,m.id);db.remove(m.id);Alarms.schedule(this@MainActivity);render()}.show()}.show()
            }})
            card.addView(top)
            if(m.instruction.isNotBlank())card.addView(txt(m.instruction,12f,Palette.muted).apply{setPadding(0,dp(8),0,0)})
            listOf("Morning","Afternoon","Evening").forEachIndexed{s,n->
                val enabled=when(s){0->m.morning;1->m.afternoon;else->m.evening}
                if(enabled){
                    val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(11),0,0)}
                    val slot=TextView(this).apply{text=n;textSize=12f;typeface=Typeface.DEFAULT_BOLD;setTextColor(when(s){2->0xFF6E6599.toInt();1->Palette.amberInk;else->Palette.green});background=shape(when(s){2->0xFFF0EDFA.toInt();1->Palette.amber;else->Palette.mint},10f);setPadding(dp(10),dp(6),dp(10),dp(6))}
                    row.addView(slot)
                    val slotMedicines=medicines.filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} }
                    val firstInSlot=slotMedicines.filter { it.category!="PHARMACY" }.firstOrNull()?.id==m.id
                    val planned=Alarms.prefs(this@MainActivity).getLong("due_${m.id}_$s",0L)
                    val scheduleLabel=if(m.category=="PHARMACY") "Together • "+DateTimeFormatter.ofPattern("h:mm a").format(Alarms.time(this@MainActivity,s))
                        else if(Alarms.sessionStarted(this@MainActivity,s) && planned>0L)
                            DateTimeFormatter.ofPattern("h:mm a").format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(planned),ZoneId.systemDefault()))
                        else {
                            val ayurvedicIndex=slotMedicines.filter { it.category!="PHARMACY" }.indexOfFirst { it.id==m.id }.coerceAtLeast(0)
                            DateTimeFormatter.ofPattern("h:mm a").format(Alarms.time(this@MainActivity,s).plusMinutes((if(Alarms.gapEnabled(this@MainActivity)) ayurvedicIndex*Alarms.gap(this@MainActivity) else 0).toLong()))
                        }
                    row.addView(txt(scheduleLabel,if(firstInSlot)14f else 11f,Palette.ink,firstInSlot).apply{setPadding(dp(10),0,0,0)},LinearLayout.LayoutParams(0,-2,1f))
                    val nextForSlot=medicines.filter { when(s){0->it.morning;1->it.afternoon;else->it.evening} }.firstOrNull { !db.isDone(it.id,s) }
                    if(db.taken(m.id,s)) row.addView(txt("✓ Taken",12f,Palette.green,true))
                    else if(db.missed(m.id,s)) {
                        val missedActions=LinearLayout(this@MainActivity).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                        missedActions.addView(txt("! Missed",12f,Palette.amberInk,true))
                        missedActions.addView(action("Taken later"){AlertDialog.Builder(this@MainActivity)
                            .setMessage("Only confirm this if you actually took this medicine. This records it as taken now; it does not advise taking an extra or catch-up dose. Follow your healthcare professional's instructions.")
                            .setNegativeButton("Cancel",null)
                            .setPositiveButton("Yes, taken"){_,_->
                                db.markLateTaken(m.id,s)
                                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((m.id*10+s).toInt())
                                AlarmAudio.stopIfNoActive(this@MainActivity)
                                MedTimeWidget.updateAll(this@MainActivity)
                                render()
                            }.show()},LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(8)})
                        row.addView(missedActions)
                    }
                    else if(s>displaySlot) row.addView(txt("Scheduled",11f,Palette.muted,true))
                    else if(s<displaySlot) row.addView(txt("${n} session closed",11f,Palette.muted,true))
                    else {
                        val buttons=LinearLayout(this@MainActivity).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                        buttons.addView(action("Taken",true){Alarms.afterTaken(this@MainActivity,m.id,s);(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((m.id*10+s).toInt());AlarmAudio.stopIfNoActive(this@MainActivity);render()})
                        buttons.addView(action("Missed"){AlertDialog.Builder(this@MainActivity).setMessage("Record this dose as missed? Follow your healthcare professional's advice about what to do next.").setNegativeButton("Cancel",null).setPositiveButton("Mark missed"){_,_->Alarms.afterMissed(this@MainActivity,m.id,s);(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel((m.id*10+s).toInt());AlarmAudio.stopIfNoActive(this@MainActivity);render()}.show()},LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(6)})
                        row.addView(buttons)
                    }
                    card.addView(row)
                }
            }
            root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        }
        if(completedDoses.isNotEmpty()){
            root.addView(section("Completed • $sessionName session · consumption order"))
            completedDoses.forEachIndexed { index, dose ->
                val doneCard=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(Palette.white,16f,Palette.line)}
                val label=LinearLayout(this).apply{orientation=1}
                val time=if(dose.eventAt>0L) java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(dose.eventAt)) else "Time not recorded"
                val slotName=listOf("Morning","Afternoon","Evening").getOrElse(dose.slot){"Dose"}
                label.addView(txt("${index+1}. ${dose.name}",15f,Palette.ink,true))
                label.addView(txt("$slotName • $time • ${if(dose.status=="TAKEN") "Taken" else "Missed"}",12f,if(dose.status=="TAKEN") Palette.green else Palette.amberInk,true).apply{setPadding(0,dp(3),0,0)})
                if(dose.instruction.isNotBlank()) label.addView(txt(dose.instruction,11f,Palette.muted).apply{setPadding(0,dp(2),0,0)})
                doneCard.addView(label,LinearLayout.LayoutParams(0,-2,1f))
                doneCard.addView(action("Undo"){AlertDialog.Builder(this).setMessage("Move ${dose.name} • $slotName back to the current session?").setNegativeButton("Cancel",null).setPositiveButton("Undo"){_,_->db.unmark(dose.medicineId,dose.slot);Alarms.afterUndo(this,dose.medicineId);render()}.show()})
                val medicine=medicines.firstOrNull{it.id==dose.medicineId}
                if(medicine!=null) doneCard.addView(action("Edit"){addDialog(medicine)},LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(5)})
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

    private fun showMedicineLibrary(){
        val all=db.all()
        val content=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(8),dp(16),dp(12))}
        val search=EditText(this).apply{hint="Search medicines";setSingleLine(true);setPadding(dp(12),dp(10),dp(12),dp(10));background=shape(Palette.white,12f,Palette.line)}
        val filters=RadioGroup(this).apply{orientation=RadioGroup.HORIZONTAL}
        val allFilter=RadioButton(this).apply{text="All";id=301}
        val ayurvedicFilter=RadioButton(this).apply{text="Ayurvedic";id=302}
        val pharmacyFilter=RadioButton(this).apply{text="Pharmacy";id=303}
        filters.addView(allFilter);filters.addView(ayurvedicFilter);filters.addView(pharmacyFilter);filters.check(301)
        content.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        content.addView(filters,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6)})
        val summary=txt("",12f,Palette.muted,true)
        content.addView(summary,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(8)})
        val list=LinearLayout(this).apply{orientation=1}
        content.addView(list)
        val scroll=ScrollView(this).apply{addView(content);layoutParams=LinearLayout.LayoutParams(-1,dp(540));isFillViewport=true}
        fun refresh(){
            list.removeAllViews()
            val query=search.text.toString().trim()
            val selected=filters.checkedRadioButtonId
            val filtered=all.filter { medicine ->
                (selected==301 || (selected==302 && medicine.category!="PHARMACY") || (selected==303 && medicine.category=="PHARMACY")) &&
                (query.isBlank() || medicine.name.contains(query,true) || medicine.instruction.contains(query,true))
            }.sortedBy{it.name.lowercase(Locale.getDefault())}
            val ayurvedicCount=all.count{it.category!="PHARMACY"}
            val pharmacyCount=all.count{it.category=="PHARMACY"}
            val pausedCount = all.count { medicine ->
                val slots = (0..2).filter { slot -> when (slot) { 0 -> medicine.morning; 1 -> medicine.afternoon; else -> medicine.evening } }
                slots.isNotEmpty() && slots.all { slot ->
                    Alarms.isPaused(this@MainActivity, medicine.id, slot) ||
                        Alarms.prefs(this@MainActivity).contains("remembered_${medicine.id}_${slot}")
                }
            }
            val activeCount = all.size - pausedCount
            summary.text="${all.size} medicines  •  ${ayurvedicCount} Ayurvedic  •  ${pharmacyCount} Pharmacy  •  ${activeCount} active  •  ${pausedCount} paused"
            if(selected!=303 && filtered.any{it.category!="PHARMACY"}) {
                val intervalCard=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(11),dp(12),dp(11));background=shape(Palette.mint,14f)}
                val intervalHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                val intervalCopy=LinearLayout(this).apply{orientation=1}
                intervalCopy.addView(txt("Shared Ayurvedic interval",13f,Palette.ink,true))
                intervalCopy.addView(txt("One setting applies between all Ayurvedic medicines in each session.",11f,Palette.muted).apply{setPadding(0,dp(3),0,0)})
                intervalHeader.addView(intervalCopy,LinearLayout.LayoutParams(0,-2,1f))
                intervalHeader.addView(Switch(this).apply{
                    isChecked=Alarms.gapEnabled(this@MainActivity)
                    contentDescription="Enable shared interval between Ayurvedic medicines"
                    setOnCheckedChangeListener{_,enabled->
                        Alarms.prefs(this@MainActivity).edit().putBoolean("gap_enabled",enabled).apply()
                        Alarms.schedule(this@MainActivity,true);refresh();render()
                    }
                })
                intervalCard.addView(intervalHeader)
                val intervalPickerRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(7),0,0)}
                intervalPickerRow.addView(txt("Waiting time",12f,Palette.muted),LinearLayout.LayoutParams(0,-2,1f))
                intervalPickerRow.addView(action("${Alarms.gap(this)} minutes"){
                    val picker=NumberPicker(this).apply{minValue=1;maxValue=120;value=Alarms.gap(this@MainActivity).coerceIn(1,120);wrapSelectorWheel=false}
                    AlertDialog.Builder(this).setTitle("Shared Ayurvedic interval")
                        .setMessage("Minimum waiting time before the next Ayurvedic medicine reminder.")
                        .setView(picker).setNegativeButton("Cancel",null)
                        .setPositiveButton("Save"){_,_->Alarms.prefs(this@MainActivity).edit().putInt("gap",picker.value).apply();Alarms.schedule(this@MainActivity,true);refresh();render()}.show()
                })
                intervalCard.addView(intervalPickerRow)
                list.addView(intervalCard,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
            }
            if(filtered.isEmpty()) list.addView(txt(if(all.isEmpty()) "Your library is empty. Add a medicine to get started." else "No medicines match this search.",14f,Palette.muted).apply{setPadding(0,dp(16),0,dp(16))})
            val groups=listOf("AYURVEDIC" to "Ayurvedic medicines","PHARMACY" to "Pharmacy medicines")
            groups.forEach { (type,title) ->
                val group=filtered.filter{if(type=="PHARMACY") it.category=="PHARMACY" else it.category!="PHARMACY"}
                if(group.isNotEmpty()){
                    list.addView(txt("$title  •  ${group.size}",12f,Palette.green,true).apply{setPadding(0,dp(14),0,dp(7))})
                    group.forEach { medicine ->
                        val card=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(12),dp(12),dp(12));background=shape(Palette.white,14f,Palette.line)}
                        val heading=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                        heading.addView(txt(medicine.name,16f,Palette.ink,true),LinearLayout.LayoutParams(0,-2,1f))
                        heading.addView(txt(if(medicine.category=="PHARMACY") "PHARMACY" else "AYURVEDIC",10f,Palette.green,true))
                        card.addView(heading)
                        val meal=when(medicine.mealTiming){"BEFORE_FOOD"->" • Before food";"AFTER_FOOD"->" • After food";else->""}
                        val times=listOf("Morning" to medicine.morning,"Afternoon" to medicine.afternoon,"Evening" to medicine.evening).filter{it.second}.joinToString("  •  "){it.first}
                        card.addView(txt((if(times.isBlank()) "No schedule" else times)+meal,12f,Palette.muted).apply{setPadding(0,dp(4),0,dp(2))})

                        listOf("Morning","Afternoon","Evening").forEachIndexed{slot,label->
                            val enabled=when(slot){0->medicine.morning;1->medicine.afternoon;else->medicine.evening}
                            if(enabled){
                                val paused=Alarms.isPaused(this@MainActivity,medicine.id,slot)||Alarms.prefs(this@MainActivity).contains("remembered_${medicine.id}_${slot}")
                                val status=when{db.taken(medicine.id,slot)->"Taken";db.missed(medicine.id,slot)->"Missed";paused->"Paused";else->"Scheduled"}
                                val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(7),0,0)}
                                row.addView(txt("$label  •  $status",12f,if(paused)Palette.amberInk else Palette.muted),LinearLayout.LayoutParams(0,-2,1f))
                                if(!db.isDone(medicine.id,slot)) row.addView(action(if(paused)"Resume" else "Pause",!paused){
                                    if(paused)Alarms.resumeMedicine(this@MainActivity,medicine.id,slot) else Alarms.pauseMedicine(this@MainActivity,medicine.id,slot)
                                    refresh();render()
                                })
                                card.addView(row)
                            }
                        }
                        val actions=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
                        actions.addView(action("Edit"){addDialog(medicine)},LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(6)})
                        actions.addView(action("Remove"){AlertDialog.Builder(this@MainActivity).setMessage("Remove ${medicine.name}?").setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->Alarms.cancelMedicine(this@MainActivity,medicine.id);db.remove(medicine.id);render()}.show()},LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(6)})
                        card.addView(actions,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
                        list.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
                    }
                }
            }
        }
        search.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){refresh()}
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        filters.setOnCheckedChangeListener{_,_->refresh()}
        refresh()
        AlertDialog.Builder(this).setTitle("My medicine library").setView(scroll).setPositiveButton("Close",null).show()
    }

    private data class TabletInfo(
        val name:String,
        val generic:String,
        val use:String,
        val mechanism:String,
        val sideEffects:String,
        val caution:String,
        val sourceName:String,
        val sourceUrl:String
    )

    // Small educational starter catalogue. It intentionally contains no dosing guidance.
    private val tabletLibrary=listOf(
        TabletInfo(
            "Paracetamol","Paracetamol (acetaminophen)",
            "Used to relieve mild to moderate pain and reduce fever.",
            "Changes how the body senses pain and helps lower body temperature.",
            "Unusual skin rash or allergic reactions can occur; overdose is the major serious risk.",
            "Taking too much, or combining multiple products that contain paracetamol, can cause serious liver injury. Check ingredient labels and ask a pharmacist if unsure.",
            "MedlinePlus","https://medlineplus.gov/druginfo/meds/a681004.html"
        ),
        TabletInfo(
            "Metformin","Metformin hydrochloride",
            "Used with diet and activity to help control blood glucose in type 2 diabetes.",
            "Reduces glucose made by the liver and absorbed from food, and improves the body's response to insulin.",
            "Nausea, diarrhoea, abdominal discomfort and reduced appetite can occur, especially early in treatment.",
            "Kidney function and some acute illnesses matter. Rarely, metformin can cause serious lactic acidosis; suitability and monitoring belong with a clinician.",
            "MedlinePlus","https://medlineplus.gov/druginfo/meds/a696005.html"
        ),
        TabletInfo(
            "Pregabalin","Pregabalin",
            "May be prescribed for certain nerve-pain conditions, fibromyalgia, or as an add-on treatment for some seizures, depending on the product and local approval.",
            "Reduces some pain signalling from damaged nerves and is classified as an anticonvulsant.",
            "Dizziness, sleepiness, tiredness and swelling can occur.",
            "May cause dizziness and sleepiness. Kidney function can affect the dose, and it should not be stopped suddenly without medical advice.",
            "MedlinePlus","https://medlineplus.gov/druginfo/meds/a605045.html"
        ),
        TabletInfo(
            "Cetirizine","Cetirizine hydrochloride",
            "An antihistamine used to relieve allergy symptoms such as sneezing, itching, runny nose and hives.",
            "Blocks the effects of histamine, a chemical involved in allergic symptoms.",
            "Sleepiness or tiredness, headache and dry mouth can occur.",
            "Although often described as less sedating, some people still feel sleepy or dizzy. Check with a pharmacist if taking other medicines that cause drowsiness.",
            "NHS","https://www.nhs.uk/medicines/cetirizine/about-cetirizine/"
        ),
        TabletInfo(
            "Amoxicillin","Amoxicillin",
            "A prescription penicillin antibiotic used for certain bacterial infections.",
            "Prevents susceptible bacteria from building a normal protective cell wall.",
            "Diarrhoea, nausea and rash are among the more common effects.",
            "It does not treat viral infections. A history of penicillin allergy is important; use only when prescribed and follow the prescribed course.",
            "NHS","https://www.nhs.uk/medicines/amoxicillin/"
        )
    )

    /** Opens the shared NIR8 3D anatomy model inside MedTime without duplicating its large model assets. */
    private fun anatomyExplorerDialog(){
        val dialog=Dialog(this)
        val shell=LinearLayout(this).apply{orientation=1;setBackgroundColor(Palette.paper)}
        val header=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(8),dp(12),dp(8));background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF7C3AED.toInt(),0xFF0891B2.toInt(),0xFFDB2777.toInt())).apply{cornerRadius=dp(0).toFloat()}}
        header.addView(txt("3D ANATOMY EXPLORER",14f,Palette.white,true),LinearLayout.LayoutParams(0,dp(48),1f))
        header.addView(Button(this).apply{text="Close";isAllCaps=false;setOnClickListener{dialog.dismiss()}})
        val web=android.webkit.WebView(this).apply{
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            webChromeClient=android.webkit.WebChromeClient()
            webViewClient=android.webkit.WebViewClient()
            loadUrl("https://nir8.pages.dev/anatomy.html?v=20261217-organ-colors")
        }
        shell.addView(header)
        shell.addView(web,LinearLayout.LayoutParams(-1,0,1f))
        dialog.setContentView(shell)
        dialog.setOnDismissListener{web.stopLoading();web.destroy()}
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,android.view.WindowManager.LayoutParams.MATCH_PARENT)
    }

    private fun tabletLibraryDialog(){
        val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(16),0,dp(16),0)}
        val search=EditText(this).apply{
            hint="Search tablet or generic name"
            setSingleLine(true)
            setPadding(dp(12),dp(10),dp(12),dp(10))
            background=shape(Palette.white,12f,Palette.line)
        }
        val list=LinearLayout(this).apply{orientation=1}
        val scroll=ScrollView(this).apply{addView(list);isFillViewport=true}
        fun populate(query:String){
            list.removeAllViews()
            val matches=tabletLibrary.filter{it.name.contains(query,true)||it.generic.contains(query,true)}
            matches.forEach{item->
                val card=LinearLayout(this).apply{
                    orientation=1
                    setPadding(dp(12),dp(11),dp(12),dp(11))
                    background=shape(Palette.white,12f,Palette.line)
                }
                card.addView(action(item.name+"  ·  "+item.generic){tabletInfoDialog(item)})
                card.addView(txt(item.use,12f,Palette.muted).apply{setPadding(0,dp(5),0,0)})
                list.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
            }
            if(matches.isEmpty())list.addView(txt("No matching entry in this starter library.",13f,Palette.muted).apply{setPadding(0,dp(16),0,0)})
        }
        search.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){populate(s?.toString().orEmpty())}
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        panel.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        panel.addView(scroll,LinearLayout.LayoutParams(-1,dp(420)).apply{topMargin=dp(8)})
        populate("")
        AlertDialog.Builder(this).setTitle("Tablet library · starter guide").setView(panel).setPositiveButton("Close",null).show()
    }

    private fun tabletInfoDialog(item:TabletInfo){
        val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(18),0,dp(18),0)}
        panel.addView(txt(item.generic.uppercase(Locale.ROOT),10f,Palette.green,true))
        panel.addView(txt("Common uses",13f,Palette.ink,true).apply{setPadding(0,dp(12),0,dp(3))})
        panel.addView(txt(item.use,13f,Palette.muted))
        panel.addView(txt("How it works",13f,Palette.ink,true).apply{setPadding(0,dp(12),0,dp(3))})
        panel.addView(txt(item.mechanism,13f,Palette.muted))
        panel.addView(txt("Possible side effects",13f,Palette.ink,true).apply{setPadding(0,dp(12),0,dp(3))})
        panel.addView(txt(item.sideEffects,12f,Palette.muted))
        panel.addView(txt("Important notes",13f,Palette.ink,true).apply{setPadding(0,dp(12),0,dp(3))})
        panel.addView(txt(item.caution,12f,Palette.muted))
        panel.addView(txt("Educational reference only. This guide does not identify the right medicine for a person, set doses, or determine whether medicines can be combined. Confirm the exact ingredient, strength and formulation with the package or a healthcare professional.",11f,Palette.amberInk).apply{setPadding(0,dp(14),0,dp(8))})
        panel.addView(action("Read official information · ${item.sourceName}"){
            try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(item.sourceUrl)))}
            catch(_:Exception){Toast.makeText(this,"Could not open the medicine information page.",Toast.LENGTH_SHORT).show()}
        })
        AlertDialog.Builder(this).setTitle(item.name).setView(panel).setNegativeButton("Back",null)
            .setPositiveButton("Add to MedTime"){_,_->addDialog(prefillName=item.name)}.show()
    }

    /** Fetch the public signed-APK manifest first; use GitHub Releases during migration. */
    private fun fetchReleaseInfo(): JSONObject {
        try {
            val feed = (URL("https://nir8-releases.tvk-manojkumar.workers.dev/medtime/latest.json").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 10000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "MedTime-Android")
            }
            try {
                if (feed.responseCode !in 200..299) throw java.io.IOException("Feed HTTP ${feed.responseCode}")
                val info = JSONObject(feed.inputStream.bufferedReader().use { it.readText() })
                val apk = URL(info.optString("apkUrl"))
                if (info.optString("app") != "medtime" || info.optString("version").isBlank() ||
                    apk.protocol != "https" || apk.host != "nir8-releases.tvk-manojkumar.workers.dev" ||
                    !apk.path.startsWith("/medtime/")) throw java.io.IOException("Invalid MedTime release manifest")
                return info
            } finally { feed.disconnect() }
        } catch (_: Exception) {
            // Until every release is mirrored, the public GitHub release remains a fallback.
        }

        val github = (URL("https://api.github.com/repos/NIR-8/Medtime/releases/latest").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 15000
            useCaches = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MedTime-Android")
        }
        try {
            if (github.responseCode !in 200..299) throw java.io.IOException("GitHub HTTP ${github.responseCode}")
            val release = JSONObject(github.inputStream.bufferedReader().use { it.readText() })
            val version = release.optString("tag_name").removePrefix("v")
            val assets = release.optJSONArray("assets") ?: throw java.io.IOException("No APK asset")
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name").endsWith(".apk")) { apkUrl = asset.optString("browser_download_url"); break }
            }
            val apk = URL(apkUrl)
            if (version.isBlank() || apk.protocol != "https" || apk.host != "github.com" || !apk.path.contains("/releases/download/"))
                throw java.io.IOException("Invalid GitHub release asset")
            return JSONObject().put("app", "medtime").put("version", version)
                .put("releaseDate", release.optString("published_at").take(10)).put("apkUrl", apkUrl)
        } finally { github.disconnect() }
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        fun parts(value: String) = value.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(current)
        val firstDifference = (0 until maxOf(a.size, b.size)).firstOrNull {
            a.getOrElse(it) { 0 } != b.getOrElse(it) { 0 }
        } ?: return false
        return a.getOrElse(firstDifference) { 0 } > b.getOrElse(firstDifference) { 0 }
    }

    /** Automatically checks twice a day; update failures never block medicine reminders. */
    private fun autoCheckForUpdates() {
        val prefs = getSharedPreferences("medtime_app_updates", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_checked", 0L) < 12 * 60 * 60 * 1000L) return
        prefs.edit().putLong("last_checked", now).apply()
        Thread {
            try {
                val release = fetchReleaseInfo()
                val version = release.optString("version")
                val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                if (!isNewerVersion(version, current)) return@Thread
                val releaseUri = Uri.parse(release.optString("apkUrl"))
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        AlertDialog.Builder(this)
                            .setTitle("MedTime update available: $version")
                            .setMessage("Installed version: $current. Released: ${release.optString("releaseDate")}.")
                            .setNegativeButton("Later", null)
                            .setPositiveButton("Download update") { _, _ ->
                                startActivity(Intent(Intent.ACTION_VIEW, releaseUri))
                            }
                            .show()
                    }
                }
            } catch (_: Exception) {
                // An unavailable update service must never block medication reminders.
            }
        }.start()
    }

    private fun checkForUpdates() {
        Toast.makeText(this, "Checking for updates…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val release = fetchReleaseInfo()
                val version = release.optString("version")
                val current = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                val releaseUri = Uri.parse(release.optString("apkUrl"))
                runOnUiThread {
                    if (version == current || !isNewerVersion(version, current)) {
                        AlertDialog.Builder(this).setTitle("MedTime is up to date")
                            .setMessage("Installed version: $current")
                            .setPositiveButton("OK", null).show()
                    } else {
                        AlertDialog.Builder(this).setTitle("Update available: $version")
                            .setMessage("Installed version: $current\nReleased: ${release.optString("releaseDate")}.")
                            .setNegativeButton("Later", null)
                            .setPositiveButton("Download update") { _, _ ->
                                startActivity(Intent(Intent.ACTION_VIEW, releaseUri))
                            }
                            .show()
                    }
                }
            } catch (e: Exception) {
                val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Update check failed")
                        .setMessage("Could not reach the MedTime release service. $reason")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun showHistory() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        val search = EditText(this).apply {
            hint = "Search medicine history"
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = shape(Palette.white, 12f, Palette.line)
        }
        val filter = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("All", "Taken", "Missed").forEachIndexed { index, label ->
            filter.addView(RadioButton(this).apply { text = label; id = 601 + index })
        }
        filter.check(601)
        val summary = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chartBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(8),dp(10),dp(8),dp(6))
            background = shape(Palette.white,14f,Palette.line)
        }
        val entriesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
        content.addView(filter, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        content.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(chartBox, LinearLayout.LayoutParams(-1, dp(112)).apply { topMargin = dp(8) })
        content.addView(entriesBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        fun refresh() {
            summary.removeAllViews()
            chartBox.removeAllViews()
            entriesBox.removeAllViews()
            val records = db.history()
            val taken = records.count { it.status == "TAKEN" }
            val missed = records.count { it.status == "MISSED" }
            fun metric(value: Int, label: String) {
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    background = shape(Palette.white, 12f, Palette.line)
                }
                tile.addView(txt(value.toString(), 19f, Palette.ink, true))
                tile.addView(txt(label, 10f, Palette.muted))
                summary.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            }
            metric(records.size, "Recorded")
            metric(taken, "Taken")
            metric(missed, "Missed")
            val days=(5 downTo 0).map { LocalDate.now().minusDays(it.toLong()).toString() }
            val dayCounts=days.map { day ->
                records.filter { it.day==day }.let { dayItems ->
                    dayItems.count { it.status=="TAKEN" } to dayItems.count { it.status=="MISSED" }
                }
            }
            val maxDaily=dayCounts.maxOfOrNull { it.first+it.second }?.coerceAtLeast(1) ?: 1
            days.forEachIndexed { index, day ->
                val (takenCount,missedCount)=dayCounts[index]
                val column=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL
                    gravity=Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                }
                val count=txt((takenCount+missedCount).toString(),10f,Palette.ink,true).apply {
                    gravity=Gravity.CENTER
                }
                column.addView(count,LinearLayout.LayoutParams(-1,dp(16)))
                val bar=LinearLayout(this).apply {
                    orientation=LinearLayout.VERTICAL
                    gravity=Gravity.BOTTOM
                    background=shape(Palette.paper,5f)
                }
                val barHeight=dp(58)
                val takenHeight=if(takenCount==0) 0 else (barHeight*takenCount/maxDaily).coerceAtLeast(dp(3))
                val missedHeight=if(missedCount==0) 0 else (barHeight*missedCount/maxDaily).coerceAtLeast(dp(3))
                if(missedHeight>0) bar.addView(View(this).apply{setBackgroundColor(Palette.amberInk)},
                    LinearLayout.LayoutParams(-1,missedHeight))
                if(takenHeight>0) bar.addView(View(this).apply{setBackgroundColor(Palette.green)},
                    LinearLayout.LayoutParams(-1,takenHeight))
                column.addView(bar,LinearLayout.LayoutParams(dp(18),barHeight))
                val label=try{LocalDate.parse(day).format(DateTimeFormatter.ofPattern("E",Locale.getDefault()))}catch(_:Exception){"—"}
                column.addView(txt(label,9f,Palette.muted).apply{gravity=Gravity.CENTER},
                    LinearLayout.LayoutParams(-1,dp(16)))
                chartBox.addView(column,LinearLayout.LayoutParams(0,-1,1f))
            }
            val status = when (filter.checkedRadioButtonId) {
                602 -> "TAKEN"
                603 -> "MISSED"
                else -> ""
            }
            val query = search.text.toString().trim()
            val visible = records.filter {
                (status.isBlank() || it.status == status) &&
                    (query.isBlank() || it.name.contains(query, ignoreCase = true))
            }
            if (visible.isEmpty()) {
                entriesBox.addView(txt(
                    if (records.isEmpty()) "No doses have been recorded in the last six days."
                    else "No history entries match this search or filter.",
                    13f, Palette.muted
                ).apply { setPadding(0, dp(18), 0, dp(8)) })
                return
            }
            visible.groupBy { it.day }.toSortedMap(compareByDescending { it }).forEach { (day, items) ->
                val dateLabel = try {
                    LocalDate.parse(day).format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()))
                } catch (_: Exception) { day }
                entriesBox.addView(txt(dateLabel, 12f, Palette.green, true).apply {
                    setPadding(0, dp(14), 0, dp(7))
                })
                items.sortedByDescending { it.eventAt }.forEach { entry ->
                    val session = listOf("Morning", "Afternoon", "Evening").getOrElse(entry.slot) { "Dose" }
                    val eventTime = if (entry.eventAt > 0L)
                        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(entry.eventAt))
                    else "Time not recorded"
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                        background = shape(Palette.white, 12f, Palette.line)
                    }
                    val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    details.addView(txt(entry.name, 14f, Palette.ink, true))
                    details.addView(txt(session + "  •  " + eventTime, 11f, Palette.muted).apply {
                        setPadding(0, dp(3), 0, 0)
                    })
                    row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                    val isTaken = entry.status == "TAKEN"
                    row.addView(txt(if (isTaken) "TAKEN" else "MISSED", 10f,
                        if (isTaken) Palette.green else Palette.amberInk, true))
                    entriesBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                        bottomMargin = dp(6)
                    })
                }
            }
        }
        filter.setOnCheckedChangeListener { _, _ -> refresh() }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        refresh()
        val dialog = AlertDialog.Builder(this)
            .setTitle("Dose history · last 6 days")
            .setView(ScrollView(this).apply {
                isFillViewport = true
                addView(content)
            })
            .setPositiveButton("Close", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT
            )
        }
        dialog.show()
    }
    private var selectedImageUri:String?=null
    private var medicineImagePreview:ImageView?=null
    private var photoToolsContainer:LinearLayout?=null
    private var pendingCaptureBitmap:Bitmap?=null
    private fun refreshPhotoTools(){photoToolsContainer?.visibility=if(selectedImageUri.isNullOrBlank()) View.GONE else View.VISIBLE}
    private fun addDialog(existing:Medicine?=null,prefillName:String?=null){
        selectedImageUri=existing?.imageUri
        val box=LinearLayout(this).apply{orientation=1;setPadding(dp(18),0,dp(18),0)}
        val name=EditText(this).apply{hint="Medicine name";setText(existing?.name ?: prefillName.orEmpty())}
        val category=RadioGroup(this).apply{orientation=1}
        val ayurvedic=RadioButton(this).apply{text="Ayurvedic medicine";id=101}
        val pharmacy=RadioButton(this).apply{text="Pharmacy tablet";id=102}
        category.addView(ayurvedic);category.addView(pharmacy)
        category.check(if(existing?.category=="PHARMACY" || prefillName!=null)102 else 101)
        val mealTimingLabel=txt("MEAL TIMING",11f,Palette.muted,true)
        val mealTiming=RadioGroup(this).apply{orientation=1}
        val beforeFood=RadioButton(this).apply{text="Before food";id=201}
        val afterFood=RadioButton(this).apply{text="After food";id=202}
        mealTiming.addView(beforeFood);mealTiming.addView(afterFood)
        mealTiming.check(when(existing?.mealTiming){"BEFORE_FOOD"->201;"AFTER_FOOD"->202;else->-1})
        fun updateMealTimingVisibility(){
            val pharmacySelected=category.checkedRadioButtonId==102
            mealTimingLabel.visibility=if(pharmacySelected) View.VISIBLE else View.GONE
            mealTiming.visibility=if(pharmacySelected) View.VISIBLE else View.GONE
            if(!pharmacySelected) mealTiming.clearCheck()
        }
        category.setOnCheckedChangeListener{_,_->updateMealTimingVisibility()}
        updateMealTimingVisibility()
        val note=EditText(this).apply{hint="Dose and instructions (optional)";setText(existing?.instruction.orEmpty())}
        val imagePreview=ImageView(this).apply{layoutParams=LinearLayout.LayoutParams(dp(152),dp(76));scaleType=ImageView.ScaleType.CENTER_CROP;background=shape(Palette.mint,10f);clipToOutline=true;if(!selectedImageUri.isNullOrBlank())setImageURI(android.net.Uri.parse(selectedImageUri))}
        medicineImagePreview=imagePreview
        val choosePhoto=action("Take photo with camera"){startActivityForResult(Intent(this,CameraActivity::class.java),44)}
        val photoTools=LinearLayout(this).apply{orientation=1;visibility=if(selectedImageUri.isNullOrBlank()) View.GONE else View.VISIBLE}
        photoToolsContainer=photoTools
        photoTools.addView(action("Remove photo"){selectedImageUri=null;imagePreview.setImageDrawable(null);refreshPhotoTools();Toast.makeText(this,"Photo removed from this medicine.",Toast.LENGTH_SHORT).show()})
        box.addView(txt("Capture the full medicine strip inside the horizontal frame. The photo is cropped to match that frame.",11f,Palette.muted))
        val methodValue="DIRECT"
        val a=CheckBox(this).apply{text="Morning";isChecked=existing?.morning?:true};val b=CheckBox(this).apply{text="Afternoon";isChecked=existing?.afternoon?:true};val c=CheckBox(this).apply{text="Evening";isChecked=existing?.evening?:true}
        box.addView(name);box.addView(txt("MEDICINE TYPE",11f,Palette.muted,true));box.addView(category);box.addView(imagePreview);box.addView(choosePhoto);box.addView(photoTools);box.addView(mealTimingLabel);box.addView(mealTiming);box.addView(note);box.addView(txt("REMIND ME",11f,Palette.muted,true));box.addView(a);box.addView(b);box.addView(c)
        val formScroll=ScrollView(this).apply{isFillViewport=false;addView(box,android.widget.FrameLayout.LayoutParams(-1,-2))}
        val d=AlertDialog.Builder(this).setTitle(if(existing==null)"Add medicine" else "Edit medicine").setView(formScroll).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
        d.setOnShowListener{d.getButton(-1).setOnClickListener{
            if(name.text.toString().isBlank()){name.error="Enter a name";return@setOnClickListener}
            if(!a.isChecked&&!b.isChecked&&!c.isChecked){Toast.makeText(this,"Choose at least one time",Toast.LENGTH_SHORT).show();return@setOnClickListener}
            val categoryValue=if(category.checkedRadioButtonId==102) "PHARMACY" else "AYURVEDIC"
            val mealTimingValue=when(mealTiming.checkedRadioButtonId){201->"BEFORE_FOOD";202->"AFTER_FOOD";else->""}
            if(existing==null) db.add(name.text.toString().trim(),note.text.toString().trim(),methodValue,a.isChecked,b.isChecked,c.isChecked,selectedImageUri,categoryValue,mealTimingValue)
            else db.update(existing.id,name.text.toString().trim(),note.text.toString().trim(),methodValue,a.isChecked,b.isChecked,c.isChecked,selectedImageUri,categoryValue,mealTimingValue)
            d.dismiss();medicineImagePreview=null;photoToolsContainer=null;Alarms.schedule(this);render()
        }}
        d.show()
    }
    private fun saveCapturedBitmap(bitmap:Bitmap) {
        try {
            val dir=File(filesDir,"medicine_photos").apply{mkdirs()}
            val file=File(dir,"medicine_camera_${System.currentTimeMillis()}.jpg")
            file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,92,it)}
            selectedImageUri=android.net.Uri.fromFile(file).toString()
            medicineImagePreview?.setImageURI(android.net.Uri.parse(selectedImageUri))
            refreshPhotoTools()
            Toast.makeText(this,"Camera photo added.",Toast.LENGTH_SHORT).show()
        } catch(e:Exception) { Toast.makeText(this,"Could not save camera photo: ${e.message}",Toast.LENGTH_LONG).show() }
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
                .put("category",m.category).put("mealTiming",m.mealTiming)
                .put("morning",m.morning).put("afternoon",m.afternoon).put("evening",m.evening)
                .put("syncId",db.syncIdForMedicine(m.id))
            if(!m.imageUri.isNullOrBlank()) {
                try {
                    val imageUri=android.net.Uri.parse(m.imageUri)
                    val bytes=if(imageUri.scheme=="file") File(imageUri.path!!).readBytes()
                        else contentResolver.openInputStream(imageUri)?.use{it.readBytes()}
                            ?: throw IllegalStateException("Photo stream is unavailable")
                    require(bytes.isNotEmpty()) { "Photo file is empty" }
                    item.put("image",Base64.encodeToString(bytes,Base64.NO_WRAP))
                } catch(e:Exception) {
                    throw IllegalStateException("Could not include the photo for ${m.name}: ${e.message}",e)
                }
            }
            item.put("morningTaken",db.taken(m.id,0)).put("afternoonTaken",db.taken(m.id,1)).put("eveningTaken",db.taken(m.id,2))
                .put("morningMissed",db.missed(m.id,0)).put("afternoonMissed",db.missed(m.id,1)).put("eveningMissed",db.missed(m.id,2))
            meds.put(item)
        }
        data.put("format","MedTimeBackup").put("version",2).put("medicines",meds)
        data.put("history",db.exportHistoryForBackup())
        val prefs=Alarms.prefs(this)
        data.put("morningTime",prefs.getString("time0","08:00")).put("afternoonTime",prefs.getString("time1","13:00"))
            .put("eveningTime",prefs.getString("time2","19:00")).put("gap",Alarms.gap(this)).put("gapEnabled",Alarms.gapEnabled(this))
        contentResolver.openOutputStream(uri)?.use{it.write(data.toString(2).toByteArray(Charsets.UTF_8))}
            ?: throw IllegalStateException("Could not write backup")
        Toast.makeText(this,"Backup saved with medicines, photos and six-day dose history.",Toast.LENGTH_LONG).show()
    }
    private fun restoreBackup(uri:android.net.Uri){
        val data=contentResolver.openInputStream(uri)?.bufferedReader()?.use{JSONObject(it.readText())}
            ?: throw IllegalArgumentException("Backup could not be opened")
        require(data.optString("format")=="MedTimeBackup"){"This is not a MedTime backup"}
        val medicines=data.getJSONArray("medicines")
        val morningTime=data.optString("morningTime","08:00")
        val afternoonTime=data.optString("afternoonTime","13:00")
        val eveningTime=data.optString("eveningTime","19:00")
        LocalTime.parse(morningTime);LocalTime.parse(afternoonTime);LocalTime.parse(eveningTime)
        val gap=data.optInt("gap",10)
        require(gap in 1..120){"Backup contains an invalid Ayurvedic interval"}
        val stagedImages=HashMap<Int,File>()
        val imageDir=File(filesDir,"medicine_photos").apply{mkdirs()}
        for(i in 0 until medicines.length()){
            val item=medicines.getJSONObject(i)
            require(item.optString("name").isNotBlank()){"A medicine in this backup has no name"}
            val encoded=item.optString("image","")
            if(encoded.isNotBlank()){
                val bytes=Base64.decode(encoded,Base64.DEFAULT)
                val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                require(bytes.isNotEmpty() && decoded!=null) {
                    "The photo for ${item.optString("name")} is damaged"
                }
                decoded.recycle()
                val staged=File(imageDir,"restore_stage_${System.currentTimeMillis()}_${i}.img")
                staged.writeBytes(bytes)
                stagedImages[i]=staged
            }
        }
        val history=data.optJSONArray("history") ?: JSONArray()
        val restoredIds=HashMap<String,Long>()
        Alarms.clearForRestore(this,db.all())
        db.clearAll()
        for(i in 0 until medicines.length()){
            val item=medicines.getJSONObject(i)
            val image=stagedImages[i]?.let{android.net.Uri.fromFile(it).toString()}
            val restoredId=db.add(item.getString("name"),item.optString("instruction",""),item.optString("method","DIRECT"),
                item.optBoolean("morning"),item.optBoolean("afternoon"),item.optBoolean("evening"),image,
                item.optString("category","AYURVEDIC"),item.optString("mealTiming",""),item.optString("syncId","").takeIf{it.isNotBlank()})
            val syncId=item.optString("syncId","")
            if(syncId.isNotBlank()) restoredIds[syncId]=restoredId
            if(item.optBoolean("morningTaken"))db.mark(restoredId,0)
            if(item.optBoolean("afternoonTaken"))db.mark(restoredId,1)
            if(item.optBoolean("eveningTaken"))db.mark(restoredId,2)
            if(item.optBoolean("morningMissed"))db.markMissed(restoredId,0)
            if(item.optBoolean("afternoonMissed"))db.markMissed(restoredId,1)
            if(item.optBoolean("eveningMissed"))db.markMissed(restoredId,2)
        }
        if(history.length()>0) db.restoreHistoryFromBackup(history,restoredIds)
        Alarms.prefs(this).edit().putString("time0",morningTime).putString("time1",afternoonTime)
            .putString("time2",eveningTime).putInt("gap",gap)
            .putBoolean("gap_enabled",data.optBoolean("gapEnabled",true)).apply()
        Alarms.schedule(this);render()
        Toast.makeText(this,"Medicines, photos and six-day dose history restored.",Toast.LENGTH_LONG).show()
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK)return
        when(requestCode){
            41->{val bitmap=data?.extras?.get("data") as? Bitmap ?: return;saveCapturedBitmap(bitmap)}
            44->{val image=data?.getStringExtra("image_uri") ?: return;saveSelectedPhoto(android.net.Uri.parse(image))}
            42->{val uri=data?.data?:return;try{writeBackup(uri)}catch(e:Exception){Toast.makeText(this,"Backup failed: ${e.message}",Toast.LENGTH_LONG).show()}}
            43->{val uri=data?.data?:return;AlertDialog.Builder(this).setTitle("Restore MedTime backup?")
                .setMessage("This replaces the medicines currently in this app with the medicines in the selected backup.")
                .setNegativeButton("Cancel",null).setPositiveButton("Restore"){_,_->try{restoreBackup(uri)}catch(e:Exception){Toast.makeText(this,"Restore failed: ${e.message}",Toast.LENGTH_LONG).show()}}.show()}
        }
    }
    override fun onDestroy(){medicineImagePreview=null;db.close();super.onDestroy()}
}