package app.domuxel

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
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/** Dollhouse view: one finger turns, two fingers zoom and move, a tap selects. */
class ModelView(context: Context, private val onTap: (CameraRay) -> Unit) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private class Model(val data: ByteBuffer, val count: Int, val opaque: Int)

    @Volatile private var waiting: Model? = null
    private var shown: Model? = null
    private var framed = false

    @Volatile private var turn = -1.05f
    @Volatile private var tilt = 0.85f
    @Volatile private var distance = 10f
    @Volatile private var centre = floatArrayOf(0f, 0f, 0f)
    private var radius = 5f

    @Volatile private var aspect = 1f
    private var program = 0
    private var uniform = 0
    private var buffer = 0
    private val view = FloatArray(16)
    private val projection = FloatArray(16)
    private val both = FloatArray(16)

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var fingers = 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            distance = (distance / d.scaleFactor).coerceIn(radius * 0.4f, radius * 10f)
            return true
        }
    })

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(SmoothConfig)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Ten floats per vertex, opaque triangles first. The camera moves only if [frame] is set. */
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
                low[a] = minOf(low[a], v)
                high[a] = maxOf(high[a], v)
            }
            if (data.getFloat(i * STRIDE + 36) >= 1f) solid++
        }
        if (count > 0 && (frame || !framed)) {
            centre = FloatArray(3) { (low[it] + high[it]) / 2 }
            radius = Matrix.length(high[0] - low[0], high[1] - low[1], high[2] - low[2]) / 2
            distance = radius * 2.7f / minOf(aspect, 1f)
            framed = true
        }
        waiting = Model(data, count, solid)
        requestRender()
    }

    private fun forward() = floatArrayOf(-cos(tilt) * cos(turn), -cos(tilt) * sin(turn), -sin(tilt))
    private fun right() = floatArrayOf(-sin(turn), cos(turn), 0f)
    private fun up() = floatArrayOf(-sin(tilt) * cos(turn), -sin(tilt) * sin(turn), cos(tilt))
    private fun eye(): FloatArray {
        val f = forward()
        val c = centre
        return FloatArray(3) { c[it] - f[it] * distance }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        var x = 0f
        var y = 0f
        for (i in 0 until event.pointerCount) {
            x += event.getX(i) / event.pointerCount
            y += event.getY(i) / event.pointerCount
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = x; downY = y; fingers = 1 }
            MotionEvent.ACTION_POINTER_DOWN -> fingers = 2
            // The average jumps when a finger comes or goes, so skip those events.
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1 && fingers == 1) {
                turn -= (x - lastX) * 0.006f
                tilt = (tilt + (y - lastY) * 0.006f).coerceIn(0.05f, 1.5f)
            } else if (event.pointerCount >= 2) {
                val scale = 2 * distance * TAN / height
                val r = right()
                val u = up()
                val c = centre
                centre = FloatArray(3) { c[it] - r[it] * (x - lastX) * scale + u[it] * (y - lastY) * scale }
            }
            MotionEvent.ACTION_UP ->
                if (fingers == 1 && abs(x - downX) < slop && abs(y - downY) < slop) onTap(rayAt(x, y))
        }
        lastX = x
        lastY = y
        requestRender()
        return true
    }

    private fun rayAt(x: Float, y: Float): CameraRay {
        val sx = (2 * x / width - 1) * TAN * width / height
        val sy = (1 - 2 * y / height) * TAN
        val e = eye()
        val f = forward()
        val r = right()
        val u = up()
        fun vec(at: (Int) -> Float) = Vec3(at(0).toDouble(), at(1).toDouble(), at(2).toDouble())
        return CameraRay(vec { e[it] }, vec { f[it] + r[it] * sx + u[it] * sy })
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = glProgram(VERTEX, FRAGMENT)
        uniform = GLES30.glGetUniformLocation(program, "matrix")
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        buffer = ids[0]
        // The graphics context may have been lost: send the current model again.
        if (waiting == null) waiting = shown
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glClearColor(0.043f, 0.118f, 0.137f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        val before = aspect
        aspect = width.toFloat() / max(height, 1)
        if (before == 1f) distance /= minOf(aspect, 1f) // the first model came before the size
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        waiting?.let {
            waiting = null
            it.data.position(0)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, it.count * STRIDE, it.data, GLES30.GL_STATIC_DRAW)
            shown = it
        }
        val model = shown ?: return
        if (model.count == 0) return
        val e = eye()
        val c = centre
        Matrix.setLookAtM(view, 0, e[0], e[1], e[2], c[0], c[1], c[2], 0f, 0f, 1f)
        Matrix.perspectiveM(projection, 0, FOV, aspect, max(distance * 0.05f, 0.05f), distance + radius * 6f)
        Matrix.multiplyMM(both, 0, projection, 0, view, 0)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uniform, 1, false, both, 0)
        attribute(0, 3, 0)
        attribute(1, 3, 12)
        attribute(2, 4, 24)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, model.opaque)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, model.opaque, model.count - model.opaque)
        GLES30.glDepthMask(true) // or the next clear would skip the depth buffer
    }

    private fun attribute(slot: Int, size: Int, offset: Int) {
        GLES30.glVertexAttribPointer(slot, size, GLES30.GL_FLOAT, false, STRIDE, offset)
        GLES30.glEnableVertexAttribArray(slot)
    }

    /** Smooth edges (4x antialiasing) where the phone has it. */
    private object SmoothConfig : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 0)) {
                val wanted = intArrayOf(
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                    EGL10.EGL_RENDERABLE_TYPE, 0x40, // OpenGL ES 3
                    EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE,
                )
                val found = arrayOfNulls<EGLConfig>(1)
                val number = IntArray(1)
                egl.eglChooseConfig(display, wanted, found, 1, number)
                found[0]?.let { if (number[0] > 0) return it }
            }
            throw IllegalStateException("no OpenGL ES 3 display")
        }
    }

    private companion object {
        const val STRIDE = 40
        const val FOV = 45f
        val TAN = tan(Math.toRadians(FOV / 2.0)).toFloat()
        const val VERTEX = """#version 300 es
layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec4 tint;
uniform mat4 matrix;
out vec4 v;
void main() {
  float sun = max(dot(normal, normalize(vec3(0.35, -0.6, 0.75))), 0.0);
  float sky = 0.5 + 0.5 * normal.z;
  v = vec4(tint.rgb * (0.42 + 0.18 * sky + 0.42 * sun), tint.a);
  gl_Position = matrix * vec4(position, 1.0);
}"""
        const val FRAGMENT = """#version 300 es
precision mediump float;
in vec4 v;
out vec4 color;
void main() { color = v; }"""
    }
}
