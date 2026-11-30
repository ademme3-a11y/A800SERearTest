package com.aldanmaz.a800setest.trap

import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.min

/**
 * Kare farkı ile hareket algılama.
 *
 * Görüntünün parlaklık (Y) düzlemi küçük bir ızgaraya (80x60) indirgenir ve bir önceki
 * kareyle karşılaştırılır. Her hücre, [blockSize]x[blockSize] pikselin ortalamasıdır; büyük blok
 * gürültüyü azaltır (gece modunda işe yarar). Parlaklığı [pixelThreshold]'dan fazla değişen
 * hücrelerin oranı [areaRatio]'yu aşarsa hareket var sayılır.
 */
class MotionDetector(
    private val pixelThreshold: Int,
    private val areaRatio: Double,
    private val blockSize: Int = 2
) {
    private val previous = IntArray(GRID_W * GRID_H)
    private var hasPrevious = false

    /** Son karenin ortalama parlaklığı (0..255). Karanlık tespiti için. */
    @Volatile
    var meanLuma: Double = 128.0
        private set

    /** Bir sonraki karenin referans alınmasını sağlar. */
    fun reset() {
        hasPrevious = false
    }

    /** @return bu kare önceki kareye göre hareket içeriyorsa true */
    fun process(image: ImageProxy): Boolean {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height

        var changed = 0
        var lumaSum = 0L
        for (gy in 0 until GRID_H) {
            val y0 = gy * height / GRID_H
            for (gx in 0 until GRID_W) {
                val x0 = gx * width / GRID_W
                var acc = 0
                var n = 0
                for (by in 0 until blockSize) {
                    val rowBase = min(y0 + by, height - 1) * rowStride
                    for (bx in 0 until blockSize) {
                        val x = min(x0 + bx, width - 1)
                        acc += buffer.get(rowBase + x * pixelStride).toInt() and 0xFF
                        n++
                    }
                }
                val value = acc / n
                val i = gy * GRID_W + gx
                if (hasPrevious && abs(value - previous[i]) > pixelThreshold) changed++
                previous[i] = value
                lumaSum += value
            }
        }
        meanLuma = lumaSum.toDouble() / (GRID_W * GRID_H)

        val first = !hasPrevious
        hasPrevious = true
        if (first) return false
        return changed.toDouble() / (GRID_W * GRID_H) >= areaRatio
    }

    companion object {
        private const val GRID_W = 80
        private const val GRID_H = 60

        /** Hassasiyet 1..10 -> değişen alan oranı (%10 .. %1). */
        fun areaRatioFor(sensitivity: Int): Double = 0.11 - 0.01 * sensitivity.coerceIn(1, 10)

        const val DAY_PIXEL_THRESHOLD = 25
        const val NIGHT_PIXEL_THRESHOLD = 14
        const val DAY_BLOCK = 2
        const val NIGHT_BLOCK = 4

        /** Bu değerin altı "karanlık" sayılır (flaş Oto için). */
        const val DARK_LUMA = 50.0
    }
}
