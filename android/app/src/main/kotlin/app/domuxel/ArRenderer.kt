package app.domuxel

import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Vec3
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the interface needs from one camera frame. */
class View3(val aim: CameraRay, val viewProjection: FloatArray, val floor: Double?)

/** Draws the camera image and publishes the pose of each frame. */
class ArRenderer(
    private val rotation: () -> Int,
    private val onFrame: (View3?) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var session: Session? = null

    private var program = 0
    private var texture = 0
    private var width = 1
    private var height = 1
    private val corners = floatBuffer(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv = floatBuffer(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        texture = ids[0]
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES30.glBindTexture(target, texture)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        program = glProgram(VERTEX, FRAGMENT)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width
        this.height = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val session = session ?: return
        val frame = try {
            session.setCameraTextureName(texture)
            session.setDisplayGeometry(rotation(), width, height)
            session.update()
        } catch (e: SessionPausedException) {
            return
        } catch (e: CameraNotAvailableException) {
            return
        }
        if (frame.timestamp == 0L) return
        drawCamera(frame)
        onFrame(read(frame))
    }

    private fun drawCamera(frame: Frame) {
        corners.position(0)
        uv.position(0)
        frame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, corners,
            Coordinates2d.TEXTURE_NORMALIZED, uv,
        )
        corners.position(0)
        uv.position(0)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, corners)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, uv)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun read(frame: Frame): View3? {
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) return null
        val projection = FloatArray(16)
        val view = FloatArray(16)
        val both = FloatArray(16)
        camera.getProjectionMatrix(projection, 0, 0.05f, 50f)
        camera.getViewMatrix(view, 0)
        Matrix.multiplyMM(both, 0, projection, 0, view, 0)

        // The centre of the screen is not exactly the optical centre of the lens.
        val pose = camera.displayOrientedPose
        val dir = pose.rotateVector(
            floatArrayOf(projection[8] / projection[0], projection[9] / projection[5], -1f),
        )
        val aim = CameraRay(
            Vec3(pose.tx().toDouble(), pose.ty().toDouble(), pose.tz().toDouble()),
            Vec3(dir[0].toDouble(), dir[1].toDouble(), dir[2].toDouble()),
        )
        // A surface less than 80 cm below the phone is more likely a table than the floor.
        val floor = frame.hitTest(width / 2f, height / 2f).firstOrNull { hit ->
            val plane = hit.trackable as? Plane
            plane != null && plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                plane.isPoseInPolygon(hit.hitPose) && pose.ty() - hit.hitPose.ty() > 0.8f
        }?.hitPose?.ty()?.toDouble()
        return View3(aim, both, floor)
    }

    private companion object {
        const val VERTEX = """#version 300 es
layout(location = 0) in vec2 position;
layout(location = 1) in vec2 coord;
out vec2 v;
void main() { v = coord; gl_Position = vec4(position, 0.0, 1.0); }"""
        const val FRAGMENT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES image;
in vec2 v;
out vec4 color;
void main() { color = texture(image, v); }"""
    }
}
