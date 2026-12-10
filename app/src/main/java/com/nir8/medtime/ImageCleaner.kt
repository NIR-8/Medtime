package com.nir8.medtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Offline, edge-connected background cleanup. It works best when the medicine
 * is photographed against a plain, contrasting background.
 */
object ImageCleaner {
    fun removeBackground(context: Context, uri: Uri): Uri {
        val source = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalArgumentException("Image could not be opened")
        val scale = min(1.0, 1200.0 / max(source.width, source.height))
        val bitmap = if (scale < 1.0) Bitmap.createScaledBitmap(
            source, (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1), true
        ) else source.copy(Bitmap.Config.ARGB_8888, true)
        source.recycle()
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val corners = intArrayOf(pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1])
        val bg = intArrayOf(
            corners.map { it shr 16 and 255 }.average().toInt(),
            corners.map { it shr 8 and 255 }.average().toInt(),
            corners.map { it and 255 }.average().toInt()
        )
        val visited = BooleanArray(pixels.size)
        val queue = IntArray(pixels.size)
        var head = 0
        var tail = 0
        fun isBackground(index: Int): Boolean {
            val p = pixels[index]
            val dr = (p shr 16 and 255) - bg[0]
            val dg = (p shr 8 and 255) - bg[1]
            val db = (p and 255) - bg[2]
            return dr * dr + dg * dg + db * db <= 75 * 75
        }
        fun enqueue(index: Int) {
            if (!visited[index] && isBackground(index)) {
                visited[index] = true
                queue[tail++] = index
            }
        }
        for (x in 0 until w) { enqueue(x); enqueue((h - 1) * w + x) }
        for (y in 0 until h) { enqueue(y * w); enqueue(y * w + w - 1) }
        while (head < tail) {
            val i = queue[head++]
            pixels[i] = pixels[i] and 0x00FFFFFF
            val x = i % w
            val y = i / w
            if (x > 0) enqueue(i - 1)
            if (x + 1 < w) enqueue(i + 1)
            if (y > 0) enqueue(i - w)
            if (y + 1 < h) enqueue(i + w)
        }
        var left = w; var top = h; var right = -1; var bottom = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (pixels[y * w + x] ushr 24 != 0) {
                left = min(left, x); right = max(right, x)
                top = min(top, y); bottom = max(bottom, y)
            }
        }
        if (right < left || bottom < top) throw IllegalArgumentException("No subject detected")
        val pad = 12
        left = (left - pad).coerceAtLeast(0); top = (top - pad).coerceAtLeast(0)
        right = (right + pad).coerceAtMost(w - 1); bottom = (bottom + pad).coerceAtMost(h - 1)
        val outW = right - left + 1
        val outH = bottom - top + 1
        val cropped = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val out = IntArray(outW * outH)
        for (y in 0 until outH) System.arraycopy(pixels, (top + y) * w + left, out, y * outW, outW)
        cropped.setPixels(out, 0, outW, 0, 0, outW, outH)
        bitmap.recycle()
        val dir = File(context.filesDir, "medicine_photos").apply { mkdirs() }
        val file = File(dir, "medicine_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { cropped.compress(Bitmap.CompressFormat.PNG, 100, it) }
        cropped.recycle()
        return Uri.fromFile(file)
    }
}
