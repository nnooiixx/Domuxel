package app.domuxel

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

fun floatBuffer(vararg values: Float): FloatBuffer =
    ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(values)
        position(0)
    }

fun glProgram(vertex: String, fragment: String): Int {
    val program = GLES30.glCreateProgram()
    for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES30.glGetShaderInfoLog(shader) }
        GLES30.glAttachShader(program, shader)
    }
    GLES30.glLinkProgram(program)
    val ok = IntArray(1)
    GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
    check(ok[0] != 0) { GLES30.glGetProgramInfoLog(program) }
    return program
}
