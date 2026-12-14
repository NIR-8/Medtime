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
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()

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
        // Once the full-screen alarm is visible, clear its shade/status-bar entry.
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel((id*10+slot).toInt())
        val name=intent.getStringExtra("name") ?: "Medicine"
        val instruction=intent.getStringExtra("instruction").orEmpty()
        val mealTiming=intent.getStringExtra("mealTiming").orEmpty()
        val image=intent.getStringExtra("image")
        val green=Color.rgb(24,59,50)

        val screen=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(green)
            setPadding(dp(20),dp(12),dp(20),dp(10))
        }
        val scroll=ScrollView(this).apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=false
        }
        val content=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_HORIZONTAL
        }
        content.addView(TextView(this).apply {
            text="MEDTIME  •  RIGHT MEDICINE. RIGHT TIME."
            textSize=12f;setTextColor(Color.rgb(187,213,199));typeface=Typeface.DEFAULT_BOLD
            gravity=Gravity.CENTER
            setPadding(0,dp(4),0,dp(4))
        })
        content.addView(TextView(this).apply {
            text=listOf("MORNING DOSE","AFTERNOON DOSE","EVENING DOSE")[slot]
            textSize=15f;setTextColor(Color.WHITE);gravity=Gravity.CENTER
            setPadding(0,dp(8),0,dp(8))
        })
        if(!image.isNullOrBlank()) {
            val photo=ImageView(this).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                setBackground(GradientDrawable().apply{setColor(Color.WHITE);cornerRadius=dp(12).toFloat()})
                val p=(resources.displayMetrics.widthPixels*0.72f).toInt()
                clipToOutline=true
                layoutParams=LinearLayout.LayoutParams(p,p/2)
                try{setImageURI(Uri.parse(image))}catch(_:Exception){}
            }
            content.addView(photo)
        }
        content.addView(TextView(this).apply {
            text=name;textSize=24f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE);gravity=Gravity.CENTER
            setPadding(0,dp(10),0,dp(6))
        })
        if(mealTiming=="BEFORE_FOOD" || mealTiming=="AFTER_FOOD") content.addView(TextView(this).apply {
            text=if(mealTiming=="BEFORE_FOOD") "BEFORE FOOD" else "AFTER FOOD"
            textSize=16f;typeface=Typeface.DEFAULT_BOLD;setTextColor(Color.rgb(255,220,150));gravity=Gravity.CENTER
            setPadding(0,dp(2),0,dp(10))
        })
        content.addView(TextView(this).apply {
            text=instruction.ifBlank{"Time to take your medicine"}
            textSize=15f;setTextColor(Color.rgb(226,238,231));gravity=Gravity.CENTER
            setPadding(0,0,0,dp(10))
        })
        scroll.addView(content,android.widget.FrameLayout.LayoutParams(-1,-2))
        screen.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))

        val actions=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_HORIZONTAL
            setPadding(0,dp(8),0,0)
        }
        val taken=Button(this).apply {
            text="✓  TAKEN"
            textSize=18f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(green)
            backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(184,226,199))
            minHeight=dp(54)
            setOnClickListener {
                if(id>0) Alarms.afterTaken(this@AlarmScreenActivity,id,slot)
                closeAlarm(id,slot)
            }
        }
        actions.addView(taken,LinearLayout.LayoutParams(-1,dp(54)))
        val pause=Button(this).apply {
            text="Ⅱ  PAUSE"
            textSize=15f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(55,91,78))
            minHeight=dp(50)
            setOnClickListener { pauseAlarm(id,slot,name,"Paused",mealTiming) }
        }
        actions.addView(pause,LinearLayout.LayoutParams(-1,dp(50)).apply{topMargin=dp(8)})
        val remember=Button(this).apply {
            text="REMIND ME LATER"
            textSize=15f;typeface=Typeface.DEFAULT_BOLD
            setTextColor(green)
            backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(226,238,231))
            minHeight=dp(50)
            setOnClickListener { pauseAlarm(id,slot,name,"Remember later",mealTiming) }
        }
        actions.addView(remember,LinearLayout.LayoutParams(-1,dp(50)).apply{topMargin=dp(8)})
        screen.addView(actions,LinearLayout.LayoutParams(-1,-2))
        setContentView(screen)
    }

    private fun pauseAlarm(id:Long,slot:Int,name:String,label:String,mealTiming:String) {
        if(id>0L) {
            sendBroadcast(Intent(this,ReminderActionReceiver::class.java)
                .putExtra("id",id).putExtra("slot",slot).putExtra("name",name).putExtra("label",label).putExtra("mealTiming",mealTiming))
        }
        finish()
    }

    private fun closeAlarm(id:Long,slot:Int) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel((id*10+slot).toInt())
        AlarmAudio.stopIfNoActive(this)
        finish()
    }
}
