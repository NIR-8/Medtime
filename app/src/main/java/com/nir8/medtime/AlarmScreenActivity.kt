package com.nir8.medtime

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.*

class AlarmScreenActivity:Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(Build.VERSION.SDK_INT>=27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        window.statusBarColor=Color.rgb(24,59,50)
        window.navigationBarColor=Color.rgb(24,59,50)
        val id=intent.getLongExtra("id",-1L)
        val slot=intent.getIntExtra("slot",0).coerceIn(0,2)
        val name=intent.getStringExtra("name") ?: "Medicine"
        val instruction=intent.getStringExtra("instruction").orEmpty()
        val image=intent.getStringExtra("image")
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            setPadding(28,30,28,30)
            setBackgroundColor(Color.rgb(24,59,50))
        }
        root.addView(TextView(this).apply {
            text="MEDTIME  •  MEDICINE REMINDER"
            textSize=13f;setTextColor(Color.rgb(187,213,199));typeface=Typeface.DEFAULT_BOLD
            gravity=Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text=listOf("MORNING DOSE","AFTERNOON DOSE","EVENING DOSE")[slot]
            textSize=16f;setTextColor(Color.WHITE);gravity=Gravity.CENTER
            setPadding(0,28,0,16)
        })
        val photo=ImageView(this).apply {
            scaleType=ImageView.ScaleType.FIT_CENTER
            setBackground(GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=24f})
            val p=(resources.displayMetrics.widthPixels*0.66f).toInt()
            layoutParams=LinearLayout.LayoutParams(p,p)
            if(!image.isNullOrBlank()) try{setImageURI(Uri.parse(image))}catch(_:Exception){}
        }
        root.addView(photo)
        root.addView(TextView(this).apply {
            text=name;textSize=27f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE);gravity=Gravity.CENTER
            setPadding(0,24,0,8)
        })
        root.addView(TextView(this).apply {
            text=instruction.ifBlank{"Time to take your medicine"}
            textSize=16f;setTextColor(Color.rgb(226,238,231));gravity=Gravity.CENTER
        })
        val taken=Button(this).apply {
            text="TAKEN"
            textSize=18f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(24,59,50))
            backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(184,226,199))
            setOnClickListener {
                if(id>0) Alarms.afterTaken(this@AlarmScreenActivity,id,slot)
                stopService(Intent(this@AlarmScreenActivity,AlarmSoundService::class.java))
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel((id*10+slot).toInt())
                finish()
            }
        }
        root.addView(taken,LinearLayout.LayoutParams(-1,58).apply{topMargin=28})
        setContentView(root)
    }
}