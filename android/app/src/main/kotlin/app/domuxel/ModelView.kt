package app.domuxel

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Colours of the scene, following the light or dark theme. */
class Backdrop(val top: FloatArray, val bottom: FloatArray, val cap: FloatArray)

/**
 * The model on a table: one finger turns, two fingers zoom and move, a tap selects.
 * Soft shadows, ambient occlusion, drawn materials, and a section cut. Frames are
 * drawn only while something moves.
 */
@SuppressLint("ViewConstructor")
class ModelView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private class Model(val data: ByteBuffer, val count: Int, val opaque: Int, val low: FloatArray, val high: FloatArray)

    /** Camera, as shown and as wanted. The first glides towards the second. */
    private class Pose(@Volatile var x: Float, @Volatile var y: Float, @Volatile var z: Float, @Volatile var distance: Float)

    var onTap: (CameraRay) -> Unit = {}
    val glass = Glass(resources.displayMetrics.density)

    @Volatile var backdrop = Backdrop(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f), floatArrayOf(0.17f, 0.18f, 0.2f))
        set(value) { field = value; requestRender() }

    /** Height of the section, from 0 (floor) to 1 (whole model). */
    @Volatile var section = 1f
        set(value) { field = value; requestRender() }

    @Volatile private var waiting: Model? = null
    @Volatile private var shown: Model? = null
    private var framed = false
    private var radius = 5f

    @Volatile private var turn = -2.2f
    @Volatile private var tilt = 0.35f
    @Volatile private var turnSpeed = 0f
    @Volatile private var tiltSpeed = 0f
    @Volatile private var held = false
    @Volatile private var arriving = true
    private val now = Pose(0f, 0f, 0f, 20f)
    private val goal = Pose(0f, 0f, 0f, 20f)
    private var cutNow = 1f
    private var clock = 0L

    @Volatile private var aspect = 0.5f
    private var buffer = 0
    private lateinit var scene: Shader
    private lateinit var shadow: Shader
    private lateinit var ground: Shader
    private lateinit var sky: Shader
    private lateinit var cap: Shader
    private lateinit var occlusion: Shader
    private lateinit var compose: Shader
    private var shadowMap = 0
    private var shadowFrame = 0
    private var smooth = 0
    private val stores = IntArray(2)
    private var flat = 0
    private var flatColor = 0
    private var flatDepth = 0
    private var shades: List<Target> = emptyList()

    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val camera = FloatArray(16)
    private val sunView = FloatArray(16)

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var fingers = 0
    private var lastTime = 0L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            goal.distance = (goal.distance / d.scaleFactor).coerceIn(radius * 0.7f, radius * 14f)
            return true
        }
    })

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(PlainConfig)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Eleven floats per vertex, opaque triangles first. The camera moves only if [frame] is set. */
    fun show(bytes: ByteArray, frame: Boolean) {
        val data = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        data.put(bytes).position(0)
        val count = bytes.size / STRIDE
        val low = FloatArray(3) { Float.MAX_VALUE }
        val high = FloatArray(3) { -Float.MAX_VALUE }
        var solid = 0
        for (i in 0 until count) {
            for (a in 0..2) {
                val v = data.getFloat(i * STRIDE + a * 4)
                low[a] = min(low[a], v)
                high[a] = max(high[a], v)
            }
            if (data.getFloat(i * STRIDE + 36) >= 1f) solid++
        }
        waiting = Model(data, count, solid, low, high)
        if (count > 0 && (frame || !framed)) {
            goal.x = (low[0] + high[0]) / 2
            goal.y = (low[1] + high[1]) / 2
            goal.z = (low[2] + high[2]) / 2
            radius = Matrix.length(high[0] - low[0], high[1] - low[1], high[2] - low[2]) / 2
            goal.distance = radius * 1.02f / (HALF * min(aspect, 1f))
            if (!framed) {
                now.x = goal.x; now.y = goal.y; now.z = goal.z
                now.distance = goal.distance * 1.5f
            }
            framed = true
        }
        requestRender()
    }

    private fun forward() = floatArrayOf(-cos(tilt) * cos(turn), -cos(tilt) * sin(turn), -sin(tilt))
    private fun right() = floatArrayOf(-sin(turn), cos(turn), 0f)
    private fun up() = floatArrayOf(-sin(tilt) * cos(turn), -sin(tilt) * sin(turn), cos(tilt))
    private fun eye(): FloatArray {
        val f = forward()
        return floatArrayOf(now.x - f[0] * now.distance, now.y - f[1] * now.distance, now.z - f[2] * now.distance)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        var x = 0f
        var y = 0f
        for (i in 0 until event.pointerCount) {
            x += event.getX(i) / event.pointerCount
            y += event.getY(i) / event.pointerCount
        }
        val seconds = max((event.eventTime - lastTime) / 1000f, 0.004f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x; downY = y; fingers = 1
                held = true; arriving = false
                turnSpeed = 0f; tiltSpeed = 0f
            }
            MotionEvent.ACTION_POINTER_DOWN -> fingers = 2
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1 && fingers == 1) {
                val dx = -(x - lastX) * TURN
                val dy = (y - lastY) * TURN
                turn += dx
                tilt = (tilt + dy).coerceIn(LOW, HIGH)
                // Smoothed speed, to keep gliding once released.
                turnSpeed = turnSpeed * 0.6f + dx / seconds * 0.4f
                tiltSpeed = tiltSpeed * 0.6f + dy / seconds * 0.4f
            } else if (event.pointerCount >= 2) {
                val scale = 2 * now.distance * HALF / height
                val r = right()
                val u = up()
                goal.x += -r[0] * (x - lastX) * scale + u[0] * (y - lastY) * scale
                goal.y += -r[1] * (x - lastX) * scale + u[1] * (y - lastY) * scale
                goal.z += u[2] * (y - lastY) * scale
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                held = false
                if (event.eventTime - lastTime > 60) { turnSpeed = 0f; tiltSpeed = 0f }
                val still = abs(x - downX) < slop && abs(y - downY) < slop
                if (event.actionMasked == MotionEvent.ACTION_UP && fingers == 1 && still) {
                    turnSpeed = 0f; tiltSpeed = 0f
                    onTap(rayAt(x, y))
                }
            }
        }
        lastX = x
        lastY = y
        lastTime = event.eventTime
        requestRender()
        return true
    }

    private fun rayAt(x: Float, y: Float): CameraRay {
        val sx = (2 * x / width - 1) * HALF * width / height
        val sy = (1 - 2 * y / height) * HALF
        val e = eye()
        val f = forward()
        val r = right()
        val u = up()
        fun vec(at: (Int) -> Float) = Vec3(at(0).toDouble(), at(1).toDouble(), at(2).toDouble())
        return CameraRay(vec { e[it] }, vec { f[it] + r[it] * sx + u[it] * sy })
    }

    /** Height above which nothing is drawn, for picking. */
    fun cutHeight(): Double? = shown?.takeIf { section < 0.995f }?.let { (it.low[2] + (it.high[2] - it.low[2]) * section).toDouble() }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        scene = Shader(context, "scene.vert", "scene.frag")
        shadow = Shader(context, "shadow.vert", "shadow.frag")
        ground = Shader(context, "ground.vert", "ground.frag")
        sky = Shader(context, "screen.vert", "sky.frag")
        cap = Shader(context, "ground.vert", "cap.frag")
        occlusion = Shader(context, "screen.vert", "occlusion.frag")
        compose = Shader(context, "screen.vert", "compose.frag")
        glass.create(context)
        shades = emptyList()
        smooth = 0
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        buffer = ids[0]
        // The graphics context may have been lost: send the current model again.
        if (waiting == null) waiting = shown
        shadowMap = Target.texture(
            GLES30.GL_DEPTH_COMPONENT24, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, SHADOW, SHADOW, GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        shadowFrame = Target.framebuffer { Target.attach(GLES30.GL_DEPTH_ATTACHMENT, shadowMap) }
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val before = min(aspect, 1f)
        aspect = width.toFloat() / max(height, 1)
        goal.distance *= before / min(aspect, 1f)
        glass.resize(width, height)
        if (smooth != 0) {
            GLES30.glDeleteFramebuffers(2, intArrayOf(smooth, flat), 0)
            GLES30.glDeleteRenderbuffers(2, stores, 0)
            GLES30.glDeleteTextures(2, intArrayOf(flatColor, flatDepth), 0)
            shades.forEach { it.delete() }
        }
        GLES30.glGenRenderbuffers(2, stores, 0)
        smooth = Target.framebuffer {
            val points = listOf(
                GLES30.GL_COLOR_ATTACHMENT0 to GLES30.GL_RGBA8,
                GLES30.GL_DEPTH_STENCIL_ATTACHMENT to GLES30.GL_DEPTH24_STENCIL8,
            )
            points.forEachIndexed { i, (point, format) ->
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, stores[i])
                GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, 4, format, width, height)
                GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, point, GLES30.GL_RENDERBUFFER, stores[i])
            }
        }
        flatColor = Target.texture(GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, width, height, GLES30.GL_LINEAR)
        flatDepth = Target.texture(
            GLES30.GL_DEPTH24_STENCIL8, GLES30.GL_DEPTH_STENCIL, GLES30.GL_UNSIGNED_INT_24_8, width, height, GLES30.GL_NEAREST,
        )
        flat = Target.framebuffer {
            Target.attach(GLES30.GL_COLOR_ATTACHMENT0, flatColor)
            Target.attach(GLES30.GL_DEPTH_STENCIL_ATTACHMENT, flatDepth)
        }
        shades = List(3) { Target(max(width / 2, 1), max(height / 2, 1)) }
    }

    /** Moves the camera by one frame. Returns true while it is still moving. */
    private fun glide(): Boolean {
        val time = System.nanoTime()
        val dt = if (clock == 0L) 0.016f else min((time - clock) / 1e9f, 0.05f)
        val ease = 1 - exp(-dt * 11f)
        now.x += (goal.x - now.x) * ease
        now.y += (goal.y - now.y) * ease
        now.z += (goal.z - now.z) * ease
        now.distance += (goal.distance - now.distance) * (if (arriving) 1 - exp(-dt * 3.2f) else ease)
        cutNow += (section - cutNow) * (1 - exp(-dt * 16f))
        if (arriving) {
            val e = 1 - exp(-dt * 3.2f)
            turn += (START_TURN - turn) * e
            tilt += (START_TILT - tilt) * e
            if (abs(START_TURN - turn) < 0.002f) arriving = false
        }
        if (!held) {
            turn += turnSpeed * dt
            tilt = (tilt + tiltSpeed * dt).coerceIn(LOW, HIGH)
            val drag = exp(-dt * 4.2f)
            turnSpeed *= drag
            tiltSpeed *= drag
        }
        val far = abs(goal.x - now.x) + abs(goal.y - now.y) + abs(goal.z - now.z) + abs(goal.distance - now.distance)
        val moving = arriving || far > radius * 0.001f || abs(section - cutNow) > 0.0005f ||
            (!held && abs(turnSpeed) + abs(tiltSpeed) > 0.01f)
        clock = if (moving) time else 0L
        return moving
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        waiting?.let {
            waiting = null
            it.data.position(0)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, it.count * STRIDE, it.data, GLES30.GL_STATIC_DRAW)
            shown = it
        }
        val moving = glide()
        val model = shown
        val back = backdrop
        if (model == null || model.count == 0) {
            glass.picture.bind()
            drawSky(back)
        } else {
            draw(model, back)
        }
        glass.present()
        if (moving) requestRender()
    }

    private var probes = 0
    private fun probe(step: String, pixels: Boolean) {
        if (probes > 1) return
        report(step)
        if (!pixels) return
        val b = ByteBuffer.allocateDirect(4)
        GLES30.glReadPixels(200, 200, 1, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, b)
        android.util.Log.w("Domuxel", "$step pixel ${b.get(0).toInt() and 255} ${b.get(1).toInt() and 255} ${b.get(2).toInt() and 255} ${b.get(3).toInt() and 255}")
    }

    private fun drawSky(back: Backdrop) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        sky.use().rgb("top", back.top).rgb("bottom", back.bottom)
        fullScreen()
    }

    private fun draw(model: Model, back: Backdrop) {
        attribute(0, 3, 0)
        attribute(1, 3, 12)
        attribute(2, 4, 24)
        attribute(3, 1, 40)
        val (low, high) = model.low to model.high
        val span = FloatArray(3) { (high[it] - low[it]) / 2 }
        val middle = FloatArray(3) { low[it] + span[it] }
        val size = sqrt(span[0] * span[0] + span[1] * span[1] + span[2] * span[2])
        val whole = cutNow > 0.995f
        val cut = if (whole) 1e6f else low[2] + (high[2] - low[2]) * cutNow
        val e = eye()
        val near = max(now.distance - size * 2.4f, 0.1f)
        val far = now.distance + size * 7f
        Matrix.setLookAtM(view, 0, e[0], e[1], e[2], now.x, now.y, now.z, 0f, 0f, 1f)
        Matrix.perspectiveM(projection, 0, FOV, aspect, near, far)
        Matrix.multiplyMM(camera, 0, projection, 0, view, 0)
        lightFrom(middle, size)
        val width = glass.picture.width
        val height = glass.picture.height

        // 1. What the sun sees.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFrame)
        GLES30.glViewport(0, 0, SHADOW, SHADOW)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        shadow.use().matrix("sunView", sunView).set("cut", cut)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, model.opaque)

        probe("shadow", false)
        // 2. The scene, with smooth edges.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, smooth)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)
        probe("clear", false)
        drawSky(back)
        probe("sky", false)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        bind(0, shadowMap)
        scene.use().matrix("camera", camera).matrix("sunView", sunView).rgb("eye", e).rgb("sun", SUN)
            .rgb("accent", ACCENT_RGB).set("cut", cut).set("shadows", 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, model.opaque)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        if (!whole) fillSection(model, back, middle, size, cut)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ZERO, GLES30.GL_ONE)
        GLES30.glDepthMask(false)
        ground.use().matrix("camera", camera).matrix("sunView", sunView).set("shadows", 0)
            .set("disc", middle[0], middle[1], low[2] - 0.01f, size * 2.6f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        scene.use()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, model.opaque, model.count - model.opaque)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        probe("scene", false)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, smooth)
        GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, flat)
        // Two copies: some drivers drop both when they cannot do the depth one.
        for (what in intArrayOf(GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_DEPTH_BUFFER_BIT)) {
            GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, what, GLES30.GL_NEAREST)
        }

        probe("blit", false)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, flat)
        probe("flat", true)
        // 3. Darker corners and contacts, at half size then softened.
        val (raw, half, shade) = shades
        raw.bind()
        bind(0, flatDepth)
        occlusion.use().set("depths", 0).set("lens", 1 / projection[0], 1 / projection[5], near, far)
        fullScreen()
        probe("occlusion", true)
        glass.soften(raw.texture, half, 1f / half.width, 0f)
        glass.soften(half.texture, shade, 0f, 1f / half.height)
        glass.picture.bind()
        bind(1, shade.texture)
        bind(0, flatColor)
        compose.use().set("image", 0).set("shade", 1)
        fullScreen()
        probe("compose", true)
        probes++
    }

    /**
     * Counts, for each pixel, the solids entered minus the solids left below the cut:
     * where it is not zero, the cutting plane goes through matter and is painted.
     */
    private fun fillSection(model: Model, back: Backdrop, middle: FloatArray, size: Float, cut: Float) {
        GLES30.glEnable(GLES30.GL_STENCIL_TEST)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glStencilFunc(GLES30.GL_ALWAYS, 0, 255)
        GLES30.glStencilOpSeparate(GLES30.GL_BACK, GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_INCR_WRAP)
        GLES30.glStencilOpSeparate(GLES30.GL_FRONT, GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_DECR_WRAP)
        shadow.use().matrix("sunView", camera).set("cut", cut)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, model.opaque)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0, 255)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP)
        cap.use().matrix("camera", camera).set("disc", middle[0], middle[1], cut, size * 1.5f).rgb("cap", back.cap)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_STENCIL_TEST)
    }

    private fun lightFrom(c: FloatArray, size: Float) {
        val look = FloatArray(16)
        val box = FloatArray(16)
        val s = size * 1.35f
        Matrix.setLookAtM(
            look, 0, c[0] + SUN[0] * 2 * s, c[1] + SUN[1] * 2 * s, c[2] + SUN[2] * 2 * s, c[0], c[1], c[2], 0f, 1f, 0f,
        )
        Matrix.orthoM(box, 0, -s, s, -s, s, 0f, 4 * s)
        Matrix.multiplyMM(sunView, 0, box, 0, look, 0)
    }

    private fun attribute(slot: Int, size: Int, offset: Int) {
        GLES30.glVertexAttribPointer(slot, size, GLES30.GL_FLOAT, false, STRIDE, offset)
        GLES30.glEnableVertexAttribArray(slot)
    }

    private companion object {
        const val STRIDE = 44
        const val SHADOW = 2048
        const val FOV = 30f
        const val TURN = 0.0055f
        const val LOW = 0.08f
        const val HIGH = 1.52f
        const val START_TURN = -1.05f
        const val START_TILT = 0.68f
        val HALF = tan(Math.toRadians(FOV / 2.0)).toFloat()
        val SUN = floatArrayOf(-0.5439f, -0.3685f, 0.7545f)
        val ACCENT_RGB = floatArrayOf(1f, 0.58f, 0.12f)
    }
}
