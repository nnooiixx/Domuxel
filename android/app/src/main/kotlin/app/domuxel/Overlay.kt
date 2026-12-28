package app.domuxel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.Matrix
import android.view.View
import uniffi.domuxel_ffi.PlanPoint
import uniffi.domuxel_ffi.Vec3
import kotlin.math.hypot

/** Reticle and measured lines, drawn over the camera image. */
class Overlay(context: Context) : View(context) {
    /** Home coordinates to the AR frame. */
    var home: FloatArray? = null
    var viewProjection: FloatArray? = null
    var floor = 0.0
    var ceiling: Double? = null
    var corners: List<PlanPoint> = emptyList()
    var closed = false
    var preview: PlanPoint? = null
    var placed: List<List<Vec3>> = emptyList()
    var pending: List<Vec3> = emptyList()
    var ready = false

    /** Set when a detected wall corrected the aim. */
    var magnet = false
    var found: List<Found> = emptyList()

    private val density = resources.displayMetrics.density
    private fun stroke(tint: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint
        strokeWidth = width * density
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private val line = stroke(Color.rgb(255, 159, 41), 4f)
    private val thin = stroke(Color.argb(150, 242, 178, 99), 2f)
    private val item = stroke(Color.rgb(120, 200, 255), 3f)
    private val halo = stroke(Color.argb(120, 0, 0, 0), 6f)
    private val reticle = stroke(Color.WHITE, 3f)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16 * density
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.inter_semibold)
        setShadowLayer(4 * density, 0f, 0f, Color.BLACK)
    }
    private val box = stroke(Color.argb(200, 255, 255, 255), 2f)
    private val matrix = FloatArray(16)
    private val input = FloatArray(4)
    private val a = FloatArray(4)
    private val b = FloatArray(4)

    override fun onDraw(canvas: Canvas) {
        val vp = viewProjection
        val home = home
        if (vp != null && home != null) {
            Matrix.multiplyMM(matrix, 0, vp, 0, home, 0)
            val outline = corners.map { Vec3(it.x, it.y, floor) }
            val next = if (closed) outline.firstOrNull() else preview?.let { Vec3(it.x, it.y, floor) }
            path(canvas, outline + listOfNotNull(next), line, true)
            val top = ceiling
            if (closed && top != null) {
                val high = outline.map { Vec3(it.x, it.y, floor + top) }
                path(canvas, high + high.take(1), thin, false)
                for ((p, q) in outline.zip(high)) segment(canvas, p, q, thin, false)
            }
            for (shape in placed) path(canvas, shape, item, false)
            path(canvas, pending, item, true)
        }
        for (f in found) {
            canvas.drawRoundRect(f.box, 18 * density, 18 * density, box)
            canvas.drawText(french(f.kind), f.box.centerX(), f.box.top - 8 * density, text)
        }
        val x = width / 2f
        val y = height / 2f
        reticle.color = if (ready) Color.rgb(48, 209, 88) else Color.WHITE
        if (magnet) canvas.drawCircle(x, y, 24 * density, reticle)
        for (paint in arrayOf(halo, reticle)) {
            canvas.drawCircle(x, y, 16 * density, paint)
            canvas.drawPoint(x, y, paint)
        }
    }

    private fun path(canvas: Canvas, points: List<Vec3>, paint: Paint, measured: Boolean) {
        for (i in 1 until points.size) segment(canvas, points[i - 1], points[i], paint, measured)
    }

    private fun segment(canvas: Canvas, from: Vec3, to: Vec3, paint: Paint, measured: Boolean) {
        clip(from, a)
        clip(to, b)
        if (a[3] < NEAR && b[3] < NEAR) return
        if (a[3] < NEAR) cut(a, b) else if (b[3] < NEAR) cut(b, a)
        val ax = screenX(a); val ay = screenY(a)
        val bx = screenX(b); val by = screenY(b)
        canvas.drawLine(ax, ay, bx, by, paint)
        val length = hypot(hypot(from.x - to.x, from.y - to.y), from.z - to.z)
        if (measured && length > 0.05) canvas.drawText(metres(length), (ax + bx) / 2, (ay + by) / 2 - 8 * density, text)
    }

    private fun clip(p: Vec3, out: FloatArray) {
        input[0] = p.x.toFloat()
        input[1] = p.y.toFloat()
        input[2] = p.z.toFloat()
        input[3] = 1f
        Matrix.multiplyMV(out, 0, matrix, 0, input, 0)
    }

    /** Moves a point from behind the camera to the near plane. */
    private fun cut(behind: FloatArray, front: FloatArray) {
        val t = (NEAR - behind[3]) / (front[3] - behind[3])
        for (i in 0..3) behind[i] += t * (front[i] - behind[i])
    }

    private fun screenX(p: FloatArray) = (p[0] / p[3] + 1) / 2 * width
    private fun screenY(p: FloatArray) = (1 - p[1] / p[3]) / 2 * height

    private companion object { const val NEAR = 0.05f }
}
