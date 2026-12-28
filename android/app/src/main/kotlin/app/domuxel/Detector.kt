package app.domuxel

import android.content.Context
import android.graphics.RectF
import android.media.Image
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** An object seen by the camera. [box] is in screen pixels. */
class Found(val kind: String, val score: Float, val box: RectF)

/**
 * Recognises furniture and equipment, entirely on the phone. EfficientDet-Lite
 * (Apache 2.0) was trained on COCO: it does not know radiators, sockets or meters.
 */
class Detector(context: Context, private val onFound: (List<Found>) -> Unit) : AutoCloseable {
    class Raw(val label: Int, val score: Float, val top: Float, val left: Float, val bottom: Float, val right: Float)

    private val worker = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    @Volatile private var next = 0L
    private val model = context.assets.openFd("objects.tflite").use { fd ->
        FileInputStream(fd.fileDescriptor).channel.use {
            it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    }
    private val engine = Interpreter(model, Interpreter.Options().setNumThreads(4))
    val side = engine.getInputTensor(0).shape()[1]
    private val input = ByteBuffer.allocateDirect(side * side * 3).order(ByteOrder.nativeOrder())
    private val results = engine.getOutputTensor(1).shape()[1]

    fun isFree() = !busy.get() && System.nanoTime() > next

    /** Takes ownership of [image]. [screen] holds the image's three corners on the screen. */
    fun submit(image: Image, screen: FloatArray) {
        busy.set(true)
        worker.execute {
            try {
                val w = image.width
                val h = image.height
                image.use { fill(it) }
                val scale = maxOf(w, h).toFloat()
                val found = run().mapNotNull { r ->
                    val kind = KINDS[r.label] ?: return@mapNotNull null
                    if (r.score < 0.45f) return@mapNotNull null
                    // Upright square, back to upright picture, back to sensor pixels, then screen.
                    fun point(x: Float, y: Float): Pair<Float, Float> {
                        val ux = x * scale - (scale - h) / 2
                        val uy = y * scale - (scale - w) / 2
                        val a = uy / w
                        val b = (h - ux) / h
                        return (screen[0] + a * (screen[2] - screen[0]) + b * (screen[4] - screen[0])) to
                            (screen[1] + a * (screen[3] - screen[1]) + b * (screen[5] - screen[1]))
                    }
                    val (x0, y0) = point(r.left, r.top)
                    val (x1, y1) = point(r.right, r.bottom)
                    Found(kind, r.score, RectF(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1)))
                }
                onFound(found)
            } finally {
                next = System.nanoTime() + 180_000_000L // enough to feel live without heating the phone
                busy.set(false)
            }
        }
    }

    /** Runs on an RGB picture already scaled to [side]. */
    fun run(rgb: ByteBuffer = input): List<Raw> {
        rgb.rewind()
        val boxes = Array(1) { Array(results) { FloatArray(4) } }
        val labels = Array(1) { FloatArray(results) }
        val scores = Array(1) { FloatArray(results) }
        val count = FloatArray(1)
        engine.runForMultipleInputsOutputs(arrayOf<Any>(rgb), mapOf<Int, Any>(0 to boxes, 1 to labels, 2 to scores, 3 to count))
        return List(count[0].toInt().coerceIn(0, results)) { i ->
            val b = boxes[0][i]
            Raw(labels[0][i].toInt(), scores[0][i], b[0], b[1], b[2], b[3])
        }
    }

    /** Camera image (YUV, sensor turned by 90 degrees) to an upright RGB square with side bars. */
    private fun fill(image: Image) {
        val w = image.width
        val h = image.height
        val (yp, up, vp) = image.planes
        val ys = yp.buffer
        val us = up.buffer
        val vs = vp.buffer
        val scale = maxOf(w, h).toFloat() / side
        val barX = (maxOf(w, h) - h) / 2
        val barY = (maxOf(w, h) - w) / 2
        input.rewind()
        for (dy in 0 until side) for (dx in 0 until side) {
            val sx = (dy * scale).toInt() - barY
            val sy = h - 1 - ((dx * scale).toInt() - barX)
            if (sx !in 0 until w || sy !in 0 until h) {
                input.put(0).put(0).put(0)
                continue
            }
            val y = (ys.get(sy * yp.rowStride + sx * yp.pixelStride).toInt() and 255).toFloat()
            val c = (sy / 2) * up.rowStride + (sx / 2) * up.pixelStride
            val u = (us.get(c).toInt() and 255) - 128f
            val v = (vs.get(c).toInt() and 255) - 128f
            input.put(byte(y + 1.402f * v)).put(byte(y - 0.344f * u - 0.714f * v)).put(byte(y + 1.772f * u))
        }
    }

    private fun byte(v: Float) = v.toInt().coerceIn(0, 255).toByte()

    override fun close() {
        worker.execute { engine.close() }
        worker.shutdown()
    }

    private companion object {
        /** COCO class to Domuxel kind. */
        val KINDS = mapOf(
            61 to "chair", 62 to "sofa", 63 to "plant", 64 to "bed", 66 to "table", 69 to "toilet",
            71 to "tv", 78 to "oven", 80 to "sink", 81 to "fridge",
        )
    }
}
