package com.nir8.medtime

import android.app.Activity
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.*

class ImageCropActivity : Activity() {
    private lateinit var cropView: CropCanvasView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra("image_uri")?.let(Uri::parse)
        if (uri == null) { setResult(RESULT_CANCELED); finish(); return }
        try {
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,bounds)}
                ?: throw IllegalArgumentException("Could not read photo")
            if(bounds.outWidth<=0 || bounds.outHeight<=0) throw IllegalArgumentException("Unsupported image")
            var sample=1
            while(bounds.outWidth/sample>2048 || bounds.outHeight/sample>2048) sample*=2
            val options=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888}
            val source=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}
                ?: throw IllegalArgumentException("Could not decode photo")
            val oriented = applyExifOrientation(source, uri)
            cropView = CropCanvasView(this, oriented)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open this photo: ${e.message}", Toast.LENGTH_LONG).show()
            setResult(RESULT_CANCELED); finish(); return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 16)
            setBackgroundColor(Color.rgb(245,247,243))
        }
        root.addView(TextView(this).apply {
            text = "Crop and straighten"
            textSize = 21f; setTextColor(Color.rgb(24,59,50)); setPadding(4,8,4,10)
        })
        root.addView(TextView(this).apply {
            text = "Drag inside the frame to move it. Drag a corner to resize."
            textSize = 13f; setTextColor(Color.DKGRAY); setPadding(4,0,4,8)
        })
        root.addView(cropView, LinearLayout.LayoutParams(-1, 0, 1f))
        val angleLabel = TextView(this).apply { text = "Straighten: 0°"; textSize=14f; setTextColor(Color.DKGRAY) }
        root.addView(angleLabel)
        val slider = SeekBar(this).apply { max=300; progress=150 }
        slider.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val a=(p-150)/10f; cropView.setAngle(a); angleLabel.text="Straighten: ${"%.1f".format(a)}°"
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(slider)
        val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=android.view.Gravity.CENTER }
        val auto=Button(this).apply { text="Auto straighten"; setOnClickListener {
            try {
                isEnabled=false
                val a=cropView.estimateStraighten()
                slider.progress=((a*10f)+150).roundToInt().coerceIn(0,300)
                Toast.makeText(this@ImageCropActivity, "Suggested angle: ${"%.1f".format(a)}° — check the preview.", Toast.LENGTH_SHORT).show()
            } catch(e:Exception) {
                Toast.makeText(this@ImageCropActivity, "Auto straighten could not analyse this photo. Use the slider instead.", Toast.LENGTH_LONG).show()
            } finally { isEnabled=true }
        } }
        val reset=Button(this).apply { text="Reset"; setOnClickListener { slider.progress=150; cropView.resetCrop() } }
        row.addView(auto, LinearLayout.LayoutParams(0,-2,1f)); row.addView(reset, LinearLayout.LayoutParams(0,-2,1f))
        root.addView(row)
        val bottom=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        bottom.addView(Button(this).apply { text="Cancel"; setOnClickListener { setResult(RESULT_CANCELED); finish() } }, LinearLayout.LayoutParams(0,-2,1f))
        bottom.addView(Button(this).apply { text="Save crop"; setOnClickListener { saveCrop() } }, LinearLayout.LayoutParams(0,-2,1f))
        root.addView(bottom)
        setContentView(root)
    }

    private fun applyExifOrientation(bitmap: Bitmap, uri: Uri): Bitmap {
        return try {
            val exif = contentResolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return bitmap
            val rotation = when(exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0f
                else -> 0f
            }
            if(rotation==0f) bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,Matrix().apply{postRotate(rotation)},true)
                .also { if(it!==bitmap) bitmap.recycle() }
        } catch(_:Exception) { bitmap }
    }

    override fun onDestroy() {
        if(::cropView.isInitialized) cropView.releaseBitmaps()
        super.onDestroy()
    }

    private fun saveCrop() {
        try {
            val result=cropView.croppedBitmap()
            val dir=File(filesDir,"medicine_photos").apply { mkdirs() }
            val file=File(dir,"medicine_edit_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { result.compress(Bitmap.CompressFormat.JPEG,94,it) }
            result.recycle()
            setResult(RESULT_OK, intent.putExtra("edited_uri",Uri.fromFile(file).toString()))
            finish()
        } catch(e:Exception) {
            Toast.makeText(this,"Could not crop photo: ${e.message}",Toast.LENGTH_LONG).show()
        }
    }
}

private class CropCanvasView(context: android.content.Context, private val original: Bitmap) : View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var angle=0f
    private var rotated=original
    private var imageRect=RectF()
    private var crop=RectF()
    private var matrix=Matrix()
    private var mode=0
    private var lastX=0f; private var lastY=0f
    private val handle=42f
    private val minCrop=48f

    fun setAngle(value:Float) {
        if(kotlin.math.abs(value-angle)<0.05f) return
        val next=Bitmap.createBitmap(original,0,0,original.width,original.height,Matrix().apply{postRotate(value)},true)
        if(rotated!==original) rotated.recycle()
        rotated=next
        angle=value
        crop=RectF()
        invalidate()
    }
    fun resetCrop() { setAngle(0f); invalidate() }

    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(232,237,232))
        val scale=min(width.toFloat()/rotated.width,height.toFloat()/rotated.height)
        val w=rotated.width*scale; val h=rotated.height*scale
        imageRect=RectF((width-w)/2f,(height-h)/2f,(width+w)/2f,(height+h)/2f)
        matrix=Matrix().apply { setRectToRect(RectF(0f,0f,rotated.width.toFloat(),rotated.height.toFloat()),imageRect,Matrix.ScaleToFit.FILL) }
        canvas.drawBitmap(rotated,matrix,paint)
        if(crop.isEmpty) crop=RectF(imageRect.left+imageRect.width()*0.08f,imageRect.top+imageRect.height()*0.08f,imageRect.right-imageRect.width()*0.08f,imageRect.bottom-imageRect.height()*0.08f)
        crop.intersect(imageRect)
        val shade=Paint().apply { color=0x99000000.toInt(); style=Paint.Style.FILL }
        val path=Path().apply { fillType=Path.FillType.EVEN_ODD; addRect(0f,0f,width.toFloat(),height.toFloat(),Path.Direction.CW); addRect(crop,Path.Direction.CCW) }
        canvas.drawPath(path,shade)
        val border=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE; style=Paint.Style.STROKE; strokeWidth=3f }
        canvas.drawRect(crop,border)
        val grip=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.WHITE; style=Paint.Style.FILL }
        listOf(crop.left to crop.top,crop.right to crop.top,crop.left to crop.bottom,crop.right to crop.bottom).forEach { (x,y)->canvas.drawCircle(x,y,handle/5f,grip) }
    }

    override fun onTouchEvent(event:MotionEvent):Boolean {
        when(event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX=event.x; lastY=event.y
                mode=when {
                    hypot(event.x-crop.left,event.y-crop.top)<handle -> 1
                    hypot(event.x-crop.right,event.y-crop.top)<handle -> 2
                    hypot(event.x-crop.left,event.y-crop.bottom)<handle -> 3
                    hypot(event.x-crop.right,event.y-crop.bottom)<handle -> 4
                    crop.contains(event.x,event.y) -> 5
                    else -> { crop=RectF(event.x,event.y,event.x+1,event.y+1); 4 }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx=event.x-lastX; val dy=event.y-lastY
                when(mode) {
                    1 -> { crop.left=(crop.left+dx).coerceIn(imageRect.left,crop.right-minCrop); crop.top=(crop.top+dy).coerceIn(imageRect.top,crop.bottom-minCrop) }
                    2 -> { crop.right=(crop.right+dx).coerceIn(crop.left+minCrop,imageRect.right); crop.top=(crop.top+dy).coerceIn(imageRect.top,crop.bottom-minCrop) }
                    3 -> { crop.left=(crop.left+dx).coerceIn(imageRect.left,crop.right-minCrop); crop.bottom=(crop.bottom+dy).coerceIn(crop.top+minCrop,imageRect.bottom) }
                    4 -> { crop.right=(crop.right+dx).coerceIn(crop.left+minCrop,imageRect.right); crop.bottom=(crop.bottom+dy).coerceIn(crop.top+minCrop,imageRect.bottom) }
                    5 -> { val x=dx.coerceIn(imageRect.left-crop.left,imageRect.right-crop.right); val y=dy.coerceIn(imageRect.top-crop.top,imageRect.bottom-crop.bottom); crop.offset(x,y) }
                }
                lastX=event.x;lastY=event.y;invalidate();return true
            }
            MotionEvent.ACTION_UP -> { mode=0;performClick();return true }
        }
        return true
    }
    override fun performClick():Boolean { super.performClick(); return true }

    fun croppedBitmap():Bitmap {
        val inv=Matrix(); matrix.invert(inv)
        val points=floatArrayOf(crop.left,crop.top,crop.right,crop.bottom)
        inv.mapPoints(points)
        val l=points[0].roundToInt().coerceIn(0,rotated.width-1)
        val t=points[1].roundToInt().coerceIn(0,rotated.height-1)
        val r=points[2].roundToInt().coerceIn(l+1,rotated.width)
        val b=points[3].roundToInt().coerceIn(t+1,rotated.height)
        return Bitmap.createBitmap(rotated,l,t,r-l,b-t)
    }

    fun estimateStraighten():Float {
        val sample=Bitmap.createScaledBitmap(original,min(480,original.width).coerceAtLeast(1), (original.height.toFloat()*min(1f,480f/original.width)).roundToInt().coerceAtLeast(1),true)
        val w=sample.width; val h=sample.height; val px=IntArray(w*h); sample.getPixels(px,0,w,0,0,w,h); sample.recycle()
        var sumSin=0.0; var sumCos=0.0; var weightSum=0.0
        for(y in 1 until h-1 step 2) for(x in 1 until w-1 step 2) {
            fun gray(i:Int)=((px[i] shr 16 and 255)*0.299+(px[i] shr 8 and 255)*0.587+(px[i] and 255)*0.114)
            val i=y*w+x
            val gx=-gray(i-w-1)+gray(i-w+1)-2*gray(i-1)+2*gray(i+1)-gray(i+w-1)+gray(i+w+1)
            val gy=-gray(i-w-1)-2*gray(i-w)-gray(i-w+1)+gray(i+w-1)+2*gray(i+w)+gray(i+w+1)
            val mag=hypot(gx,gy)
            if(mag<70) continue
            var a=Math.toDegrees(atan2(gy,gx)).toFloat()
            while(a<0f) a+=180f
            while(a>=180f) a-=180f
            if(a in 65f..115f) {
                val deviation=a-90f
                if(abs(deviation)<18f) {
                    val radians=Math.toRadians(deviation.toDouble())
                    sumSin+=sin(radians)*mag;sumCos+=cos(radians)*mag;weightSum+=mag
                }
            }
        }
        if(weightSum<1) return 0f
        val deviation=Math.toDegrees(atan2(sumSin,sumCos)).toFloat()
        return (-deviation).coerceIn(-12f,12f)
    }
    fun releaseBitmaps(){
        if(rotated!==original && !rotated.isRecycled) rotated.recycle()
        if(!original.isRecycled) original.recycle()
    }
}
