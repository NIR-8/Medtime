package com.nir8.medtime

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.View
import android.view.Surface
import android.view.TextureView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.Arrays

/** In-app medicine photo capture: torch remains enabled while preview is active. */
class CameraActivity : Activity() {
    private lateinit var preview: TextureView
    private lateinit var root: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var captureButton: Button
    private var reviewOverlay: View?=null
    private var capturedFile: File?=null
    private var camera: CameraDevice?=null
    private var session: CameraCaptureSession?=null
    private var reader: ImageReader?=null
    private var thread: HandlerThread?=null
    private var handler: Handler?=null
    private var cameraId: String?=null
    private var flashAvailable=false
    private var jpegRotation=90
    private var capturing=false
    @Volatile private var resumed=false

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.statusBarColor=Color.BLACK
        window.navigationBarColor=Color.BLACK
        root=FrameLayout(this).apply{setBackgroundColor(Color.BLACK)}
        preview=TextureView(this)
        root.addView(preview,FrameLayout.LayoutParams(-1,-1))
        root.addView(AlignmentGuide(this),FrameLayout.LayoutParams(-1,-1))
        controls=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(dp(18),dp(14),dp(18),dp(20));setBackgroundColor(0xCC101B17.toInt())}
        controls.addView(TextView(this).apply{text="Keep the full medicine strip inside the horizontal frame";textSize=14f;setTextColor(Color.WHITE);gravity=Gravity.CENTER})
        captureButton=Button(this).apply{
            text="CAPTURE PHOTO"
            isAllCaps=false
            textSize=16f
            isEnabled=false
            contentDescription="Capture medicine photo"
            setOnClickListener{capture()}
            background=android.graphics.drawable.GradientDrawable().apply{
                setColor(0xFF26745A.toInt());cornerRadius=dp(14).toFloat()
            }
            setTextColor(Color.WHITE)
            elevation=dp(4).toFloat()
        }
        controls.addView(captureButton,LinearLayout.LayoutParams(-1,dp(58)).apply{topMargin=dp(14)})
        controls.addView(Button(this).apply{text="Cancel";isAllCaps=false;setOnClickListener{setResult(RESULT_CANCELED);finish()}},LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(6)})
        root.addView(controls,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        setContentView(root)
        preview.surfaceTextureListener=object:TextureView.SurfaceTextureListener{
            override fun onSurfaceTextureAvailable(surface:SurfaceTexture,width:Int,height:Int){openCamera()}
            override fun onSurfaceTextureSizeChanged(surface:SurfaceTexture,width:Int,height:Int){}
            override fun onSurfaceTextureDestroyed(surface:SurfaceTexture):Boolean=true
            override fun onSurfaceTextureUpdated(surface:SurfaceTexture){}
        }
    }

    override fun onResume(){
        super.onResume()
        resumed=true
        startThread()
        if(::preview.isInitialized && preview.isAvailable) openCamera()
    }
    override fun onPause(){
        resumed=false
        forceTorchOff()
        closeCamera()
        stopThread()
        super.onPause()
    }
    override fun onDestroy(){
        resumed=false
        forceTorchOff()
        closeCamera()
        capturedFile?.delete()
        capturedFile=null
        super.onDestroy()
    }
    private fun forceTorchOff(){
        val id=cameraId ?: return
        try {
            val manager=getSystemService(Context.CAMERA_SERVICE) as CameraManager
            if(flashAvailable) manager.setTorchMode(id,false)
        } catch(_:Exception) {}
    }
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    private fun startThread(){if(thread==null){thread=HandlerThread("MedTimeCamera").also{it.start()};handler=Handler(thread!!.looper)}}
    private fun stopThread(){thread?.quitSafely();try{thread?.join()}catch(_:InterruptedException){};thread=null;handler=null}

    private fun openCamera(){
        if(isFinishing || capturedFile!=null || camera!=null || !preview.isAvailable) return
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.CAMERA),71);return}
        try{
            val manager=getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cameraId=manager.cameraIdList.firstOrNull{id->manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_BACK} ?: manager.cameraIdList.firstOrNull()
            val id=cameraId ?: throw IllegalStateException("No camera is available")
            val chars=manager.getCameraCharacteristics(id)
            flashAvailable=chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)==true
            val displayDegrees=when(windowManager.defaultDisplay.rotation){Surface.ROTATION_90->90;Surface.ROTATION_180->180;Surface.ROTATION_270->270;else->0}
            val sensorDegrees=chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            jpegRotation=if(chars.get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_FRONT)
                (sensorDegrees+displayDegrees)%360 else (sensorDegrees-displayDegrees+360)%360
            reader=ImageReader.newInstance(1280,960,android.graphics.ImageFormat.JPEG,2).also{imageReader->
                imageReader.setOnImageAvailableListener({source->
                    val image=source.acquireNextImage() ?: return@setOnImageAvailableListener
                    try{
                        val buffer=image.planes[0].buffer
                        val bytes=ByteArray(buffer.remaining());buffer.get(bytes)
                        val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                            ?: throw IllegalStateException("Captured image could not be decoded")
                        val upright=Bitmap.createBitmap(decoded,0,0,decoded.width,decoded.height,Matrix().apply{postRotate(jpegRotation.toFloat())},true)
                        if(upright!==decoded) decoded.recycle()
                        val targetRatio=2.0f
                        val crop=if(upright.width.toFloat()/upright.height>targetRatio) {
                            val cropWidth=(upright.height*targetRatio).toInt().coerceIn(1,upright.width)
                            Bitmap.createBitmap(upright,(upright.width-cropWidth)/2,0,cropWidth,upright.height)
                        } else {
                            val cropHeight=(upright.width/targetRatio).toInt().coerceIn(1,upright.height)
                            Bitmap.createBitmap(upright,0,(upright.height-cropHeight)/2,upright.width,cropHeight)
                        }
                        if(crop!==upright) upright.recycle()
                        val folder=File(filesDir,"medicine_photos").apply{mkdirs()}
                        val file=File(folder,"medicine_camera_${System.currentTimeMillis()}.jpg")
                        FileOutputStream(file).use{crop.compress(Bitmap.CompressFormat.JPEG,92,it)}
                        crop.recycle()
                        capturedFile=file
                        runOnUiThread{showCapturedPhoto(file)}
                    }catch(e:Exception){runOnUiThread{capturing=false;captureButton.isEnabled=true;Toast.makeText(this,"Could not save photo: ${e.message}",Toast.LENGTH_LONG).show()}}
                    finally{image.close()}
                },handler)
            }
            manager.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(device:CameraDevice){
                    if(!resumed || isFinishing){
                        try{device.close()}catch(_:Exception){}
                        forceTorchOff()
                        return
                    }
                    camera=device
                    createPreviewSession()
                }
                override fun onDisconnected(device:CameraDevice){
                    try{device.close()}catch(_:Exception){}
                    if(camera===device) camera=null
                    forceTorchOff()
                }
                override fun onError(device:CameraDevice,error:Int){
                    try{device.close()}catch(_:Exception){}
                    if(camera===device) camera=null
                    forceTorchOff()
                    runOnUiThread{Toast.makeText(this@CameraActivity,"Camera could not start.",Toast.LENGTH_LONG).show();finish()}
                }
            },handler)
        }catch(e:Exception){Toast.makeText(this,"Camera unavailable: ${e.message}",Toast.LENGTH_LONG).show();finish()}
    }

    private fun createPreviewSession(){
        val device=camera ?: return
        val texture=preview.surfaceTexture ?: return
        val output=reader ?: return
        texture.setDefaultBufferSize(1280,960)
        val surface=Surface(texture)
        try{
            device.createCaptureSession(Arrays.asList(surface,output.surface),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(value:CameraCaptureSession){
                    if(!resumed || isFinishing){
                        try{value.close()}catch(_:Exception){}
                        forceTorchOff()
                        return
                    }
                    session=value
                    runOnUiThread { if(capturedFile==null) captureButton.isEnabled=true }
                    try{
                        val request=device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply{
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO)
                            if(flashAvailable) set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_TORCH)
                        }.build()
                        value.setRepeatingRequest(request,null,handler)
                    }catch(e:Exception){Toast.makeText(this@CameraActivity,"Could not start camera preview.",Toast.LENGTH_SHORT).show()}
                }
                override fun onConfigureFailed(value:CameraCaptureSession){Toast.makeText(this@CameraActivity,"Camera preview setup failed.",Toast.LENGTH_SHORT).show()}
            },handler)
        }catch(e:Exception){Toast.makeText(this,"Camera preview failed: ${e.message}",Toast.LENGTH_LONG).show()}
    }

    private fun capture(){
        if(capturing) return
        val device=camera ?: return
        val active=session ?: return
        val output=reader ?: return
        try{
            capturing=true
            captureButton.isEnabled=false
            val request=device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply{
                addTarget(output.surface)
                set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO)
                if(flashAvailable) set(CaptureRequest.FLASH_MODE,CaptureRequest.FLASH_MODE_TORCH)
                set(CaptureRequest.JPEG_ORIENTATION,jpegRotation)
            }.build()
            active.capture(request,object:CameraCaptureSession.CaptureCallback(){
                override fun onCaptureFailed(s:CameraCaptureSession,r:CaptureRequest,f:android.hardware.camera2.CaptureFailure){capturing=false;runOnUiThread{captureButton.isEnabled=true;Toast.makeText(this@CameraActivity,"Photo capture failed. Try again.",Toast.LENGTH_SHORT).show()}}
            },handler)
        }catch(e:Exception){capturing=false;captureButton.isEnabled=true;Toast.makeText(this,"Could not capture photo: ${e.message}",Toast.LENGTH_LONG).show()}
    }

    private fun showCapturedPhoto(file:File) {
        if(isFinishing || !file.exists()) return
        // Stop the live preview and turn the torch off while the user reviews
        // the captured image; Retake will reopen the camera on demand.
        forceTorchOff()
        closeCamera()
        controls.visibility=View.GONE
        val image=ImageView(this).apply {
            setImageBitmap(BitmapFactory.decodeFile(file.absolutePath))
            scaleType=ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            contentDescription="Captured medicine photo preview"
        }
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            setPadding(dp(16),dp(16),dp(16),dp(20))
            setBackgroundColor(0xFF101B17.toInt())
        }
        panel.addView(TextView(this).apply {
            text="Review your medicine photo"
            textSize=18f
            setTextColor(Color.WHITE)
            gravity=Gravity.CENTER
            setPadding(0,0,0,dp(12))
        })
        val actions=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER
        }
        actions.addView(Button(this).apply {
            text="Retake"
            isAllCaps=false
            setOnClickListener {
                file.delete()
                capturedFile=null
                reviewOverlay?.let{root.removeView(it)}
                reviewOverlay=null
                controls.visibility=View.VISIBLE
                capturing=false
                if(camera==null) openCamera() else captureButton.isEnabled=true
            }
        },LinearLayout.LayoutParams(0,dp(52),1f).apply{marginEnd=dp(8)})
        actions.addView(Button(this).apply {
            text="Use this photo"
            isAllCaps=false
            setTextColor(Color.WHITE)
            background=android.graphics.drawable.GradientDrawable().apply{
                setColor(0xFF26745A.toInt());cornerRadius=dp(12).toFloat()
            }
            setOnClickListener {
                capturedFile=null
                setResult(RESULT_OK,Intent().putExtra("image_uri",android.net.Uri.fromFile(file).toString()))
                finish()
            }
        },LinearLayout.LayoutParams(0,dp(52),1f).apply{marginStart=dp(8)})
        panel.addView(actions,LinearLayout.LayoutParams(-1,dp(56)))
        val overlay=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(image,LinearLayout.LayoutParams(-1,0,1f))
            addView(panel,LinearLayout.LayoutParams(-1,-2))
        }
        reviewOverlay=overlay
        root.addView(overlay,FrameLayout.LayoutParams(-1,-1))
    }

    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==71 && grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) openCamera()
        else if(requestCode==71){Toast.makeText(this,"Camera permission is needed to take a medicine photo.",Toast.LENGTH_LONG).show();finish()}
    }

    private fun closeCamera(){
        try{session?.stopRepeating()}catch(_:Exception){}
        try{session?.abortCaptures()}catch(_:Exception){}
        try{session?.close()}catch(_:Exception){}
        session=null
        try{camera?.close()}catch(_:Exception){}
        camera=null
        try{reader?.close()}catch(_:Exception){}
        reader=null
        capturing=false
    }

    private class AlignmentGuide(context:Context):android.view.View(context){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val frameWidth=width*0.86f
            val frameHeight=frameWidth/2f
            val left=(width-frameWidth)/2f;val right=left+frameWidth
            val top=(height-frameHeight)/2f;val bottom=top+frameHeight
            paint.color=0xDFFFFFFF.toInt();paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(2).toFloat()
            canvas.drawRoundRect(RectF(left,top,right,bottom),dp(14).toFloat(),dp(14).toFloat(),paint)
            paint.color=0x99FFFFFF.toInt();paint.strokeWidth=dp(1).toFloat()
            canvas.drawLine((left+right)/2,top,(left+right)/2,bottom,paint)
            canvas.drawLine(left,(top+bottom)/2,right,(top+bottom)/2,paint)
            paint.style=Paint.Style.FILL;paint.textSize=dp(12).toFloat();paint.textAlign=Paint.Align.CENTER
            canvas.drawText("HORIZONTAL MEDICINE STRIP",width/2f,top-dp(12),paint)
        }
        private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    }
}