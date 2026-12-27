package app.domuxel

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableException
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Capture
import uniffi.domuxel_ffi.HomeException
import uniffi.domuxel_ffi.OpeningType
import java.util.Locale

/** Captures a room by aiming at its corners. Volume down does the same as the main button. */
class CaptureActivity : Activity() {
    private enum class Step { FLOOR, CORNERS, CEILING, OPENINGS }

    private lateinit var surface: GLSurfaceView
    private lateinit var renderer: ArRenderer
    private lateinit var overlay: Overlay
    private lateinit var status: TextView
    private lateinit var main: Button
    private lateinit var undo: Button
    private lateinit var next: Button
    private lateinit var kinds: LinearLayout

    private var session: Session? = null
    private var installRequested = false
    private var step = Step.FLOOR
    private var capture: Capture? = null
    private var floor = 0.0
    private var kind: OpeningType? = null
    private var firstCorner: CameraRay? = null
    private var latest: View3? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        overlay = Overlay(this)
        renderer = ArRenderer({ display?.rotation ?: 0 }) { frame -> runOnUiThread { show(frame) } }
        surface = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setRenderer(renderer)
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(PANEL)
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        main = button("") { act() }.apply { textSize = 18f }
        undo = button("Annuler") { undo() }
        next = button("Suivant") { next() }
        kinds = row(
            button("Porte") { choose(OpeningType.DOOR) },
            button("Fenêtre") { choose(OpeningType.WINDOW) },
            button("Passage") { choose(OpeningType.PASSAGE) },
        )
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PANEL)
            addView(kinds)
            addView(main, LinearLayout.LayoutParams(MATCH_PARENT, dp(64)))
            addView(row(undo, next, button("Voir en 3D") {
                startActivity(Intent(this@CaptureActivity, ViewerActivity::class.java))
            }))
        }
        setContentView(FrameLayout(this).apply {
            addView(surface)
            addView(overlay)
            addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                status.setPadding(dp(16), dp(12) + bars.top, dp(16), dp(12))
                panel.setPadding(dp(8), dp(8), dp(8), dp(8) + bars.bottom)
                insets
            }
        })
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        try {
            if (session == null) {
                val install = ArCoreApk.getInstance().requestInstall(this, !installRequested)
                if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installRequested = true
                    return
                }
                session = Session(this).also {
                    val config = Config(it)
                    config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                    config.focusMode = Config.FocusMode.AUTO
                    config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    it.configure(config)
                }
            }
            session?.resume()
            renderer.session = session
            surface.onResume()
        } catch (e: UnavailableException) {
            status.text = "La réalité augmentée n'est pas disponible : ${e.javaClass.simpleName}"
        } catch (e: CameraNotAvailableException) {
            session?.close()
            session = null
            status.text = "Caméra occupée. Ferme les autres applications photo et reviens ici."
        }
    }

    override fun onPause() {
        super.onPause()
        surface.onPause() // stop drawing before the session is paused
        renderer.session = null
        session?.pause()
    }

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            status.text = "Autorise la caméra dans les réglages pour capturer une pièce."
        }
    }

    override fun onKeyDown(code: Int, event: KeyEvent?): Boolean {
        if (code != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(code, event)
        if (event?.repeatCount == 0 && main.isEnabled) act()
        return true
    }

    private fun show(frame: View3?) {
        latest = frame
        overlay.frame = frame
        overlay.preview = if (step == Step.CORNERS && frame != null) capture?.preview(frame.aim) else null
        overlay.invalidate()
        main.isEnabled = when (step) {
            Step.FLOOR -> frame?.floor != null
            Step.OPENINGS -> frame != null && kind != null
            else -> frame != null
        }
    }

    /** The main button: records whatever the reticle is on. */
    private fun act() {
        val frame = latest ?: return
        try {
            when (step) {
                Step.FLOOR -> {
                    floor = frame.floor ?: return
                    capture = Capture(floor)
                    overlay.floor = floor
                    step = Step.CORNERS
                }
                Step.CORNERS -> capture?.addCorner(frame.aim)
                Step.CEILING -> {
                    val height = capture?.setCeiling(frame.aim) ?: return
                    step = Step.OPENINGS
                    refresh("Plafond : ${metres(height)}. ")
                    return
                }
                Step.OPENINGS -> {
                    val type = kind ?: return
                    val first = firstCorner
                    if (first == null) {
                        firstCorner = frame.aim
                    } else {
                        firstCorner = null
                        kind = null
                        val size = capture?.addOpening(type, first, frame.aim) ?: return
                        refresh("Ajouté : ${metres(size.width)} × ${metres(size.height)}. ")
                        return
                    }
                }
            }
            refresh()
        } catch (e: HomeException) {
            refresh(explain(e))
        }
    }

    private fun choose(type: OpeningType) {
        kind = type
        firstCorner = null
        refresh()
    }

    private fun undo() {
        when {
            step == Step.OPENINGS && kind != null -> { kind = null; firstCorner = null }
            step == Step.OPENINGS && capture?.undoOpening() != true -> step = Step.CEILING
            step == Step.CEILING -> step = Step.CORNERS
            step == Step.CORNERS && capture?.undoCorner() != true -> step = Step.FLOOR
        }
        refresh()
    }

    private fun next() {
        when (step) {
            Step.CORNERS -> { step = Step.CEILING; refresh() }
            Step.OPENINGS -> nameRoom()
            else -> Unit
        }
    }

    private fun nameRoom() {
        val field = EditText(this).apply { setText("Pièce ${Store.rooms + 1}"); selectAll() }
        AlertDialog.Builder(this).setTitle("Nom de la pièce").setView(field)
            .setPositiveButton("Enregistrer") { _, _ -> saveRoom(field.text.toString().trim()) }
            .setNegativeButton("Retour", null).show()
    }

    private fun saveRoom(name: String) {
        val done = capture ?: return
        try {
            val reference = Store.referenceFloor ?: floor
            val id = "room-${Store.rooms + 1}"
            val area = Store.home.addRoom(done, id, name.ifEmpty { id }, reference, WALL_THICKNESS)
            Store.referenceFloor = reference
            Store.rooms++
            Store.save(this)
            capture = null
            step = Step.FLOOR
            refresh(String.format(Locale.FRANCE, "%s : %.1f m². Pièce suivante. ", name, area))
        } catch (e: HomeException) {
            refresh(explain(e))
        }
    }

    private fun refresh(prefix: String = "") {
        val corners = capture?.corners().orEmpty()
        overlay.corners = corners
        overlay.closed = step == Step.CEILING || step == Step.OPENINGS
        kinds.visibility = if (step == Step.OPENINGS) View.VISIBLE else View.GONE
        undo.isEnabled = step != Step.FLOOR
        next.isEnabled = step == Step.OPENINGS || (step == Step.CORNERS && corners.size >= 3)
        next.text = if (step == Step.OPENINGS) "Terminer" else "Suivant"
        val (hint, label) = when (step) {
            Step.FLOOR -> "Bouge doucement le téléphone, puis vise le sol." to "Valider le sol"
            Step.CORNERS -> "Vise chaque coin au sol, dans l'ordre du tour de la pièce (${corners.size})." to "Marquer le coin"
            Step.CEILING -> "Vise l'endroit où un mur touche le plafond." to "Mesurer la hauteur"
            Step.OPENINGS -> when {
                kind == null -> "Choisis une ouverture à ajouter, ou termine." to "Marquer"
                firstCorner == null -> "Vise un coin de l'ouverture." to "Marquer le 1er coin"
                else -> "Vise le coin opposé en diagonale." to "Marquer le 2e coin"
            }
        }
        status.text = prefix + hint
        main.text = label
    }

    /** The core speaks English; its aiming advice is translated here. */
    private fun explain(e: HomeException): String {
        val message = e.message.orEmpty()
        return ADVICE.entries.firstOrNull { it.key in message }?.value ?: "Refusé : $message. "
    }

    private fun metres(v: Double) = String.format(Locale.FRANCE, "%.2f m", v)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        for (v in views) addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private companion object {
        const val WALL_THICKNESS = 0.1
        val PANEL = Color.argb(170, 0, 0, 0)
        val ADVICE = mapOf(
            "aim lower" to "Vise plus bas, sur le sol. ",
            "too far" to "Trop loin, approche-toi du coin. ",
            "already marked" to "Ce coin est déjà marqué. ",
            "meets the ceiling" to "Vise la jonction entre le mur et le plafond. ",
            "same wall" to "Les deux coins doivent être sur le même mur. ",
            "too small" to "Ouverture trop petite, recommence. ",
            "no wall there" to "Aucun mur à cet endroit. ",
            "overlaps" to "Deux ouvertures se chevauchent : annule la dernière. ",
            "crosses itself" to "Le contour se croise : marque les coins dans l'ordre. ",
        )
    }
}
