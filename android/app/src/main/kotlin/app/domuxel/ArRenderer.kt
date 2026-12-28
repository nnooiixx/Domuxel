package app.domuxel

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.google.ar.core.exceptions.SessionPausedException
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Vec3
import uniffi.domuxel_ffi.WallPlane
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the interface needs from one camera frame. */
sealed class Sight {
    /**
     * @property time in nanoseconds
     * @property floor height of the floor under the reticle, if searched
     * @property walls vertical planes found so far
     */
    class Good(
        val time: Long, val aim: CameraRay, val viewProjection: FloatArray, val floor: Double?, val walls: List<WallPlane>,
    ) : Sight()
    class Lost(val reason: String) : Sight()
}

/** Draws the camera image and publishes the pose of each frame. */
class ArRenderer(
    private val context: Context,
    val glass: Glass,
    private val rotation: () -> Int,
    private val onSight: (Sight) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var session: Session? = null

    /** Looking for the floor costs time on each frame, so it is done only when needed. */
    @Volatile var findFloor = true

    /** Receives camera images while it is set. */
    @Volatile var detector: Detector? = null

    /** Ties the measurements to the place where the phone is now. */
    @Volatile private var pin = false
    private var anchor: Anchor? = null
    private var pinned = Pose.IDENTITY

    /** ARCore improves its map as it goes, which moves everything. This cancels the move. */
    private var fix = Pose.IDENTITY

    private lateinit var shader: Shader
    private var texture = 0
    private var width = 1
    private var height = 1
    private val corners = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv = floats(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
    private var walls: List<WallPlane> = emptyList()
    private var count = 0

    fun pinHere() { pin = true }

    private fun floats(vararg values: Float): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            position(0)
        }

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
        shader = Shader(context, "camera.vert", "camera.frag")
        glass.create(context)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width
        this.height = height
        glass.resize(width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        glass.picture.bind()
        GLES30.glClearColor(0.03f, 0.035f, 0.045f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val session = session
        val frame = try {
            session?.run {
                setCameraTextureName(texture)
                setDisplayGeometry(rotation(), width, height)
                update()
            }
        } catch (e: SessionPausedException) {
            null
        } catch (e: CameraNotAvailableException) {
            null
        }
        if (session != null && frame != null && frame.timestamp != 0L) {
            glass.picture.bind()
            drawCamera(frame)
            val camera = frame.camera
            val good = camera.trackingState == TrackingState.TRACKING
            onSight(if (good) read(session, frame, camera) else Sight.Lost(reason(camera)))
            if (good) lookFor(frame)
        }
        glass.present()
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
        shader.use()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, corners)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, uv)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun reason(camera: Camera) = when (camera.trackingFailureReason) {
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "Trop sombre. Allume la lumière ou la lampe."
        TrackingFailureReason.EXCESSIVE_MOTION -> "Bouge plus doucement."
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "Vise une zone avec plus de détails."
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "Caméra occupée par une autre application."
        else -> "Bouge doucement le téléphone de gauche à droite."
    }

    private fun follow(session: Session, camera: Camera) {
        anchor?.let { if (it.trackingState == TrackingState.TRACKING) fix = pinned.compose(it.pose.inverse()) }
        if (!pin) return
        pin = false
        try {
            val fresh = session.createAnchor(camera.pose)
            pinned = fix.compose(camera.pose)
            anchor?.detach()
            anchor = fresh
        } catch (e: ResourceExhaustedException) {
            // Keep the previous anchor.
        }
    }

    private fun read(session: Session, frame: Frame, camera: Camera): Sight {
        follow(session, camera)
        val projection = FloatArray(16)
        val view = FloatArray(16)
        val undo = FloatArray(16)
        val part = FloatArray(16)
        val whole = FloatArray(16)
        camera.getProjectionMatrix(projection, 0, 0.05f, 50f)
        camera.getViewMatrix(view, 0)
        fix.inverse().toMatrix(undo, 0)
        Matrix.multiplyMM(part, 0, view, 0, undo, 0)
        Matrix.multiplyMM(whole, 0, projection, 0, part, 0)

        // The centre of the screen is not exactly the optical centre of the lens.
        val pose = fix.compose(camera.displayOrientedPose)
        val dir = pose.rotateVector(floatArrayOf(projection[8] / projection[0], projection[9] / projection[5], -1f))
        val aim = CameraRay(vec(pose.tx(), pose.ty(), pose.tz()), vec(dir[0], dir[1], dir[2]))
        // A surface less than 80 cm below the phone is more likely a table than the floor.
        val floor = if (!findFloor) null else frame.hitTest(width / 2f, height / 2f).firstNotNullOfOrNull { hit ->
            val plane = hit.trackable as? Plane
            val at = fix.compose(hit.hitPose)
            at.ty().toDouble().takeIf {
                plane != null && plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                    plane.isPoseInPolygon(hit.hitPose) && pose.ty() - at.ty() > 0.8f
            }
        }
        if (count++ % 15 == 0) walls = session.getAllTrackables(Plane::class.java).filter {
            it.type == Plane.Type.VERTICAL && it.trackingState == TrackingState.TRACKING && it.subsumedBy == null &&
                it.extentX > 0.3f && it.extentZ > 0.3f
        }.map {
            val p = fix.compose(it.centerPose)
            val n = p.yAxis
            WallPlane(vec(p.tx(), p.ty(), p.tz()), vec(n[0], n[1], n[2]))
        }
        return Sight.Good(frame.timestamp, aim, whole, floor, walls)
    }

    private fun vec(x: Float, y: Float, z: Float) = Vec3(x.toDouble(), y.toDouble(), z.toDouble())

    private fun lookFor(frame: Frame) {
        val detector = detector ?: return
        if (!detector.isFree()) return
        val image = try {
            frame.acquireCameraImage()
        } catch (e: NotYetAvailableException) {
            return
        } catch (e: ResourceExhaustedException) {
            return
        }
        // Three corners are enough to place any image point on the screen.
        val from = floatArrayOf(0f, 0f, image.width.toFloat(), 0f, 0f, image.height.toFloat())
        val to = FloatArray(6)
        frame.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS, from, Coordinates2d.VIEW, to)
        detector.submit(image, to)
    }
}
