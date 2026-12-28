package app.domuxel

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/** A shader program read from assets/shaders. */
class Shader(context: Context, vertex: String, fragment: String) {
    private val program = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        for ((type, name) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, context.assets.open("shaders/$name").bufferedReader().use { it.readText() })
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "$name: ${GLES30.glGetShaderInfoLog(shader)}" }
            GLES30.glAttachShader(program, shader)
        }
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "$vertex + $fragment: ${GLES30.glGetProgramInfoLog(program)}" }
    }

    fun use() = apply { GLES30.glUseProgram(program) }
    private fun at(name: String) = places.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }
    fun set(name: String, v: Int) = apply { GLES30.glUniform1i(at(name), v) }
    fun set(name: String, v: Float) = apply { GLES30.glUniform1f(at(name), v) }
    fun set(name: String, x: Float, y: Float) = apply { GLES30.glUniform2f(at(name), x, y) }
    fun set(name: String, x: Float, y: Float, z: Float, w: Float) = apply { GLES30.glUniform4f(at(name), x, y, z, w) }
    fun rgb(name: String, v: FloatArray) = apply { GLES30.glUniform3f(at(name), v[0], v[1], v[2]) }
    fun matrix(name: String, v: FloatArray) = apply { GLES30.glUniformMatrix4fv(at(name), 1, false, v, 0) }
}

/** A texture that can be drawn into. */
class Target(val width: Int, val height: Int) {
    val texture = texture(GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, width, height, GLES30.GL_LINEAR)
    val id = framebuffer { attach(GLES30.GL_COLOR_ATTACHMENT0, texture) }

    fun bind() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id)
        GLES30.glViewport(0, 0, width, height)
    }

    fun delete() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(id), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    companion object {
        fun texture(format: Int, pixels: Int, type: Int, width: Int, height: Int, filter: Int): Int {
            val id = IntArray(1)
            GLES30.glGenTextures(1, id, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, format, width, height, 0, pixels, type, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            return id[0]
        }

        fun framebuffer(attach: () -> Unit): Int {
            val id = IntArray(1)
            GLES30.glGenFramebuffers(1, id, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0])
            attach()
            return id[0]
        }

        fun attach(point: Int, texture: Int) =
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, point, GLES30.GL_TEXTURE_2D, texture, 0)
    }
}

/** Graphics drivers fail silently: this leaves a trace in the log. */
fun report(step: String) {
    val error = GLES30.glGetError()
    val state = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
    if (error != 0 || state != GLES30.GL_FRAMEBUFFER_COMPLETE) {
        Log.w("Domuxel", "$step: error 0x${error.toString(16)}, framebuffer 0x${state.toString(16)}")
    }
}

fun bind(unit: Int, texture: Int) {
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
}

fun fullScreen() = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

/** Position of a glass control, in pixels. */
data class Pane(val x: Float, val y: Float, val width: Float, val height: Float, val radius: Float)

/**
 * Real frosted glass: Android cannot blur what is behind a camera or 3D surface, so
 * the surface draws the panes itself, at the places given by the interface.
 */
class Glass(private val unit: Float) {
    @Volatile var panes: List<Pane> = emptyList()

    /** Red, green, blue, strength. */
    @Volatile var tint = floatArrayOf(0.1f, 0.1f, 0.12f, 0.5f)

    /** Draw the picture here, then call [present]. */
    lateinit var picture: Target
        private set
    private var small: List<Target> = emptyList()
    private lateinit var blur: Shader
    private lateinit var copy: Shader
    private lateinit var pane: Shader

    fun create(context: Context) {
        blur = Shader(context, "screen.vert", "blur.frag")
        copy = Shader(context, "screen.vert", "copy.frag")
        pane = Shader(context, "glass.vert", "glass.frag")
        small = emptyList() // the old ones died with their context
    }

    fun resize(width: Int, height: Int) {
        if (small.isNotEmpty()) (small + picture).forEach { it.delete() }
        picture = Target(width, height)
        small = listOf(4, 4, 8, 8).map { Target(maxOf(width / it, 1), maxOf(height / it, 1)) }
    }

    /** One blur pass from a texture into a target. */
    fun soften(from: Int, to: Target, dx: Float, dy: Float) {
        to.bind()
        bind(0, from)
        blur.use().set("image", 0).set("dir", dx, dy)
        fullScreen()
    }

    fun present() {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        val (a, b, c, d) = small
        val panes = panes
        if (panes.isNotEmpty()) {
            soften(picture.texture, a, 2f / picture.width, 0f)
            soften(a.texture, b, 0f, 1f / b.height)
            var from = b
            repeat(3) {
                soften(from.texture, c, 1f / c.width, 0f)
                soften(c.texture, d, 0f, 1f / d.height)
                from = d
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, picture.width, picture.height)
        bind(0, picture.texture)
        copy.use().set("image", 0)
        fullScreen()
        if (panes.isEmpty()) return
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ZERO, GLES30.GL_ONE)
        bind(0, d.texture)
        val t = tint
        pane.use().set("blurred", 0).set("screen", picture.width.toFloat(), picture.height.toFloat())
            .set("unit", unit).set("margin", 28 * unit).set("tint", t[0], t[1], t[2], t[3])
        for (p in panes) {
            pane.set("box", p.x + p.width / 2, p.y + p.height / 2, p.width / 2, p.height / 2)
                .set("radius", minOf(p.radius, p.width / 2, p.height / 2))
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }
}

/** Opaque 8-bit colour. Smoothing and depth live in off-screen targets. */
object PlainConfig : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val wanted = intArrayOf(
            EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_RENDERABLE_TYPE, 0x40, // OpenGL ES 3
            EGL10.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val number = IntArray(1)
        egl.eglChooseConfig(display, wanted, found, 1, number)
        return found[0] ?: throw IllegalStateException("no OpenGL ES 3 display")
    }
}
