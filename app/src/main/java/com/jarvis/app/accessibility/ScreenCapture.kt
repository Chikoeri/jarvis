package com.jarvis.app.accessibility

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream

/**
 * The eyes: MediaProjection screen capture (spec 5.3). Frames are produced directly at the
 * observation size: at most [MAX_LONG_EDGE] px on the long edge, encoded as JPEG quality
 * [JPEG_QUALITY]. All-black frames (what FLAG_SECURE windows produce) are detected explicitly.
 */
class ScreenCapture(private val projection: MediaProjection, screenWidth: Int, screenHeight: Int, densityDpi: Int) {

    companion object {
        const val MAX_LONG_EDGE = 540
        const val JPEG_QUALITY = 50
        private const val BLACK_LUMA = 10

        fun scaledSize(w: Int, h: Int): Pair<Int, Int> {
            val long = maxOf(w, h)
            if (long <= MAX_LONG_EDGE) return w to h
            val f = MAX_LONG_EDGE.toDouble() / long
            return maxOf(1, (w * f).toInt()) to maxOf(1, (h * f).toInt())
        }

        /** True when every sampled pixel is (near) black. */
        fun isAllBlack(pixels: IntArray): Boolean = pixels.all { p ->
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            (r * 299 + g * 587 + b * 114) / 1000 < BLACK_LUMA
        }
    }

    class Frame(val jpeg: ByteArray, val black: Boolean)

    private val thread = HandlerThread("jarvis-capture").also { it.start() }
    private val handler = Handler(thread.looper)
    private val width: Int
    private val height: Int
    private val reader: ImageReader
    private val display: VirtualDisplay
    @Volatile var stopped = false
        private set

    init {
        val (w, h) = scaledSize(screenWidth, screenHeight)
        width = w
        height = h
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopped = true }
        }, handler)
        display = projection.createVirtualDisplay(
            "jarvis-eyes", w, h, densityDpi * w / maxOf(1, screenWidth),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler,
        )
    }

    /** Latest frame, or null when none has been produced yet. */
    fun capture(): Frame? {
        if (stopped) return null
        val image = reader.acquireLatestImage() ?: return null
        try {
            val plane = image.planes[0]
            val rowPadding = plane.rowStride - plane.pixelStride * width
            val padded = Bitmap.createBitmap(width + rowPadding / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            val bmp = if (padded.width != width) Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() } else padded
            val sample = IntArray(64)
            var i = 0
            for (y in 0 until 8) for (x in 0 until 8) {
                sample[i++] = bmp.getPixel((x * 2 + 1) * width / 16, (y * 2 + 1) * height / 16)
            }
            val out = ByteArrayOutputStream(32 * 1024)
            bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            bmp.recycle()
            return Frame(out.toByteArray(), isAllBlack(sample))
        } finally {
            image.close()
        }
    }

    fun release() {
        stopped = true
        runCatching { display.release() }
        runCatching { reader.close() }
        runCatching { projection.stop() }
        thread.quitSafely()
    }
}
