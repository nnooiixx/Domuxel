package app.domuxel

import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Vec3
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the interface needs from one camera frame. */
sealed class Sight {
    /** @property time in nanoseconds; @property floor height of the floor under the reticle, if searched. */
    class Good(val time: Long, val aim: CameraRay, val viewProjection: FloatArray, val floor: Double?) : Sight()
    class Lost(val reason: String) : Sight()
}

/** Draws the camera image and publishes the pose of each frame. */
class ArRenderer(
    private val rotation: () -> Int,
    private val onSight: (Sight) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var session: Session? = null

    /** Looking for the floor costs time on each frame, so it is done only when needed. */
    @Volatile var findFloor = true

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
        val camera = frame.camera
        onSight(if (camera.trackingState == TrackingState.TRACKING) read(frame, camera) else Sight.Lost(reason(camera)))
    }

    private fun drawCamera(frame: Frame) {
        if (frame.hasDisplayGeometryChanged()) {
            corners.position(0)
            uv.position(0)
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, corners,
                Coordinates2d.TEXTURE_NORMALIZED, uv,
            )
        }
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

    private fun reason(camera: Camera) = when (camera.trackingFailureReason) {
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "Trop sombre : allume la lumière ou la lampe."
        TrackingFailureReason.EXCESSIVE_MOTION -> "Trop rapide : bouge plus doucement."
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "Surface trop unie : vise une zone avec des détails."
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "Caméra occupée par une autre application."
        else -> "Bouge doucement le téléphone de gauche à droite."
    }

    private fun read(frame: Frame, camera: Camera): Sight {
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
        val floor = if (!findFloor) null else frame.hitTest(width / 2f, height / 2f).firstOrNull { hit ->
            val plane = hit.trackable as? Plane
            plane != null && plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                plane.isPoseInPolygon(hit.hitPose) && pose.ty() - hit.hitPose.ty() > 0.8f
        }?.hitPose?.ty()?.toDouble()
        return Sight.Good(frame.timestamp, aim, both, floor)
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
