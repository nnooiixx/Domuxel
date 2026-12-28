package app.domuxel

import android.graphics.Color as Paper
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.ElementInfo
import uniffi.domuxel_ffi.ElementKind
import uniffi.domuxel_ffi.Home
import uniffi.domuxel_ffi.HomeException
import uniffi.domuxel_ffi.Vec3
import uniffi.domuxel_ffi.floorMaterials
import uniffi.domuxel_ffi.wallMaterials
import java.io.ByteArrayOutputStream

/** 3D view, 2D plan, quantities, corrections and exports. */
class ViewerActivity : ComponentActivity() {
    private lateinit var home: Home
    private lateinit var model: ModelView

    /** The home lives in Rust: this number tells the interface to read it again. */
    private var version by mutableIntStateOf(0)
    private var level by mutableStateOf<Int?>(null)
    private var mode by mutableIntStateOf(0)
    private var picked by mutableStateOf<ElementInfo?>(null)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val opened = Store.open(this, intent)
        if (opened == null) {
            finish()
            return
        }
        home = opened.second
        enableEdgeToEdge()
        model = ModelView(this)
        model.onTap = ::tap
        setContent { DomuxelTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        if (!::model.isInitialized) return
        model.onResume()
        version++ // rooms may have been added since
    }

    override fun onPause() {
        if (::model.isInitialized) model.onPause()
        super.onPause()
    }

    private fun tap(ray: CameraRay) {
        // Start under the section, or the finger would touch walls that are not drawn.
        val cut = model.cutHeight()
        val from = if (cut != null && ray.origin.z > cut && ray.dir.z < 0) {
            val t = (cut - ray.origin.z) / ray.dir.z
            Vec3(ray.origin.x + ray.dir.x * t, ray.origin.y + ray.dir.y * t, cut)
        } else ray.origin
        picked = home.pick(level?.toUInt(), CameraRay(from, ray.dir))
    }

    private fun change(action: () -> Unit) {
        try {
            action()
            Store.save(this)
            picked = picked?.let { home.element(it.id) }
        } catch (e: HomeException) {
            Toast.makeText(this, explain(e), Toast.LENGTH_LONG).show()
        }
        version++
    }

    @Composable
    private fun Screen() {
        val l = look
        val board = remember { GlassBoard(model.glass, model::requestRender) }
        val levels = remember(version) { home.levels() }
        val rooms = remember(version) { home.rooms() }
        var section by remember { mutableFloatStateOf(1f) }
        var sharing by remember { mutableStateOf(false) }
        if ((level ?: 0) >= levels.size) level = null
        LaunchedEffect(l.dark) {
            model.glass.tint = if (l.dark) floatArrayOf(0.13f, 0.14f, 0.16f, 0.5f) else floatArrayOf(1f, 1f, 1f, 0.45f)
            model.backdrop = if (l.dark) Backdrop(floatArrayOf(0.045f, 0.05f, 0.065f), floatArrayOf(0.10f, 0.105f, 0.125f), floatArrayOf(0.42f, 0.43f, 0.46f))
            else Backdrop(floatArrayOf(0.93f, 0.94f, 0.965f), floatArrayOf(0.985f, 0.985f, 0.99f), floatArrayOf(0.17f, 0.18f, 0.20f))
        }
        var framed by remember { mutableStateOf<Int?>(-1) }
        LaunchedEffect(version, level, picked?.id) {
            model.show(home.viewerVertices(level?.toUInt(), picked?.id), framed != level)
            framed = level
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView({ model }, Modifier.fillMaxSize())
            if (mode == 1) PlanPage(levels.getOrNull(level ?: 0)?.id)
            if (mode == 2) Quantities()
            Row(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp, 8.dp).fillMaxWidth(),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                GlassButton(board, R.drawable.ic_back, "Retour", back()) { finish() }
                Column(
                    Modifier.weight(1f).height(48.dp).glass(board, 24.dp).then(back()).padding(horizontal = 16.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Label(home.name(), 15, weight = FontWeight.SemiBold, lines = 1)
                    Label(
                        if (rooms.isEmpty()) "Aucune pièce" else squareMetres(rooms.sumOf { it.area }), 12, color = l.soft, lines = 1,
                    )
                }
                GlassButton(board, R.drawable.ic_share, "Partager", back(), enabled = rooms.isNotEmpty()) { sharing = true }
            }
            if (mode == 0) Column(
                Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 70.dp, end = 16.dp),
                Arrangement.spacedBy(10.dp),
            ) {
                GlassButton(board, R.drawable.ic_undo, "Annuler") { if (home.undo()) { picked = null; change {} } }
                GlassButton(board, R.drawable.ic_redo, "Rétablir") { if (home.redo()) { picked = null; change {} } }
                GlassButton(board, R.drawable.ic_plus, "Ajouter une pièce") {
                    val file = Store.open(this@ViewerActivity, intent)?.first ?: return@GlassButton
                    startActivity(Store.intent(this@ViewerActivity, CaptureActivity::class.java, file))
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp, 10.dp)
                    .fillMaxWidth().glass(board, 30.dp).then(back(30)).padding(12.dp),
            ) {
                AnimatedVisibility(mode != 2 && levels.size > 1, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    val names = (if (mode == 0) listOf("Tout") else emptyList()) + levels.map { it.name }
                    val at = if (mode == 0) (level?.plus(1) ?: 0) else (level ?: 0)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
                        names.forEachIndexed { i, name ->
                            val on = i == at
                            Box(
                                Modifier.press { level = if (mode == 0) (i - 1).takeIf { it >= 0 } else i }.height(38.dp).clip(CircleShape)
                                    .background(fade(on, l.ink, l.fill)).padding(horizontal = 16.dp),
                                Alignment.Center,
                            ) { Label(name, 14, weight = FontWeight.SemiBold, color = fade(on, l.card, l.ink), lines = 1) }
                        }
                    }
                }
                AnimatedVisibility(mode == 0 && rooms.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Row(Modifier.padding(start = 8.dp, end = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Glyph(R.drawable.ic_cut, "Coupe", 20.dp, if (section < 0.995f) Accent else l.soft)
                        Slider(
                            section, { section = it; model.section = it }, Modifier.padding(start = 12.dp).weight(1f).height(36.dp),
                            valueRange = 0.06f..1f,
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Accent, inactiveTrackColor = l.fill),
                            thumb = { Box(Modifier.size(26.dp).background(Color.White, CircleShape).border(0.5.dp, Color(0x22000000), CircleShape)) },
                        )
                    }
                }
                Segments(listOf("3D", "Plan", "Métré"), mode, Modifier.fillMaxWidth()) { mode = it }
            }
        }
        picked?.let { Inspector(it) }
        if (sharing) ShareSheet { sharing = false }
    }

    /** Over a page instead of the 3D view, there is no surface to draw the glass. */
    @Composable
    private fun back(radius: Int = 24): Modifier =
        if (mode == 0) Modifier else Modifier.clip(RoundedCornerShape(radius.dp)).background(look.card)

    @Composable
    private fun PlanPage(id: String?) {
        val l = look
        val font = remember { resources.getFont(R.font.inter_medium) }
        val painter = remember(version, id, l.dark) { id?.let { PlanPainter(home, it, l.dark, font) } }
        var zoom by remember { mutableFloatStateOf(1f) }
        var move by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize().background(l.page).pointerInput(Unit) {
                detectTransformGestures { _, pan, scale, _ ->
                    zoom = (zoom * scale).coerceIn(1f, 6f)
                    move = if (zoom == 1f) Offset.Zero else move + pan
                }
            },
        ) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = move.x; translationY = move.y }) {
                val m = 22.dp.toPx()
                val area = RectF(m, 120.dp.toPx(), size.width - m, size.height - 170.dp.toPx())
                drawIntoCanvas { painter?.draw(it.nativeCanvas, area, density) }
            }
        }
    }

    @Composable
    private fun Quantities() {
        val l = look
        val rooms = remember(version) { home.rooms() }
        val networks = remember(version) { home.networks() }
        LazyColumn(
            Modifier.fillMaxSize().background(l.page),
            contentPadding = WindowInsets.safeDrawing.add(WindowInsets(20.dp, 78.dp, 20.dp, 96.dp)).asPaddingValues(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Figure(squareMetres(rooms.sumOf { it.area }), "Surface au sol", Modifier.weight(1f))
                    Figure(squareMetres(rooms.sumOf { it.wallArea }), "Murs à peindre", Modifier.weight(1f))
                }
            }
            items(rooms, key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(l.card).padding(18.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Label(r.name, 19, Modifier.weight(1f), FontWeight.SemiBold, lines = 1)
                        Label(squareMetres(r.area), 19, weight = FontWeight.SemiBold)
                    }
                    Label(r.level, 14, Modifier.padding(bottom = 12.dp), color = l.soft)
                    Row(Modifier.fillMaxWidth()) {
                        Detail("Hauteur", metres(r.height), Modifier.weight(1f))
                        Detail("Volume", String.format(java.util.Locale.FRANCE, "%.0f m³", r.volume), Modifier.weight(1f))
                        Detail("Murs", squareMetres(r.wallArea), Modifier.weight(1f))
                    }
                }
            }
            if (networks.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(l.card)) {
                    Label("Réseaux", 19, Modifier.padding(18.dp, 16.dp, 18.dp, 4.dp), FontWeight.SemiBold)
                    networks.forEach { n -> Cell(french(n.system), icon(n.system)) { Label(metres(n.length), 16, color = l.soft) } }
                }
            }
        }
    }

    @Composable
    private fun Figure(value: String, name: String, modifier: Modifier) =
        Column(modifier.clip(RoundedCornerShape(26.dp)).background(look.card).padding(18.dp)) {
            Label(value, 28, weight = FontWeight.Bold, lines = 1)
            Label(name, 14, Modifier.padding(top = 2.dp), color = look.soft)
        }

    @Composable
    private fun Detail(name: String, value: String, modifier: Modifier) = Column(modifier) {
        Label(name, 12, color = look.soft)
        Label(value, 15, weight = FontWeight.SemiBold)
    }

    @Composable
    private fun Inspector(e: ElementInfo) = Sheet({ picked = null }) {
        var renaming by remember(e.id) { mutableStateOf(false) }
        var name by remember(e.id, e.name) { mutableStateOf(e.name) }
        val title = when (e.kind) { ElementKind.ROOM -> e.name; ElementKind.WALL -> "Mur"; else -> french(e.subtype) }
        val detail = when (e.kind) {
            ElementKind.ROOM -> squareMetres(e.size.x)
            ElementKind.WALL -> "${metres(e.size.x)} de long, ${metres(e.size.y)} d'épaisseur"
            ElementKind.OPENING -> "${metres(e.size.x)} × ${metres(e.size.z)}"
            ElementKind.FIXTURE -> "Touche une valeur pour la corriger"
            ElementKind.RUN -> metres(e.size.x)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(title, 26, weight = FontWeight.Bold, lines = 1)
                Label(detail, 15, Modifier.padding(top = 2.dp), color = look.soft)
            }
            if (e.kind == ElementKind.ROOM) Box(
                Modifier.press { renaming = !renaming }.size(44.dp).clip(CircleShape).background(look.fill), Alignment.Center,
            ) { Glyph(R.drawable.ic_edit, "Renommer", 19.dp) }
        }
        if (renaming) {
            Spacer(Modifier.height(14.dp))
            NameField(name, { name = it }) {
                if (name.isNotBlank()) change { home.rename(e.id, name.trim()) }
                renaming = false
            }
        }
        Spacer(Modifier.height(18.dp))
        when (e.kind) {
            ElementKind.ROOM -> {
                Group { Measure("Hauteur sous plafond", e.size.z) { v -> change { home.setCeilingHeight(e.id, v) } } }
                Materials("Sol", floorMaterials(), e.subtype) { m -> change { home.setFloor(e.id, m) } }
                Materials("Tous les murs", wallMaterials(), null) { m -> change { home.setRoomWalls(e.id, m) } }
            }
            ElementKind.WALL -> Materials("Type de mur", wallMaterials(), e.subtype) { m -> change { home.setWall(e.id, m) } }
            ElementKind.FIXTURE -> Group {
                fun resize(x: Double = e.size.x, y: Double = e.size.y, z: Double = e.size.z) = change { home.resizeFixture(e.id, Vec3(x, y, z)) }
                Measure("Largeur", e.size.x) { resize(x = it) }
                Line()
                Measure("Profondeur", e.size.y) { resize(y = it) }
                Line()
                Measure("Hauteur", e.size.z) { resize(z = it) }
            }
            ElementKind.RUN -> if (e.hidden) Label(
                "Tracé supposé. Ne t'y fie pas avant de percer.", 15,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Accent.copy(alpha = 0.16f)).padding(16.dp), FontWeight.Medium,
            )
            ElementKind.OPENING -> Unit
        }
        Spacer(Modifier.height(18.dp))
        Pill("Supprimer", Modifier.fillMaxWidth(), R.drawable.ic_trash, Tone.Danger) { change { home.remove(e.id) } }
        Label("Tu peux annuler avec la flèche en haut à droite.", 13, Modifier.fillMaxWidth().padding(top = 10.dp), color = look.soft, align = TextAlign.Center)
    }

    @Composable
    private fun Materials(title: String, keys: List<String>, current: String?, set: (String) -> Unit) {
        Label(title, 14, Modifier.padding(top = 18.dp, bottom = 10.dp, start = 4.dp), FontWeight.SemiBold, look.soft)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
            for (key in keys) Column(Modifier.press { set(key) }.width(66.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(58.dp).border(2.5.dp, if (key == current) Accent else Color.Transparent, CircleShape), Alignment.Center) {
                    Box(Modifier.size(48.dp).background(swatch(key), CircleShape).border(0.6.dp, look.line, CircleShape))
                }
                Label(french(key), 12, Modifier.padding(top = 4.dp), color = if (key == current) look.ink else look.soft, align = TextAlign.Center, lines = 1)
            }
        }
    }

    private fun swatch(key: String) = Color(
        when (key) {
            "plasterboard" -> 0xFFF0EDE6
            "brick" -> 0xFFA9604B
            "concrete", "concrete_block" -> 0xFF9C9C99
            "stone" -> 0xFFB5AA93
            "timber", "parquet" -> 0xFFB48B64
            "laminate" -> 0xFFCBAD8A
            "tiled", "glass" -> 0xFFC9DFE6
            "tile" -> 0xFFD3D7D8
            "carpet" -> 0xFFA3A3AA
            "vinyl" -> 0xFFA99F8F
            else -> 0xFFC4C4C8
        },
    )

    @Composable
    private fun ShareSheet(onDismiss: () -> Unit) = Sheet(onDismiss) {
        val name = home.name().replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "maison" }
        val me = this@ViewerActivity
        Label("Partager", 26, Modifier.padding(bottom = 16.dp), FontWeight.Bold)
        Group {
            Cell("Plan coté", R.drawable.ic_plan, onClick = { onDismiss(); Store.share(me, "$name.pdf", "application/pdf", pdf()) }) { Tag("PDF") }
            Line()
            Cell("Modèle 3D", R.drawable.ic_cube, onClick = { onDismiss(); Store.share(me, "$name.glb", "model/gltf-binary", home.exportGlb()) }) { Tag("GLB") }
            Line()
            Cell("Métré pour tableur", R.drawable.ic_report, onClick = { onDismiss(); Store.share(me, "$name.csv", "text/csv", home.csv().toByteArray()) }) { Tag("CSV") }
        }
    }

    @Composable
    private fun Tag(text: String) = Label(text, 14, weight = FontWeight.Medium, color = look.soft)

    /** One A4 landscape page per level. */
    private fun pdf(): ByteArray {
        val document = PdfDocument()
        val bold = resources.getFont(R.font.inter_semibold)
        val plain = resources.getFont(R.font.inter_regular)
        home.levels().forEachIndexed { i, l ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(842, 595, i + 1).create())
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Paper.BLACK; textSize = 17f; typeface = bold }
            page.canvas.drawText("${home.name()} · ${l.name}", 36f, 42f, text)
            text.textSize = 8f
            text.typeface = plain
            page.canvas.drawText("Mesures indicatives prises au téléphone avec Domuxel. À vérifier avant travaux.", 36f, 575f, text)
            PlanPainter(home, l.id, false, plain).draw(page.canvas, RectF(36f, 60f, 806f, 555f), 0.9f)
            document.finishPage(page)
        }
        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }
}
