package com.nir8.medtime

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import java.util.concurrent.Executors

/** OneVault medicine-list and schedule sync. The Vault password is never persisted. */
object VaultSync {
    private const val API_KEY = "AIzaSyAF1nxXeZhz7LvWpQFTnFYNifuZII_R-mE"
    private const val PROJECT = "onekey-5067d"
    private const val ADMIN_EMAIL = "tvk.manojkumar15@gmail.com"
    private const val PREFS = "medtime_vault"
    private const val KEY_ALIAS = "medtime_vault_refresh_v1"
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var uid = ""
    @Volatile private var refreshToken = ""
    @Volatile private var idToken = ""
    @Volatile private var expiresAt = 0L

    private fun setConnectionStatus(c:Context,state:String,detail:String="") {
        val p=c.getSharedPreferences(PREFS,0)
        p.edit().putString("connection_status",state).putString("connection_detail",detail)
            .putLong("last_successful_sync",if(state=="synced") System.currentTimeMillis() else p.getLong("last_successful_sync",0L)).apply()
    }
    fun connectionStatus(c:Context):String {
        val p=c.getSharedPreferences(PREFS,0)
        return p.getString("connection_status",if(loadRefresh(c)!=null) "connected" else "disconnected") ?: "disconnected"
    }
    fun hasAccount(c:Context):Boolean = loadRefresh(c)!=null

    fun connectAndSync(c: Context, userId: String, password: String, done: (Boolean,String)->Unit) {
        val app=c.applicationContext
        setConnectionStatus(app,"syncing")
        executor.execute {
            try {
                val u=userId.trim().lowercase()
                require(Regex("^[a-z0-9_]{3,24}$").matches(u) && password.isNotEmpty()) { "Enter your Vault user ID and password." }
                var auth:JSONObject?=null
                var authVersion=0
                var last=""
                for(version in listOf(2,1)) {
                    try {
                        val salt=(if(version==1) "nir8-vault-auth:" else "nir8-vault-auth2:")+u
                        val spec=PBEKeySpec(password.toCharArray(),salt.toByteArray(Charsets.UTF_8),if(version==1)310000 else 600000,256)
                        val derived=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                        spec.clearPassword()
                        val pass=Base64.encodeToString(derived,Base64.NO_WRAP)
                        auth=authAttempt(u+"@vault.nir8.invalid",pass)
                        authVersion=version
                        break
                    } catch(e:Exception) {
                        last=e.message ?: ""
                        if(!last.contains("INVALID_LOGIN_CREDENTIALS") && !last.contains("EMAIL_NOT_FOUND") &&
                            !last.contains("INVALID_PASSWORD") && !last.contains("INVALID_EMAIL")) throw e
                    }
                }
                if(auth==null && u=="232615") auth=authAttempt(ADMIN_EMAIL,password)
                var a=auth ?: throw IllegalArgumentException(if(last.contains("EMAIL_NOT_FOUND")) "Open OneVault and sign in once to migrate this older account, then try again." else "Vault ID or password is incorrect.")
                if(authVersion==1) {
                    val spec=PBEKeySpec(password.toCharArray(),("nir8-vault-auth2:"+u).toByteArray(Charsets.UTF_8),600000,256)
                    val v2=Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,Base64.NO_WRAP)
                    spec.clearPassword()
                    try {
                        a=request("https://identitytoolkit.googleapis.com/v1/accounts:update?key=$API_KEY","POST",
                            JSONObject().put("idToken",a.getString("idToken")).put("password",v2).put("returnSecureToken",true),null)
                    } catch(_:Exception) { /* keep the valid legacy session; OneVault can retry the upgrade */ }
                }
                uid=a.getString("localId"); idToken=a.getString("idToken"); refreshToken=a.getString("refreshToken")
                expiresAt=System.currentTimeMillis()+a.optLong("expiresIn",3600)*1000L
                saveRefresh(app,refreshToken)
                syncNow(app)
                setConnectionStatus(app,"synced")
                done(true,"OneVault connected. Medicines, photos, dose history and session timings synced.")
            } catch(e:Exception) {
                val detail=e.message ?: "Cloud sync could not finish."
                if(loadRefresh(app)!=null) {
                    setConnectionStatus(app,"error",detail)
                    done(true,"OneVault sign-in succeeded. Cloud sync needs attention: $detail")
                } else {
                    setConnectionStatus(app,"error",detail)
                    done(false,detail)
                }
            }
        }
    }

    fun restoreAndSync(c:Context, done:(Boolean,String)->Unit = {_,_->}) {
        val app=c.applicationContext
        executor.execute {
            try {
                val stored=loadRefresh(app) ?: run { setConnectionStatus(app,"disconnected"); return@execute }
                setConnectionStatus(app,"syncing")
                refreshToken=stored
                refresh()
                syncNow(app)
                setConnectionStatus(app,"synced")
                done(true,"Medicines, photos, dose history and session timings synced with OneVault.")
            } catch(e:Exception) { setConnectionStatus(app,"error",e.message ?: "Vault sync paused."); done(false,e.message ?: "Vault sync paused.") }
        }
    }

    private fun authAttempt(email:String,password:String):JSONObject {
        val body=JSONObject().put("email",email).put("password",password).put("returnSecureToken",true)
        return request("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$API_KEY","POST",body,null)
    }

    private fun refresh() {
        val body="grant_type=refresh_token&refresh_token="+enc(refreshToken)
        val j=request("https://securetoken.googleapis.com/v1/token?key=$API_KEY","POST",body,null)
        uid=j.getString("user_id"); idToken=j.getString("id_token"); refreshToken=j.getString("refresh_token")
        expiresAt=System.currentTimeMillis()+j.optLong("expires_in",3600)*1000L
    }

    private fun token():String {
        if(idToken.isEmpty() || System.currentTimeMillis()>expiresAt-60000L) refresh()
        return idToken
    }

    private fun syncNow(c:Context) {
        require(uid.isNotBlank()) { "Sign in to OneVault first." }
        val store=Store(c)
        try {
        val local=store.exportForVault()
        val remote=readRemote()
        val merged=JSONArray()
        val map=LinkedHashMap<String,JSONObject>()
        for(i in 0 until remote.length()) {
            val j=remote.optJSONObject(i) ?: continue
            val id=j.optString("syncId")
            if(id.isNotBlank()) { val old=map[id]; if(old==null || j.optLong("updatedAt",0L)>=old.optLong("updatedAt",0L)) map[id]=j }
        }
        for(i in 0 until local.length()) {
            val j=local.getJSONObject(i)
            val id=j.optString("syncId")
            if(id.isNotBlank()) {
                val remoteItem=map[id]
                if(remoteItem==null || j.optLong("updatedAt",0L)>=remoteItem.optLong("updatedAt",0L)) map[id]=j
            }
        }
        map.values.forEach { merged.put(it) }
        store.mergeFromVault(merged)
        val finalItems=store.exportForVault()
        for(i in 0 until finalItems.length()) {
            val item=finalItems.getJSONObject(i)
            val id=item.optString("syncId")
            if(id.isBlank()) continue
            val fields=JSONObject().put("payload",JSONObject().put("stringValue",item.toString()))
            val body=JSONObject().put("fields",fields)
            val path=collection()+"/"+enc(id)
            request(docUrl(path)+"?updateMask.fieldPaths=payload","PATCH",body,token())
        }
        syncHistory(c,store)
        syncPhotos(c,store)
        saveRefresh(c,refreshToken)
        } finally {
            store.close()
        }
        syncSettings(c)
    }

    private fun settingsSnapshot(c:Context):JSONObject {
        val p=Alarms.prefs(c)
        return JSONObject()
            .put("time0",p.getString("time0","08:00"))
            .put("time1",p.getString("time1","13:00"))
            .put("time2",p.getString("time2","19:00"))
            .put("gap",p.getInt("gap",10))
            .put("gapEnabled",p.getBoolean("gap_enabled",true))
    }

    private fun syncSettings(c:Context) {
        val prefs=Alarms.prefs(c)
        val local=settingsSnapshot(c)
        val localText=local.toString()
        val previous=prefs.getString("vault_last_settings","") ?: ""
        var localUpdated=prefs.getLong("vault_settings_updated",0L)
        if(localText!=previous) {
            localUpdated=System.currentTimeMillis()
            prefs.edit().putLong("vault_settings_updated",localUpdated).apply()
        }
        val path="users/"+enc(uid)+"/apps/medtime/settings/main"
        val url=docUrl(path)
        var remote:JSONObject?=null
        try {
            val doc=request(url,"GET",null,token())
            val raw=doc.optJSONObject("fields")?.optJSONObject("payload")?.optString("stringValue")
            if(!raw.isNullOrBlank()) remote=JSONObject(raw)
        } catch(e:Exception) {
            if(!(e.message ?: "").contains("HTTP 404")) throw e
        }
        val remoteUpdated=remote?.optLong("updatedAt",0L) ?: 0L
        if(remote!=null && remoteUpdated>localUpdated) {
            prefs.edit()
                .putString("time0",remote.optString("time0","08:00"))
                .putString("time1",remote.optString("time1","13:00"))
                .putString("time2",remote.optString("time2","19:00"))
                .putInt("gap",remote.optInt("gap",10).coerceIn(1,120))
                .putBoolean("gap_enabled",remote.optBoolean("gapEnabled",true))
                .putLong("vault_settings_updated",remoteUpdated)
                .putString("vault_last_settings",settingsSnapshot(c).toString())
                .apply()
        } else {
            val payload=JSONObject(local.toString()).put("updatedAt",if(localUpdated>0) localUpdated else System.currentTimeMillis())
            request(url+"?updateMask.fieldPaths=payload","PATCH",
                JSONObject().put("fields",JSONObject().put("payload",JSONObject().put("stringValue",payload.toString()))),token())
            prefs.edit().putLong("vault_settings_updated",payload.getLong("updatedAt"))
                .putString("vault_last_settings",localText).apply()
        }
    }

    private fun readRemote():JSONArray {
        val out=JSONArray()
        val j=request(docUrl(collection())+"?pageSize=1000","GET",null,token())
        val docs=j.optJSONArray("documents") ?: return out
        for(i in 0 until docs.length()) {
            try {
                val raw=docs.getJSONObject(i).getJSONObject("fields").getJSONObject("payload").getString("stringValue")
                out.put(JSONObject(raw))
            } catch(_:Exception) {}
        }
        return out
    }

    private fun syncHistory(c:Context,store:Store) {
        val remote=readRemoteCollection("history")
        val local=store.exportHistoryForVault()
        val cutoff=System.currentTimeMillis()-6L*24L*60L*60L*1000L
        val merged=LinkedHashMap<String,JSONObject>()
        for(i in 0 until remote.length()) {
            val item=remote.optJSONObject(i) ?: continue
            val id=historyId(item)
            if(item.optLong("eventAt",0L)>=cutoff) merged[id]=item
        }
        for(i in 0 until local.length()) {
            val item=local.getJSONObject(i)
            val id=historyId(item)
            val old=merged[id]
            if(old!=null) {
                item.put("eventAt",maxOf(item.optLong("eventAt"),old.optLong("eventAt")))
            }
            merged[id]=item
        }
        val all=JSONArray()
        merged.values.forEach { all.put(it) }
        store.mergeHistoryFromVault(all)
        val finalItems=store.exportHistoryForVault()
        val keep=HashSet<String>()
        for(i in 0 until finalItems.length()) {
            val item=finalItems.getJSONObject(i)
            val id=historyId(item);keep.add(id)
            val path=collection("history")+"/"+enc(id)
            val body=JSONObject().put("fields",JSONObject().put("payload",JSONObject().put("stringValue",item.toString())))
            request(docUrl(path)+"?updateMask.fieldPaths=payload","PATCH",body,token())
        }
        for(i in 0 until remote.length()) {
            val item=remote.optJSONObject(i) ?: continue
            val docId=item.optString("__docId")
            if(docId.isNotBlank() && !keep.contains(historyId(item))) {
                request(docUrl(collection("history")+"/"+enc(docId)),"DELETE",null,token())
            }
        }
    }

    private fun syncPhotos(c:Context,store:Store) {
        val remote=readRemoteCollection("photos")
        val remoteById=HashMap<String,JSONObject>()
        for(i in 0 until remote.length()) {
            val item=remote.optJSONObject(i) ?: continue
            val id=item.optString("medicineSyncId","")
            if(id.isNotBlank()) {
                val old=remoteById[id]
                if(old==null || item.optLong("updatedAt",0L)>=old.optLong("updatedAt",0L)) remoteById[id]=item
            }
        }
        val local=store.exportPhotosForVault()
        val merged=JSONArray()
        for(i in 0 until local.length()) {
            val item=local.getJSONObject(i)
            val id=item.optString("medicineSyncId","")
            val cloud=remoteById[id]
            val localUpdated=item.optLong("updatedAt",0L)
            val cloudUpdated=cloud?.optLong("updatedAt",0L) ?: -1L
            val cloudHasPhoto=cloud!=null && !cloud.optBoolean("imageDeleted") && cloud.has("imageBase64")
            val useCloud=cloud!=null && (cloudUpdated>localUpdated ||
                (cloudUpdated==localUpdated && item.optBoolean("imageDeleted") && cloudHasPhoto))
            merged.put(if(useCloud) cloud else item)
        }
        store.mergePhotosFromVault(merged)
        val finalItems=store.exportPhotosForVault()
        for(i in 0 until finalItems.length()) {
            val item=finalItems.getJSONObject(i)
            val id=item.optString("medicineSyncId","")
            if(id.isBlank()) continue
            val path=collection("photos")+"/"+enc(id)
            val body=JSONObject().put("fields",JSONObject().put(
                "payload",JSONObject().put("stringValue",item.toString())
            ))
            request(docUrl(path)+"?updateMask.fieldPaths=payload","PATCH",body,token())
        }
    }

    private fun historyId(j:JSONObject):String {
        val raw=listOf(j.optString("medicineSyncId"),j.optInt("slot").toString(),j.optString("day"),j.optString("status")).joinToString("|")
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return "h_"+Base64.encodeToString(digest,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING).take(32)
    }

    private fun readRemoteCollection(name:String):JSONArray {
        val out=JSONArray()
        var page=""
        do {
            val url=docUrl(collection(name))+"?pageSize=1000"+(if(page.isBlank()) "" else "&pageToken="+enc(page))
            val j=request(url,"GET",null,token())
            val docs=j.optJSONArray("documents") ?: JSONArray()
            for(i in 0 until docs.length()) {
                val d=docs.optJSONObject(i) ?: continue
                try {
                    val raw=d.getJSONObject("fields").getJSONObject("payload").getString("stringValue")
                    out.put(JSONObject(raw).put("__docId",d.optString("name").substringAfterLast("/")))
                } catch(_:Exception) {}
            }
            page=j.optString("nextPageToken","")
        } while(page.isNotBlank())
        return out
    }

    private fun collection(name:String="medicines")="users/"+enc(uid)+"/apps/medtime/"+name
    private fun docUrl(path:String)="https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents/$path"
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8").replace("+","%20")

    private fun request(url:String,method:String,body:Any?,bearer:String?):JSONObject {
        val conn=URL(url).openConnection() as HttpURLConnection
        conn.requestMethod=method;conn.connectTimeout=20000;conn.readTimeout=25000
        conn.setRequestProperty("Accept","application/json")
        if(bearer!=null) conn.setRequestProperty("Authorization","Bearer $bearer")
        if(body!=null) {
            conn.doOutput=true;conn.setRequestProperty("Content-Type",if(body is String) "application/x-www-form-urlencoded" else "application/json")
            conn.outputStream.use { it.write(if(body is String) body.toByteArray() else body.toString().toByteArray()) }
        }
        val code=conn.responseCode
        val stream=if(code in 200..299) conn.inputStream else conn.errorStream
        val text=stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        conn.disconnect()
        if(code !in 200..299) throw IllegalStateException("Vault sync HTTP $code: "+text.take(160))
        return if(text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun localKey():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KEY_ALIAS,null) as? SecretKey)?.let{return it}
        val gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(KEY_ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }
    private fun saveRefresh(c:Context,value:String) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,localKey())
        val encrypted=cipher.doFinal(value.toByteArray())
        c.getSharedPreferences(PREFS,0).edit()
            .putString("refresh_enc",Base64.encodeToString(encrypted,Base64.NO_WRAP))
            .putString("refresh_iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)).apply()
    }
    private fun loadRefresh(c:Context):String? {
        val p=c.getSharedPreferences(PREFS,0)
        val data=p.getString("refresh_enc",null) ?: return null
        val iv=p.getString("refresh_iv",null) ?: return null
        return try {
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,localKey(),GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data,Base64.NO_WRAP)))
        } catch(_:Exception) { null }
    }
    fun signOut(c:Context) {
        uid="";idToken="";refreshToken="";expiresAt=0
        c.getSharedPreferences(PREFS,0).edit().clear().putString("connection_status","disconnected").apply()
    }
}
