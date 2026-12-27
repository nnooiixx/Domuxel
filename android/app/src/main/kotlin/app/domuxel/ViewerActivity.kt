package app.domuxel

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Dollhouse view: one finger turns, two fingers zoom. */
class ViewerActivity : Activity() {
    private lateinit var surface: ModelView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        surface = ModelView(this, Store.home.viewerVertices())
        val share = Button(this).apply {
            text = "Partager le modèle 3D"
            isAllCaps = false
            isEnabled = Store.rooms > 0
            setOnClickListener { share() }
        }
        val bottom = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        setContentView(FrameLayout(this).apply {
            addView(surface)
            addView(share, bottom)
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(0, 0, 0, insets.getInsets(WindowInsets.Type.systemBars()).bottom)
                insets
            }
        })
        if (Store.rooms == 0) Toast.makeText(this, "Aucune pièce enregistrée", Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        val uri = Store.exportGlb(this)
        if (uri == null) {
            Toast.makeText(this, "Export impossible", Toast.LENGTH_LONG).show()
            return
        }
        val send = Intent(Intent.ACTION_SEND).setType("model/gltf-binary")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Partager"))
    }

    override fun onResume() { super.onResume(); surface.onResume() }
    override fun onPause() { surface.onPause(); super.onPause() }
}

private class ModelView(context: Context, bytes: ByteArray) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private val data: ByteBuffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        .put(bytes).apply { position(0) }
    private val count = bytes.size / STRIDE
    private val opaque: Int
    private val centre = FloatArray(3)
    private val radius: Float

    @Volatile private var turn = -1.05f
    @Volatile private var tilt = 0.85f
    @Volatile private var zoom = 1f
    private var aspect = 1f
    private var program = 0
    private var buffer = 0
    private var lastX = 0f
    private var lastY = 0f

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom = (zoom / d.scaleFactor).coerceIn(0.2f, 4f)
            requestRender()
            return true
        }
    })

    init {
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
        opaque = solid
        if (count > 0) for (a in 0..2) centre[a] = (low[a] + high[a]) / 2
        radius = if (count > 0) Matrix.length(high[0] - low[0], high[1] - low[1], high[2] - low[2]) / 2 else 1f
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 && !pinch.isInProgress) {
            turn -= (event.x - lastX) * 0.006f
            tilt = (tilt + (event.y - lastY) * 0.006f).coerceIn(0.05f, 1.5f)
            requestRender()
        }
        lastX = event.x
        lastY = event.y
        return true
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = glProgram(VERTEX, FRAGMENT)
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        buffer = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * STRIDE, data, GLES30.GL_STATIC_DRAW)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glClearColor(0.07f, 0.2f, 0.23f, 1f)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspect = width.toFloat() / max(height, 1)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (count == 0) return
        val distance = radius * 2.6f * zoom / minOf(aspect, 1f)
        val eye = floatArrayOf(
            centre[0] + distance * cos(tilt) * cos(turn),
            centre[1] + distance * cos(tilt) * sin(turn),
            centre[2] + distance * sin(tilt),
        )
        val view = FloatArray(16)
        val projection = FloatArray(16)
        val both = FloatArray(16)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], centre[0], centre[1], centre[2], 0f, 0f, 1f)
        Matrix.perspectiveM(projection, 0, 45f, aspect, max(distance - radius * 1.1f, 0.05f), distance + radius * 1.1f)
        Matrix.multiplyMM(both, 0, projection, 0, view, 0)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "matrix"), 1, false, both, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        for ((slot, size, offset) in listOf(Triple(0, 3, 0), Triple(1, 3, 12), Triple(2, 4, 24))) {
            GLES30.glVertexAttribPointer(slot, size, GLES30.GL_FLOAT, false, STRIDE, offset)
            GLES30.glEnableVertexAttribArray(slot)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, opaque)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, opaque, count - opaque)
        GLES30.glDepthMask(true) // or the next clear would skip the depth buffer
    }

    private companion object {
        const val STRIDE = 40
        const val VERTEX = """#version 300 es
layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
layout(location = 2) in vec4 tint;
uniform mat4 matrix;
out vec4 v;
void main() {
  float light = 0.55 + 0.45 * max(dot(normal, normalize(vec3(0.35, -0.6, 0.75))), 0.0);
  v = vec4(tint.rgb * light, tint.a);
  gl_Position = matrix * vec4(position, 1.0);
}"""
        const val FRAGMENT = """#version 300 es
precision mediump float;
in vec4 v;
out vec4 color;
void main() { color = v; }"""
    }
}
