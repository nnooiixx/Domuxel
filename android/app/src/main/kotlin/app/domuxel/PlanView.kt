package app.domuxel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import uniffi.domuxel_ffi.AnchorWall
import uniffi.domuxel_ffi.Home
import uniffi.domuxel_ffi.PlanPoint
import uniffi.domuxel_ffi.PlanShape
import uniffi.domuxel_ffi.PlanStyle
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Draws a level's 2D plan, on screen or in a PDF. */
class PlanPainter(home: Home, level: String, private val dark: Boolean) {
    private val shapes: List<PlanShape> = home.plan(level)
    private val rooms = home.rooms().associateBy { it.id }
    val isEmpty get() = shapes.isEmpty()

    fun draw(canvas: Canvas, area: RectF, unit: Float, anchor: AnchorWall? = null) {
        val points = shapes.flatMap { it.points }
        if (points.isEmpty()) return
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val low = points.minOf { it.y }
        val high = points.maxOf { it.y }
        val scale = min(area.width() / (right - left), area.height() / (high - low))
        fun x(p: PlanPoint) = (area.centerX() + (p.x - (left + right) / 2) * scale).toFloat()
        fun y(p: PlanPoint) = (area.centerY() - (p.y - (low + high) / 2) * scale).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        for (style in PlanStyle.entries) for (s in shapes.filter { it.style == style }) {
            path.reset()
            s.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p), y(p)) else path.lineTo(x(p), y(p)) }
            if (s.closed) path.close()
            paint.color = if (style == PlanStyle.PIPE) pipe(s.system) else colour(style)
            paint.strokeWidth = (if (style == PlanStyle.PIPE) 1.6f else 1f) * unit
            paint.style = if (style == PlanStyle.DOOR || style == PlanStyle.PIPE) Paint.Style.STROKE else Paint.Style.FILL
            canvas.drawPath(path, paint)
        }
        val ink = if (dark) Color.WHITE else Color.BLACK
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textAlign = Paint.Align.CENTER }
        for (s in shapes.filter { it.style == PlanStyle.ROOM }) {
            val room = rooms[s.id] ?: continue
            val cx = s.points.map { x(it) }.average().toFloat()
            val cy = s.points.map { y(it) }.average().toFloat()
            val size = s.points.maxOf { x(it) } - s.points.minOf { x(it) }
            text.textSize = 13 * unit
            val name = fit(room.name, text, size * 0.9f)
            canvas.drawText(name, cx, cy, text)
            text.textSize = 11 * unit
            canvas.drawText(squareMetres(room.area), cx, cy + 15 * unit, text)
            text.textSize = 8.5f * unit
            for (i in s.points.indices) dimension(canvas, text, s.points[i], s.points[(i + 1) % s.points.size], ::x, ::y, unit)
        }
        if (anchor != null) for ((name, p) in listOf("A" to anchor.a, "B" to anchor.b)) {
            paint.style = Paint.Style.FILL
            paint.color = ACCENT
            canvas.drawCircle(x(p), y(p), 12 * unit, paint)
            text.color = INK
            text.textSize = 14 * unit
            canvas.drawText(name, x(p), y(p) + 5 * unit, text)
        }
    }

    /** Length of a side, written along it, inside the room. */
    private fun dimension(
        canvas: Canvas, text: Paint, p: PlanPoint, q: PlanPoint,
        x: (PlanPoint) -> Float, y: (PlanPoint) -> Float, unit: Float,
    ) {
        val dx = x(q) - x(p)
        val dy = y(q) - y(p)
        val label = metres(hypot(q.x - p.x, q.y - p.y))
        if (hypot(dx, dy) < text.measureText(label) * 1.3f) return
        var angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        // Outlines are counter-clockwise, so the inside is above the line on screen.
        var shift = -7 * unit
        if (angle > 90f || angle <= -90f) { angle += 180f; shift = 13 * unit }
        canvas.save()
        canvas.rotate(angle, (x(p) + x(q)) / 2, (y(p) + y(q)) / 2)
        canvas.drawText(label, (x(p) + x(q)) / 2, (y(p) + y(q)) / 2 + shift, text)
        canvas.restore()
    }

    private fun fit(name: String, paint: Paint, width: Float): String {
        if (paint.measureText(name) <= width) return name
        val n = paint.breakText(name, true, width - paint.measureText("…"), null)
        return name.take(n) + "…"
    }

    private fun colour(style: PlanStyle) = when (style) {
        PlanStyle.ROOM -> if (dark) CARD else Color.rgb(246, 241, 232)
        PlanStyle.WALL -> if (dark) Color.rgb(226, 220, 208) else Color.rgb(45, 50, 55)
        PlanStyle.GLASS -> Color.rgb(110, 180, 225)
        PlanStyle.DOOR -> Color.rgb(200, 120, 60)
        PlanStyle.FIXTURE -> Color.argb(190, 214, 140, 70)
        PlanStyle.PIPE -> Color.GRAY
    }

    /** Same colours as in 3D. */
    private fun pipe(system: String?) = when (system) {
        "cold_water" -> Color.rgb(38, 115, 242)
        "hot_water" -> Color.rgb(242, 51, 51)
        "waste_water" -> Color.rgb(135, 105, 75)
        "heating" -> Color.rgb(242, 128, 26)
        "electricity" -> Color.rgb(225, 180, 20)
        "gas" -> Color.rgb(170, 185, 25)
        "ventilation" -> Color.rgb(130, 175, 190)
        "data" -> Color.rgb(140, 77, 204)
        else -> Color.GRAY
    }
}

class PlanView(context: Context) : View(context) {
    private var painter: PlanPainter? = null
    private var anchor: AnchorWall? = null
    var insetTop = 0
    var insetBottom = 0

    fun show(home: Home, level: String?, anchor: AnchorWall? = null) {
        painter = level?.let { PlanPainter(home, it, true) }
        this.anchor = anchor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val unit = resources.displayMetrics.density
        val m = 20 * unit
        painter?.draw(canvas, RectF(m, insetTop + m, width - m, height - insetBottom - m), unit, anchor)
    }
}
