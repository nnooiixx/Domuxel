package app.domuxel

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import uniffi.domuxel_ffi.PlanPoint
import uniffi.domuxel_ffi.Placement
import uniffi.domuxel_ffi.Vec3
import uniffi.domuxel_ffi.fixtureKinds
import uniffi.domuxel_ffi.placementFromFloor
import uniffi.domuxel_ffi.placementMatrix
import uniffi.domuxel_ffi.systemKinds
import java.util.EnumSet
import java.util.concurrent.atomic.AtomicReference

/** Captures rooms by aiming. Volume down does the same as the main button. */
class CaptureActivity : ComponentActivity() {
    private enum class Step { FLOOR, ALIGN, CORNERS, CEILING, DETAILS }

    /** What the next aims are for, once the room itself is measured. */
    private sealed class Tool(val key: String) {
        class Opening(key: String) : Tool(key)
        class Equipment(key: String) : Tool(key)
        class Network(key: String, val hidden: Boolean) : Tool(key)
    }

    private enum class Panel { EQUIPMENT, NETWORK, NAME, WHERE }

    private lateinit var home: Home
    private lateinit var file: String
    private lateinit var surface: GLSurfaceView
    private lateinit var renderer: ArRenderer
    private lateinit var guide: Overlay

    private var session: Session? = null
    private var installRequested = false
    private var detector: Detector? = null

    // What the interface shows.
    private var step by mutableStateOf(Step.FLOOR)
    private var tool by mutableStateOf<Tool?>(null)
    private var note by mutableStateOf("")
    private var trouble by mutableStateOf<String?>("Démarrage de la caméra…")
    private var usable by mutableStateOf(false)
    private var closing by mutableStateOf(false)
    private var corners by mutableStateOf<List<PlanPoint>>(emptyList())
    private var marks by mutableIntStateOf(0)
    private var guess by mutableStateOf<Found?>(null)
    private var panel by mutableStateOf<Panel?>(null)
    private var torch by mutableStateOf(false)
    private var magnet by mutableStateOf(true)

    /** Valid as long as this screen lives: a new AR session needs a new one. */
    private var placement: Placement? = null
    private var anchor by mutableStateOf<AnchorWall?>(null)
    private var anchorLevel: String? = null
    private var floor = 0.0
    private var capture: Capture? = null
    private val aims = mutableListOf<CameraRay>()

    private val steady = Steady()
    private val incoming = AtomicReference<Sight?>()
    private var sight: Sight.Good? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) trouble = "Autorise la caméra dans les réglages du téléphone."
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val opened = Store.open(this, intent)
        if (opened == null) {
            finish()
            return
        }
        file = opened.first
        home = opened.second
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        guide = Overlay(this)
        renderer = ArRenderer(this, Glass(resources.displayMetrics.density), { display?.rotation ?: 0 }) { fresh ->
            // If the interface is late, skip frames instead of queueing them.
            if (incoming.getAndSet(fresh) == null) runOnUiThread { incoming.getAndSet(null)?.let(::look) }
        }
        surface = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setEGLConfigChooser(PlainConfig)
            setRenderer(renderer)
        }
        setContent { DomuxelTheme(dark = true) { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        if (!::surface.isInitialized) return
        surface.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            trouble = "La caméra sert à mesurer la pièce. Les images ne quittent pas ton téléphone."
            permission.launch(Manifest.permission.CAMERA)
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
        } catch (e: UnavailableException) {
            trouble = "La réalité augmentée n'est pas disponible (${e.javaClass.simpleName})."
        } catch (e: FatalException) {
            session = null
            trouble = "La réalité augmentée n'a pas démarré. Mets à jour « Services Google Play pour la RA », puis redémarre le téléphone."
        } catch (e: CameraNotAvailableException) {
            session?.close()
            session = null
            trouble = "Caméra occupée. Ferme les autres applications photo et reviens ici."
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
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
        config.focusMode = Config.FocusMode.AUTO
        config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        config.lightEstimationMode = Config.LightEstimationMode.DISABLED
        config.flashMode = if (torch) Config.FlashMode.TORCH else Config.FlashMode.OFF
        session.configure(config)
    }

    override fun onPause() {
        super.onPause()
        if (!::surface.isInitialized) return
        surface.onPause() // stop drawing before the session is paused
        renderer.session = null
        session?.pause()
        steady.clear()
    }

    override fun onDestroy() {
        detector?.close()
        session?.close()
        super.onDestroy()
    }

    override fun onKeyDown(code: Int, event: KeyEvent?): Boolean {
        if (code != KeyEvent.KEYCODE_VOLUME_DOWN || panel != null) return super.onKeyDown(code, event)
        if (event?.repeatCount == 0 && usable) act()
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
                guide.found = emptyList()
                guess = null
                usable = false
                trouble = fresh.reason
            }
            is Sight.Good -> {
                trouble = null
                sight = fresh
                steady.add(fresh.time, fresh.aim)
                val at = if (step == Step.CORNERS) capture?.preview(fresh.aim, walls(fresh)) else null
                guide.preview = at?.let { PlanPoint(it.x, it.y) }
                guide.magnet = at?.magnet == true
                closing = step == Step.CORNERS && capture?.closes(fresh.aim) == true
                usable = when (step) {
                    Step.FLOOR -> fresh.floor != null
                    Step.CORNERS -> at != null
                    Step.DETAILS -> tool != null && capture?.surface(fresh.aim) != null
                    else -> true
                }
                if (tool is Tool.Network || tool is Tool.Opening) {
                    guide.pending = (aims + fresh.aim).mapNotNull { capture?.surface(it) }
                }
                guide.viewProjection = fresh.viewProjection
                guide.ready = usable && steady.isStill()
            }
        }
        guide.invalidate()
    }

    private fun walls(seen: Sight.Good) = if (magnet) seen.walls else emptyList()

    private fun feel(ok: Boolean) {
        surface.performHapticFeedback(if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
    }

    /** The main button: records whatever the reticle is on. */
    private fun act() {
        val seen = sight ?: return
        val aim = steady.aim() ?: return
        note = ""
        attempt {
            when (step) {
                Step.FLOOR -> {
                    floor = seen.floor ?: return
                    val known = placement
                    when {
                        known != null -> begin(known)
                        home.rooms().isEmpty() -> begin(placementFromFloor(floor))
                        else -> panel = Panel.WHERE
                    }
                }
                Step.ALIGN -> align(aim)
                Step.CORNERS -> {
                    val room = capture ?: return
                    if (room.closes(aim)) finishOutline() else room.addCorner(aim, walls(seen))
                }
                Step.CEILING -> {
                    val height = capture?.setCeiling(aim) ?: return
                    note = "Plafond à ${metres(height)}"
                    step = Step.DETAILS
                }
                Step.DETAILS -> place(aim)
            }
        }
    }

    private inline fun attempt(action: () -> Unit) {
        try {
            action()
            feel(true)
        } catch (e: HomeException) {
            feel(false)
            note = explain(e)
        }
        refresh()
    }

    private fun begin(where: Placement) {
        placement = where
        capture = Capture(where, floor)
        renderer.pinHere() // measurements follow ARCore's corrections from here
        step = Step.CORNERS
    }

    private fun align(aim: CameraRay) {
        val wall = anchor ?: return
        aims += aim
        if (aims.size < 2) return
        val (a, b) = aims.toList()
        aims.clear()
        begin(home.align(wall, floor, a, b))
        note = "Position retrouvée"
    }

    private fun finishOutline() {
        val area = capture?.closeOutline() ?: return
        note = squareMetres(area)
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
                val size = room.addOpening(t.key, first, aim)
                note = "${french(t.key)} : ${metres(size.width)} × ${metres(size.height)}"
                tool = null
            }
            is Tool.Equipment -> {
                room.addFixture(t.key, aim)
                note = "${french(t.key)} : ajouté"
            }
            is Tool.Network -> aims += aim
        }
    }

    /** Places what the camera recognised, from the foot of its frame: that is where it touches the floor. */
    private fun accept(found: Found) {
        val seen = sight ?: return
        val inverse = FloatArray(16)
        if (!Matrix.invertM(inverse, 0, seen.viewProjection, 0)) return
        val x = 2 * found.box.centerX() / surface.width - 1
        val y = 1 - 2 * (found.box.bottom - found.box.height() * 0.12f) / surface.height
        fun through(z: Float): FloatArray {
            val p = FloatArray(4)
            Matrix.multiplyMV(p, 0, inverse, 0, floatArrayOf(x, y, z, 1f), 0)
            return FloatArray(3) { p[it] / p[3] }
        }
        val (near, far) = through(-1f) to through(1f)
        val dir = Vec3((far[0] - near[0]).toDouble(), (far[1] - near[1]).toDouble(), (far[2] - near[2]).toDouble())
        attempt {
            capture?.addFixture(found.kind, CameraRay(seen.aim.origin, dir))
            note = "${french(found.kind)} : ajouté"
        }
    }

    private fun use(chosen: Tool) {
        tool = chosen
        aims.clear()
        note = ""
        panel = null
        refresh()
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
        val t = tool
        when {
            step == Step.CORNERS -> attempt { finishOutline() }
            t is Tool.Network -> attempt {
                val length = capture?.addRun(t.key, aims.toList(), t.hidden) ?: return
                note = "${french(t.key)} : ${metres(length)}"
                aims.clear()
                tool = null
            }
            t is Tool.Equipment -> { tool = null; refresh() }
            step == Step.DETAILS -> panel = Panel.NAME
        }
    }

    private fun saveRoom(name: String) {
        val done = capture ?: return
        panel = null
        attempt {
            val area = home.addRoom(done, name, WALL_THICKNESS)
            Store.save(this)
            note = "$name : ${squareMetres(area)}"
            capture = null
            tool = null
            aims.clear()
            step = Step.FLOOR
        }
    }

    /** Copies the state of the capture to the interface. */
    private fun refresh() {
        val room = capture
        corners = room?.corners().orEmpty()
        marks = aims.size
        renderer.findFloor = step == Step.FLOOR
        guide.home = placement?.let { placementMatrix(it).toFloatArray() }
        guide.floor = room?.floor() ?: 0.0
        guide.ceiling = room?.ceiling()
        guide.corners = corners
        guide.closed = step == Step.CEILING || step == Step.DETAILS
        guide.placed = room?.drawings().orEmpty().map { it.points }
        guide.pending = emptyList()
        // Recognition runs only when it can be used, to spare the battery.
        val watch = step == Step.DETAILS && tool == null
        if (watch && detector == null) detector = runCatching { Detector(this) { runOnUiThread { recognised(it) } } }.getOrNull()
        renderer.detector = if (watch) detector else null
        if (!watch) recognised(emptyList())
        guide.invalidate()
    }

    private fun recognised(found: List<Found>) {
        if (renderer.detector == null && found.isNotEmpty()) return // a late answer
        guide.found = found
        guess = found.filter { it.box.contains(surface.width / 2f, surface.height / 2f) }.minByOrNull { it.box.width() * it.box.height() }
    }

    private fun hint(): String {
        val t = tool
        return when (step) {
            Step.FLOOR -> "Bouge doucement, puis vise le sol"
            Step.ALIGN -> "Vise au sol le coin ${if (marks == 0) "A" else "B"} du plan"
            Step.CORNERS -> if (closing) "Ferme la pièce" else if (corners.isEmpty()) "Vise un premier coin, au sol" else "Vise le coin suivant, en faisant le tour"
            Step.CEILING -> "Vise le haut d'un mur, contre le plafond"
            Step.DETAILS -> when (t) {
                null -> "Ajoute des éléments, ou termine"
                is Tool.Opening -> if (marks == 0) "${french(t.key)} : vise un coin" else "Vise le coin opposé"
                is Tool.Equipment -> "${french(t.key)} : vise son centre"
                is Tool.Network -> "${french(t.key)} : vise chaque coude"
            }
        }
    }

    @Composable
    private fun Screen() {
        val board = remember { GlassBoard(renderer.glass) }
        Box(Modifier.fillMaxSize()) {
            AndroidView({ surface }, Modifier.fillMaxSize())
            AndroidView({ guide }, Modifier.fillMaxSize())
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp, 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassButton(board, R.drawable.ic_close, "Fermer") { finish() }
                    Instructions(board, Modifier.weight(1f))
                    GlassButton(board, R.drawable.ic_cube, "Voir en 3D") {
                        startActivity(Store.intent(this@CaptureActivity, ViewerActivity::class.java, file))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween) {
                    if (step == Step.ALIGN) Anchor(board) else if (corners.size >= 2) MiniMap(board) else Spacer(Modifier)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(board, R.drawable.ic_torch, "Lampe", on = torch) {
                            session?.let { torch = !torch; configure(it) }
                        }
                        if (step == Step.CORNERS) GlassButton(board, R.drawable.ic_magnet, "Aimant sur les murs", on = magnet) { magnet = !magnet }
                    }
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp, 10.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                guess?.let { g ->
                    Row(
                        Modifier.padding(bottom = 14.dp).press { accept(g) }.height(50.dp).clip(CircleShape).background(Color.White).padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(R.drawable.ic_sparkles, null, 20.dp, Accent)
                        Label("${french(g.kind)} : placer", 16, Modifier.padding(start = 10.dp), FontWeight.SemiBold, Color.Black)
                    }
                }
                Column(Modifier.fillMaxWidth().glass(board, 38.dp).padding(vertical = 16.dp)) {
                    if (step == Step.DETAILS && tool == null) Tools()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f), Alignment.CenterStart) { Side("Annuler", R.drawable.ic_undo, step != Step.FLOOR) { undo() } }
                        Shutter()
                        Box(Modifier.weight(1f), Alignment.CenterEnd) {
                            val t = tool
                            val ready = when {
                                t is Tool.Network -> marks >= 2
                                t is Tool.Opening -> false
                                step == Step.CORNERS -> corners.size >= 3
                                else -> step == Step.DETAILS
                            }
                            Side(if (step == Step.CORNERS) "Fermer" else "Terminer", R.drawable.ic_check, ready) { next() }
                        }
                    }
                }
            }
        }
        when (panel) {
            Panel.EQUIPMENT -> Equipment()
            Panel.NETWORK -> Networks()
            Panel.WHERE -> Where()
            Panel.NAME -> NameSheet("Nom de la pièce", "Pièce ${home.rooms().size + 1}", "Enregistrer", { panel = null }, ::saveRoom)
            null -> Unit
        }
    }

    @Composable
    private fun Instructions(board: GlassBoard, modifier: Modifier) = Column(
        modifier.heightIn(min = 48.dp).glass(board, 24.dp).padding(16.dp, 11.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedContent(trouble ?: hint(), label = "hint") {
            Label(it, 15, Modifier.fillMaxWidth(), FontWeight.SemiBold, align = TextAlign.Center)
        }
        if (note.isNotEmpty() && trouble == null) Label(note, 14, Modifier.padding(top = 2.dp), FontWeight.Medium, Accent, TextAlign.Center)
        val at = when (step) { Step.FLOOR, Step.ALIGN -> 0; Step.CORNERS -> 1; Step.CEILING -> 2; Step.DETAILS -> 3 }
        Row(Modifier.padding(top = 9.dp), Arrangement.spacedBy(5.dp)) {
            repeat(4) { Box(Modifier.size(if (it == at) 18.dp else 6.dp, 6.dp).background(if (it <= at) Accent else look.line, CircleShape)) }
        }
    }

    @Composable
    private fun Shutter() {
        val label = when (step) {
            Step.FLOOR -> "Valider le sol"
            Step.CEILING -> "Mesurer la hauteur"
            Step.CORNERS -> if (closing) "Fermer la pièce" else "Marquer le coin"
            else -> "Marquer"
        }
        Box(
            Modifier.press(usable) { act() }.size(80.dp).alpha(if (usable) 1f else 0.38f).border(4.dp, Color.White, CircleShape).padding(8.dp)
                .background(fade(closing, Color(0xFF30D158), Color.White), CircleShape),
            Alignment.Center,
        ) { Glyph(if (closing) R.drawable.ic_check else R.drawable.ic_plus, label, 28.dp, Color.Black) }
    }

    @Composable
    private fun Side(text: String, icon: Int, enabled: Boolean, onClick: () -> Unit) = Column(
        Modifier.press(enabled, onClick).alpha(if (enabled) 1f else 0.3f).width(82.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(46.dp).background(look.fill, CircleShape), Alignment.Center) { Glyph(icon, null) }
        Label(text, 12, Modifier.padding(top = 5.dp), FontWeight.Medium, lines = 1)
    }

    @Composable
    private fun Tools() = Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 16.dp), Arrangement.spacedBy(8.dp),
    ) {
        for (key in listOf("door", "window", "passage")) Chip(french(key), icon(key)) { use(Tool.Opening(key)) }
        Chip("Équipement", R.drawable.ic_equipment) { panel = Panel.EQUIPMENT }
        Chip("Réseau", R.drawable.ic_pipe) { panel = Panel.NETWORK }
    }

    @Composable
    private fun Chip(text: String, icon: Int, onClick: () -> Unit) = Row(
        Modifier.press(onClick = onClick).height(44.dp).clip(CircleShape).background(look.fill).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, null, 19.dp)
        Label(text, 14, Modifier.padding(start = 8.dp), FontWeight.SemiBold, lines = 1)
    }

    /** The outline so far, seen from above. */
    @Composable
    private fun MiniMap(board: GlassBoard) = Canvas(Modifier.size(104.dp).glass(board, 26.dp).padding(16.dp)) {
        val x0 = corners.minOf { it.x }
        val x1 = corners.maxOf { it.x }
        val y0 = corners.minOf { it.y }
        val y1 = corners.maxOf { it.y }
        val scale = minOf(size.width / maxOf(x1 - x0, 0.1), size.height / maxOf(y1 - y0, 0.1))
        val path = Path()
        corners.forEachIndexed { i, p ->
            val x = (size.width / 2 + (p.x - (x0 + x1) / 2) * scale).toFloat()
            val y = (size.height / 2 - (p.y - (y0 + y1) / 2) * scale).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (step != Step.CORNERS) path.close()
        drawPath(path, Accent, style = Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }

    /** Which two corners to aim at, to find a saved home again. */
    @Composable
    private fun Anchor(board: GlassBoard) {
        val painter = remember(anchor) { anchorLevel?.let { PlanPainter(home, it, true) } }
        Canvas(Modifier.size(220.dp).glass(board, 30.dp)) {
            val m = 26.dp.toPx()
            drawIntoCanvas { painter?.draw(it.nativeCanvas, android.graphics.RectF(m, m, size.width - m, size.height - m), density, anchor, false) }
        }
    }

    @Composable
    private fun Equipment() = Sheet({ panel = null }) {
        val kinds = remember { fixtureKinds() }
        Label("Équipement", 26, Modifier.padding(bottom = 16.dp), FontWeight.Bold)
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(kinds) { key ->
                Column(Modifier.press { use(Tool.Equipment(key)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(60.dp).clip(RoundedCornerShape(20.dp)).background(look.fill), Alignment.Center) { Glyph(icon(key), null, 25.dp) }
                    Label(french(key), 12, Modifier.padding(top = 6.dp), align = TextAlign.Center, lines = 2, color = look.soft)
                }
            }
        }
    }

    @Composable
    private fun Networks() = Sheet({ panel = null }) {
        var hidden by remember { mutableIntStateOf(0) }
        val kinds = remember { systemKinds() }
        Label("Réseau", 26, Modifier.padding(bottom = 16.dp), FontWeight.Bold)
        Segments(listOf("Visible", "Caché dans le mur"), hidden, Modifier.fillMaxWidth()) { hidden = it }
        Label(
            if (hidden == 0) "Suis le tuyau ou le câble au viseur." else "Un tracé supposé s'affiche en transparence. Ne t'y fie pas avant de percer.",
            14, Modifier.padding(4.dp, 10.dp, 4.dp, 14.dp), color = look.soft,
        )
        Group {
            kinds.forEachIndexed { i, key ->
                if (i > 0) Line()
                Cell(french(key), icon(key), onClick = { use(Tool.Network(key, hidden == 1)) })
            }
        }
    }

    @Composable
    private fun Where() = Sheet({ panel = null }) {
        Label("Dans quelle pièce es-tu ?", 26, weight = FontWeight.Bold)
        Label("Vise ensuite deux de ses coins pour retrouver ta position.", 15, Modifier.padding(top = 6.dp, bottom = 16.dp), color = look.soft)
        Group {
            home.rooms().forEachIndexed { i, room ->
                if (i > 0) Line()
                Cell(room.name, onClick = {
                    anchorLevel = home.levels().firstOrNull { it.name == room.level }?.id
                    anchor = home.anchorWall(room.id)
                    aims.clear()
                    step = Step.ALIGN
                    panel = null
                    refresh()
                }) { Label(room.level, 14, color = look.soft) }
            }
        }
    }

    private companion object { const val WALL_THICKNESS = 0.1 }
}
