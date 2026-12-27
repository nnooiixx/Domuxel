package app.domuxel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.Matrix
import android.view.View
import uniffi.domuxel_ffi.PlanPoint
import java.util.Locale
import kotlin.math.hypot

/** Reticle and floor outline, drawn over the camera image. */
class Overlay(context: Context) : View(context) {
    var frame: View3? = null
    var floor = 0.0
    var corners: List<PlanPoint> = emptyList()
    var preview: PlanPoint? = null
    var closed = false

    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(242, 178, 99)
        strokeWidth = 4 * density
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16 * density
        textAlign = Paint.Align.CENTER
        setShadowLayer(4 * density, 0f, 0f, Color.BLACK)
    }
    private val reticle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        setShadowLayer(3 * density, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        canvas.drawCircle(x, y, 14 * density, reticle)
        canvas.drawPoint(x, y, reticle)
        val matrix = frame?.viewProjection ?: return
        val points = corners + if (closed) corners.take(1) else listOfNotNull(preview)
        for ((a, b) in points.zipWithNext()) segment(canvas, matrix, a, b)
    }

    private fun segment(canvas: Canvas, matrix: FloatArray, a: PlanPoint, b: PlanPoint) {
        var p = clip(matrix, a)
        var q = clip(matrix, b)
        if (p[3] < NEAR && q[3] < NEAR) return
        if (p[3] < NEAR) p = cut(p, q) else if (q[3] < NEAR) q = cut(q, p)
        val px = screenX(p); val py = screenY(p)
        val qx = screenX(q); val qy = screenY(q)
        canvas.drawLine(px, py, qx, qy, line)
        val metres = String.format(Locale.FRANCE, "%.2f m", hypot(a.x - b.x, a.y - b.y))
        canvas.drawText(metres, (px + qx) / 2, (py + qy) / 2 - 8 * density, text)
    }

    /** Plan coordinates to clip space. */
    private fun clip(matrix: FloatArray, p: PlanPoint) = FloatArray(4).also {
        Matrix.multiplyMV(it, 0, matrix, 0, floatArrayOf(p.x.toFloat(), floor.toFloat(), -p.y.toFloat(), 1f), 0)
    }

    /** Moves a point from behind the camera to the near plane. */
    private fun cut(behind: FloatArray, front: FloatArray): FloatArray {
        val t = (NEAR - behind[3]) / (front[3] - behind[3])
        return FloatArray(4) { behind[it] + t * (front[it] - behind[it]) }
    }

    private fun screenX(p: FloatArray) = (p[0] / p[3] + 1) / 2 * width
    private fun screenY(p: FloatArray) = (1 - p[1] / p[3]) / 2 * height

    private companion object { const val NEAR = 0.05f }
}
