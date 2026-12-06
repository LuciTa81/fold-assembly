package dev.markerassembly.glasses

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal class HandImageArea(
    sensorWidth: Int, sensorHeight: Int, val left: Int, val top: Int,
    right: Int, bottom: Int, val rotation: Int
) {
    val cropWidth = right - left
    val cropHeight = bottom - top
    private val swapped = rotation == 90 || rotation == 270
    val fullWidth = if (swapped) sensorHeight else sensorWidth
    val fullHeight = if (swapped) sensorWidth else sensorHeight
    private val cropX = when (rotation) { 90 -> sensorHeight - bottom; 180 -> sensorWidth - right; 270 -> top; else -> left }
    private val cropY = when (rotation) { 90 -> left; 180 -> sensorHeight - bottom; 270 -> sensorWidth - right; else -> top }
    private val scale = minOf(1.0, 352.0 / maxOf(cropWidth, cropHeight))
    val sampleWidth = (cropWidth * scale).roundToInt().coerceAtLeast(1)
    val sampleHeight = (cropHeight * scale).roundToInt().coerceAtLeast(1)
    val outputWidth = if (swapped) sampleHeight else sampleWidth
    val outputHeight = if (swapped) sampleWidth else sampleHeight

    init {
        require(left >= 0 && top >= 0 && right in left + 1..sensorWidth && bottom in top + 1..sensorHeight)
        require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270)
    }

    // BoardTracker sees the entire rotated sensor, including pixels outside ImageProxy.cropRect.
    fun inFullFrame(p: PinchPoint) = p.copy(
        u = (cropX + p.u * (if (swapped) cropHeight else cropWidth)) / fullWidth,
        v = (cropY + p.v * (if (swapped) cropWidth else cropHeight)) / fullHeight)
}

internal class HandYuvPlane {
    lateinit var bytes: ByteArray
        private set
    var rowStride = 0
        private set
    var pixelStride = 0
        private set

    fun copy(buffer: ByteBuffer, row: Int, pixel: Int, width: Int, height: Int) {
        val length = (height - 1) * row + (width - 1) * pixel + 1
        require(row > 0 && pixel > 0 && buffer.remaining() >= length)
        if (!::bytes.isInitialized || bytes.size < length) bytes = ByteArray(length)
        buffer.duplicate().get(bytes, 0, length)
        rowStride = row
        pixelStride = pixel
    }
}

internal class HandCameraFrame {
    val planes = Array(3) { HandYuvPlane() }
    private var pixels = IntArray(0)

    /** Only three bulk copies on the camera analyzer. Plane buffers are never retained. */
    fun copy(frame: ImageProxy): HandImageArea {
        require(frame.format == ImageFormat.YUV_420_888)
        val crop = frame.cropRect
        val area = HandImageArea(frame.width, frame.height, crop.left, crop.top, crop.right, crop.bottom,
            frame.imageInfo.rotationDegrees)
        val sources = frame.planes
        for (i in planes.indices) {
            val src = sources[i]
            val width = if (i == 0) frame.width else (frame.width + 1) / 2
            val height = if (i == 0) frame.height else (frame.height + 1) / 2
            planes[i].copy(src.buffer, src.rowStride, src.pixelStride, width, height)
        }
        return area
    }

    /** Downsample, convert BT.601 YUV and rotate directly into the small model input. */
    fun argb(a: HandImageArea): IntArray {
        val w = a.sampleWidth
        val h = a.sampleHeight
        if (pixels.size != w*h) pixels = IntArray(w*h)
        val (luma, cb, cr) = planes
        val xs = IntArray(w) { a.left + (2*it + 1) * a.cropWidth / (2*w) }
        val step = when (a.rotation) { 90 -> h; 180 -> -1; 270 -> -h; else -> 1 }
        for (y in 0 until h) {
            val sy = a.top + (2*y + 1) * a.cropHeight / (2*h)
            val lumaRow = sy * luma.rowStride
            val cbRow = (sy / 2) * cb.rowStride
            val crRow = (sy / 2) * cr.rowStride
            var out = when (a.rotation) { 90 -> h-1-y; 180 -> w*h-1-y*w; 270 -> (w-1)*h+y; else -> y*w }
            for (sx in xs) {
                val y8 = luma.bytes[lumaRow + sx * luma.pixelStride].toInt() and 255
                val u = (cb.bytes[cbRow + (sx / 2) * cb.pixelStride].toInt() and 255) - 128
                val v = (cr.bytes[crRow + (sx / 2) * cr.pixelStride].toInt() and 255) - 128
                val c = 298 * (y8 - 16).coerceAtLeast(0) + 128
                val r = ((c + 409*v) shr 8).coerceIn(0, 255)
                val g = ((c - 100*u - 208*v) shr 8).coerceIn(0, 255)
                val b = ((c + 516*u) shr 8).coerceIn(0, 255)
                pixels[out] = (255 shl 24) or (r shl 16) or (g shl 8) or b
                out += step
            }
        }
        return pixels
    }
}
