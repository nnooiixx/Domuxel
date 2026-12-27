package app.domuxel

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.UnavailableException
import uniffi.domuxel_ffi.AnchorWall
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Capture
import uniffi.domuxel_ffi.Home
import uniffi.domuxel_ffi.HomeException
import uniffi.domuxel_ffi.Placement
import uniffi.domuxel_ffi.fixtureKinds
import uniffi.domuxel_ffi.placementFromFloor
import uniffi.domuxel_ffi.placementMatrix
import uniffi.domuxel_ffi.systemKinds
import java.util.EnumSet
import java.util.concurrent.atomic.AtomicReference

/** Captures rooms by aiming. Volume down does the same as the main button. */
class CaptureActivity : Activity() {
    private enum class Step { FLOOR, ALIGN, CORNERS, CEILING, DETAILS }

    /** What the next aims are for, once the room itself is measured. */
    private sealed class Tool {
        class Opening(val kind: String) : Tool()
        class Equipment(val kind: String) : Tool()
        class Network(val system: String, val hidden: Boolean) : Tool()
    }

    private lateinit var home: Home
    private lateinit var file: String
    private lateinit var surface: GLSurfaceView
    private lateinit var renderer: ArRenderer
    private lateinit var guide: Overlay
    private lateinit var status: TextView
    private lateinit var main: Button
    private lateinit var back: Button
    private lateinit var next: Button
    private lateinit var tools: View
    private lateinit var map: PlanView

    private var session: Session? = null
    private var installRequested = false
    private var torch = false

    /** Valid as long as this screen lives: a new AR session needs a new one. */
    private var placement: Placement? = null
    private var anchor: AnchorWall? = null
    private var step = Step.FLOOR
    private var floor = 0.0
    private var capture: Capture? = null
    private var tool: Tool? = null
    private val aims = mutableListOf<CameraRay>()
    private var note = ""

    private val steady = Steady()
    private val incoming = AtomicReference<Sight?>()
    private var sight: Sight.Good? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val opened = Store.open(this, intent)
        if (opened == null) {
            finish()
            return
        }
        file = opened.first
        home = opened.second
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        guide = Overlay(this)
        renderer = ArRenderer({ display?.rotation ?: 0 }) { fresh ->
            // If the interface is late, skip frames instead of queueing them.
            if (incoming.getAndSet(fresh) == null) runOnUiThread { incoming.getAndSet(null)?.let(::look) }
        }
        surface = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setRenderer(renderer)
        }
        status = centred("", 17f).apply { setBackgroundColor(PANEL) }
        main = button("", primary = true) { act() }
        back = button("Annuler") { undo() }
        next = button("Suivant") { next() }
        tools = chips(
            listOf("door", "window", "passage").map { kind -> button(french(kind)) { use(Tool.Opening(kind)) } } +
                button("Équipement…") { chooseEquipment() } + button("Tuyau / câble…") { chooseNetwork() },
        )
        map = PlanView(this).apply { setBackgroundColor(PANEL) }
        val panel = column(tools).apply {
            setBackgroundColor(PANEL)
            addView(main, LinearLayout.LayoutParams(MATCH_PARENT, dp(66)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            addView(row(back, next))
            addView(row(button("Lampe") { toggleTorch() }, button("Voir en 3D") {
                startActivity(Store.intent(this@CaptureActivity, ViewerActivity::class.java, file))
            }))
        }
        show(FrameLayout(this).apply {
            addView(surface, fill())
            addView(guide, fill())
            addView(column(status, map).apply { map.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(190)) }, edge(Gravity.TOP))
            addView(panel, edge(Gravity.BOTTOM))
        }) { top, bottom ->
            status.setPadding(dp(16), dp(12) + top, dp(16), dp(14))
            panel.setPadding(dp(8), dp(8), dp(8), dp(8) + bottom)
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (!::home.isInitialized) return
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
                session = Session(this).also { prepare(it) }
            }
            session?.resume()
            renderer.session = session
            surface.onResume()
        } catch (e: UnavailableException) {
            status.text = "La réalité augmentée n'est pas disponible (${e.javaClass.simpleName})."
        } catch (e: FatalException) {
            session = null
            status.text = "La réalité augmentée n'a pas démarré. Mets à jour « Services Google Play pour la RA », puis redémarre le téléphone."
        } catch (e: CameraNotAvailableException) {
            session?.close()
            session = null
            status.text = "Caméra occupée. Ferme les autres applications photo et reviens ici."
        }
    }

    private fun prepare(session: Session) {
        // Twice as many positions per second makes tracking and aiming smoother.
        val fast = CameraConfigFilter(session).setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_60))
        session.getSupportedCameraConfigs(fast).firstOrNull()?.let { session.cameraConfig = it }
        configure(session)
    }

    private fun configure(session: Session) {
        val config = Config(session)
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
        config.focusMode = Config.FocusMode.AUTO
        config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        config.lightEstimationMode = Config.LightEstimationMode.DISABLED
        config.flashMode = if (torch) Config.FlashMode.TORCH else Config.FlashMode.OFF
        session.configure(config)
    }

    private fun toggleTorch() {
        val session = session ?: return
        torch = !torch
        configure(session)
    }

    override fun onPause() {
        super.onPause()
        if (!::home.isInitialized) return
        surface.onPause() // stop drawing before the session is paused
        renderer.session = null
        session?.pause()
        steady.clear()
    }

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            status.text = "Autorise la caméra dans les réglages du téléphone pour capturer une pièce."
        }
    }

    override fun onKeyDown(code: Int, event: KeyEvent?): Boolean {
        if (code != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(code, event)
        if (event?.repeatCount == 0 && main.isEnabled) act()
        return true
    }

    /** Called for each camera frame. */
    private fun look(fresh: Sight) {
        when (fresh) {
            is Sight.Lost -> {
                if (sight != null) steady.clear()
                sight = null
                guide.viewProjection = null
                guide.ready = false
                main.enable(false)
                setText(fresh.reason)
            }
            is Sight.Good -> {
                if (sight == null) refreshText()
                sight = fresh
                steady.add(fresh.time, fresh.aim)
                val usable = when (step) {
                    Step.FLOOR -> fresh.floor != null
                    Step.DETAILS -> tool != null && capture?.surface(fresh.aim) != null
                    Step.CORNERS -> guide.preview != null
                    else -> true
                }
                guide.preview = if (step == Step.CORNERS) capture?.preview(fresh.aim) else null
                if (step == Step.CORNERS) {
                    val closing = capture?.closes(fresh.aim) == true
                    val label = if (closing) "Fermer la pièce" else "Marquer le coin"
                    if (main.text.toString() != label) main.text = label
                }
                if (tool is Tool.Network || tool is Tool.Opening) {
                    guide.pending = (aims + fresh.aim).mapNotNull { capture?.surface(it) }
                }
                guide.viewProjection = fresh.viewProjection
                guide.ready = usable && steady.isStill()
                main.enable(usable)
            }
        }
        guide.invalidate()
    }

    /** The main button: records whatever the reticle is on. */
    private fun act() {
        val seen = sight ?: return
        val aim = steady.aim() ?: return
        note = ""
        try {
            when (step) {
                Step.FLOOR -> {
                    floor = seen.floor ?: return
                    val known = placement
                    when {
                        known != null -> begin(known)
                        home.rooms().isEmpty() -> begin(placementFromFloor(floor))
                        else -> chooseAnchor()
                    }
                }
                Step.ALIGN -> align(aim)
                Step.CORNERS -> {
                    val room = capture ?: return
                    if (room.closes(aim)) finishOutline() else room.addCorner(aim)
                }
                Step.CEILING -> {
                    val height = capture?.setCeiling(aim) ?: return
                    note = "Plafond : ${metres(height)}."
                    step = Step.DETAILS
                }
                Step.DETAILS -> place(aim)
            }
            main.feel(true)
        } catch (e: HomeException) {
            main.feel(false)
            note = explain(e)
        }
        refresh()
    }

    private fun begin(where: Placement) {
        placement = where
        capture = Capture(where, floor)
        step = Step.CORNERS
    }

    /** The home was captured earlier: find where the phone is inside it. */
    private fun chooseAnchor() {
        val rooms = home.rooms()
        choose("Dans quelle pièce es-tu ?", rooms.map { "${it.name} (${it.level})" }) { i ->
            anchor = home.anchorWall(rooms[i].id)
            val level = home.levels().firstOrNull { it.name == rooms[i].level }
            map.show(home, level?.id, anchor)
            aims.clear()
            step = Step.ALIGN
            refresh()
        }
    }

    private fun align(aim: CameraRay) {
        val wall = anchor ?: return
        aims += aim
        if (aims.size < 2) return
        val (a, b) = aims.toList()
        aims.clear()
        begin(home.align(wall, floor, a, b))
        note = "Position retrouvée. Va dans la nouvelle pièce."
    }

    private fun finishOutline() {
        val area = capture?.closeOutline() ?: return
        note = "Surface : ${squareMetres(area)}."
        step = Step.CEILING
    }

    private fun place(aim: CameraRay) {
        val room = capture ?: return
        when (val t = tool ?: return) {
            is Tool.Opening -> {
                if (aims.isEmpty()) {
                    aims += aim
                    return
                }
                val first = aims.first()
                aims.clear()
                val size = room.addOpening(t.kind, first, aim)
                note = "${french(t.kind)} : ${metres(size.width)} × ${metres(size.height)}."
                tool = null
            }
            is Tool.Equipment -> {
                room.addFixture(t.kind, aim)
                note = "${french(t.kind)} ajouté. Vise pour en placer un autre."
            }
            is Tool.Network -> aims += aim
        }
    }

    private fun use(chosen: Tool) {
        tool = chosen
        aims.clear()
        note = ""
        refresh()
    }

    private fun chooseEquipment() {
        val kinds = fixtureKinds()
        choose("Équipement à placer", kinds.map(::french)) { use(Tool.Equipment(kinds[it])) }
    }

    private fun chooseNetwork() {
        val systems = systemKinds()
        choose("Réseau à tracer", systems.map(::french)) { i ->
            choose(french(systems[i]), listOf("Visible : je le suis au viseur", "Caché dans le mur : tracé supposé")) { hidden ->
                use(Tool.Network(systems[i], hidden == 1))
            }
        }
    }

    private fun undo() {
        note = ""
        val room = capture
        when (step) {
            Step.FLOOR -> Unit
            Step.ALIGN -> if (aims.isEmpty()) step = Step.FLOOR else aims.clear()
            Step.CORNERS -> if (room?.undoCorner() != true) step = Step.FLOOR
            Step.CEILING -> { room?.reopen(); step = Step.CORNERS }
            Step.DETAILS -> when {
                aims.isNotEmpty() -> aims.removeAt(aims.lastIndex)
                tool != null -> tool = null
                room?.undoItem() != true -> step = Step.CEILING
            }
        }
        refresh()
    }

    private fun next() {
        note = ""
        try {
            val t = tool
            when {
                step == Step.CORNERS -> finishOutline()
                t is Tool.Network -> {
                    val length = capture?.addRun(t.system, aims.toList(), t.hidden) ?: return
                    note = "${french(t.system)} : ${metres(length)}."
                    aims.clear()
                    tool = null
                }
                step == Step.DETAILS -> ask("Nom de la pièce", "Pièce ${home.rooms().size + 1}", action = ::saveRoom)
            }
        } catch (e: HomeException) {
            note = explain(e)
        }
        refresh()
    }

    private fun saveRoom(name: String) {
        val done = capture ?: return
        try {
            val area = home.addRoom(done, name.ifEmpty { "Pièce" }, WALL_THICKNESS)
            Store.save(this)
            note = "$name enregistrée : ${squareMetres(area)}. Va dans la pièce suivante."
            capture = null
            tool = null
            aims.clear()
            step = Step.FLOOR
            main.feel(true)
        } catch (e: HomeException) {
            main.feel(false)
            note = explain(e)
        }
        refresh()
    }

    private fun refresh() {
        val room = capture
        val count = room?.corners().orEmpty()
        val t = tool
        renderer.findFloor = step == Step.FLOOR
        guide.home = placement?.let { placementMatrix(it).toFloatArray() }
        guide.floor = room?.floor() ?: 0.0
        guide.ceiling = room?.ceiling()
        guide.corners = count
        guide.closed = step == Step.CEILING || step == Step.DETAILS
        guide.placed = room?.drawings().orEmpty().map { it.points }
        guide.pending = emptyList()
        map.visibility = if (step == Step.ALIGN) View.VISIBLE else View.GONE
        tools.visibility = if (step == Step.DETAILS && t == null) View.VISIBLE else View.GONE
        back.enable(step != Step.FLOOR)
        if (sight == null) main.enable(false)
        next.enable(
            when {
                t is Tool.Network -> aims.size >= 2
                step == Step.CORNERS -> count.size >= 3
                else -> step == Step.DETAILS
            },
        )
        next.text = when {
            t is Tool.Network -> "Finir le tracé"
            step == Step.DETAILS -> "Terminer la pièce"
            else -> "Suivant"
        }
        main.text = when (step) {
            Step.FLOOR -> "Valider le sol"
            Step.ALIGN -> if (aims.isEmpty()) "Marquer le coin A" else "Marquer le coin B"
            Step.CORNERS -> "Marquer le coin"
            Step.CEILING -> "Mesurer la hauteur"
            Step.DETAILS -> when (t) {
                null -> "Choisis quoi ajouter"
                is Tool.Opening -> if (aims.isEmpty()) "Marquer le 1er coin" else "Marquer le coin opposé"
                is Tool.Equipment -> "Placer ici"
                is Tool.Network -> "Ajouter un point"
            }
        }
        refreshText()
        guide.invalidate()
    }

    private fun refreshText() {
        val hint = when (step) {
            Step.FLOOR -> "Bouge doucement, puis vise le sol."
            Step.ALIGN -> "Vise au sol le coin ${if (aims.isEmpty()) "A" else "B"} du plan."
            Step.CORNERS -> "Vise chaque coin au sol en faisant le tour. Reviens sur le premier pour fermer."
            Step.CEILING -> "Vise l'endroit où un mur touche le plafond."
            Step.DETAILS -> when (val t = tool) {
                null -> "Ajoute portes, fenêtres, équipements et tuyaux, ou termine."
                is Tool.Opening -> "${french(t.kind)} : vise deux coins opposés."
                is Tool.Equipment -> "${french(t.kind)} : vise son centre."
                is Tool.Network -> "${french(t.system)} : vise chaque coude du tracé."
            }
        }
        setText(if (note.isEmpty()) hint else "$note\n$hint")
    }

    /** Setting the same text again would lay out the screen at every frame. */
    private fun setText(text: String) {
        if (status.text.toString() != text) status.text = text
    }

    private companion object { const val WALL_THICKNESS = 0.1 }
}
