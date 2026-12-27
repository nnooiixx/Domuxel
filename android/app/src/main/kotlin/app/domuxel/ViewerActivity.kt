package app.domuxel

import android.app.Activity
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.ElementInfo
import uniffi.domuxel_ffi.ElementKind
import uniffi.domuxel_ffi.Home
import uniffi.domuxel_ffi.HomeException
import uniffi.domuxel_ffi.Vec3
import uniffi.domuxel_ffi.floorMaterials
import uniffi.domuxel_ffi.wallMaterials
import java.io.ByteArrayOutputStream

/** 3D view, 2D plan, corrections and exports. */
class ViewerActivity : Activity() {
    private lateinit var home: Home
    private lateinit var model: ModelView
    private lateinit var plan: PlanView
    private lateinit var title: TextView
    private lateinit var mode: Button
    private lateinit var header: LinearLayout
    private lateinit var levelBar: FrameLayout
    private var level: Int? = null
    private var flat = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val opened = Store.open(this, intent)
        if (opened == null) {
            finish()
            return
        }
        home = opened.second
        model = ModelView(this) { tap(it) }
        plan = PlanView(this).apply { setBackgroundColor(INK) }
        title = centred("", 16f)
        levelBar = FrameLayout(this)
        mode = button("Plan 2D") { flat = !flat; refresh(false) }
        header = column(title, levelBar).apply { setBackgroundColor(PANEL) }
        val bottom = column(
            row(button("Annuler") { if (home.undo()) changed() }, button("Rétablir") { if (home.redo()) changed() }, mode),
            row(button("Métré") { report() }, button("Partager", primary = true) { share() }),
        ).apply { setBackgroundColor(PANEL) }
        show(FrameLayout(this).apply {
            addView(model, fill())
            addView(plan, fill())
            addView(header, edge(Gravity.TOP))
            addView(bottom, edge(Gravity.BOTTOM))
        }) { barTop, barBottom ->
            header.setPadding(dp(8), barTop + dp(10), dp(8), dp(8))
            bottom.setPadding(dp(8), dp(8), dp(8), dp(8) + barBottom)
            plan.insetTop = barTop + dp(110)
            plan.insetBottom = barBottom + dp(130)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::home.isInitialized) return
        model.onResume()
        refresh(false) // rooms may have been added since
    }

    override fun onPause() {
        if (::home.isInitialized) model.onPause()
        super.onPause()
    }

    private fun changed() {
        Store.save(this)
        refresh(false)
    }

    private fun refresh(frame: Boolean, selected: String? = null) {
        val levels = home.levels()
        if ((level ?: 0) >= levels.size) level = null
        val rooms = home.rooms()
        title.text = if (rooms.isEmpty()) "${home.name()} : aucune pièce"
        else "${home.name()} · ${squareMetres(rooms.sumOf { it.area })}" + if (flat) "" else "\nTouche un élément pour le modifier"
        // A plan shows one level at a time.
        val current = if (flat) level ?: 0 else level
        val buttons = levels.mapIndexed { i, l -> button(l.name, primary = current == i) { level = i; refresh(true) } }
        val all = button("Tout", primary = current == null) { level = null; flat = false; refresh(true) }
        levelBar.removeAllViews()
        if (levels.isNotEmpty()) levelBar.addView(chips(listOf(all) + buttons))
        mode.text = if (flat) "Vue 3D" else "Plan 2D"
        plan.visibility = if (flat) View.VISIBLE else View.GONE
        // A GLSurfaceView draws in its own window, so hide it rather than cover it.
        model.visibility = if (flat) View.GONE else View.VISIBLE
        if (flat) plan.show(home, levels.getOrNull(current ?: 0)?.id)
        else model.show(home.viewerVertices(level?.toUInt(), selected), frame)
    }

    private fun tap(ray: CameraRay) {
        val found = home.pick(level?.toUInt(), ray) ?: return
        refresh(false, found.id)
        edit(found)
    }

    private fun edit(e: ElementInfo) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        val heading: String
        when (e.kind) {
            ElementKind.ROOM -> {
                heading = "${e.name} · ${squareMetres(e.size.x)}\nHauteur ${metres(e.size.z)} · ${french(e.subtype)}"
                actions += "Renommer" to { ask("Nom de la pièce", e.name) { v -> if (v.isNotEmpty()) change { home.rename(e.id, v) } } }
                actions += "Hauteur sous plafond" to {
                    ask("Hauteur en mètres", plain(e.size.z), true) { v -> number(v) { change { home.setCeilingHeight(e.id, it) } } }
                }
                actions += "Type de sol" to { material("Type de sol", floorMaterials()) { home.setFloor(e.id, it) } }
                actions += "Type de tous les murs" to { material("Type de mur", wallMaterials()) { home.setRoomWalls(e.id, it) } }
            }
            ElementKind.WALL -> {
                heading = "Mur · ${french(e.subtype)}\n${metres(e.size.x)} × ${metres(e.size.z)}, épaisseur ${metres(e.size.y)}"
                actions += "Type de mur" to { material("Type de mur", wallMaterials()) { home.setWall(e.id, it) } }
            }
            ElementKind.OPENING -> heading = "${french(e.subtype)}\n${metres(e.size.x)} × ${metres(e.size.z)}"
            ElementKind.FIXTURE -> {
                heading = "${french(e.subtype)}\nL ${metres(e.size.x)} · P ${metres(e.size.y)} · H ${metres(e.size.z)}"
                actions += "Modifier les dimensions" to { resize(e) }
            }
            ElementKind.RUN -> heading = "${french(e.subtype)} · ${metres(e.size.x)}" +
                if (e.hidden) "\nTracé supposé : ne pas s'y fier avant de percer." else ""
        }
        actions += "Supprimer" to {
            val what = if (e.kind == ElementKind.ROOM) "Supprimer « ${e.name} » et tout son contenu ?" else "Supprimer cet élément ?"
            confirm(what, "Supprimer") { change { home.remove(e.id) } }
        }
        val heads = label(heading, 18f).apply { setPadding(dp(24), dp(20), dp(24), dp(8)) }
        dialog("").setCustomTitle(heads)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .setOnDismissListener { refresh(false) }.show()
    }

    private fun plain(v: Double) = metres(v).removeSuffix(" m")

    private fun number(text: String, action: (Double) -> Unit) {
        val v = parseNumber(text)
        if (v == null) toast("Nombre non reconnu") else action(v)
    }

    private fun material(title: String, keys: List<String>, set: (String) -> Unit) =
        choose(title, keys.map(::french)) { i -> change { set(keys[i]) } }

    private fun resize(e: ElementInfo) {
        ask("Largeur en mètres", plain(e.size.x), true) { w -> number(w) { width ->
            ask("Profondeur en mètres", plain(e.size.y), true) { d -> number(d) { depth ->
                ask("Hauteur en mètres", plain(e.size.z), true) { h -> number(h) { height ->
                    change { home.resizeFixture(e.id, Vec3(width, depth, height)) }
                } }
            } }
        } }
    }

    private fun change(action: () -> Unit) {
        try {
            action()
            changed()
        } catch (e: HomeException) {
            toast(explain(e))
        }
    }

    private fun report() {
        val lines = home.rooms().map {
            "${it.name} (${it.level})\n   Sol ${squareMetres(it.area)} · Hauteur ${metres(it.height)}\n" +
                "   Murs à peindre ${squareMetres(it.wallArea)}"
        } + home.networks().map { "${french(it.system)} : ${metres(it.length)}" }
        dialog("Métré").setMessage(lines.joinToString("\n\n").ifEmpty { "Aucune pièce" }).setPositiveButton("Fermer", null).show()
    }

    private fun share() {
        if (home.rooms().isEmpty()) {
            toast("Aucune pièce à partager")
            return
        }
        val name = home.name().replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "maison" }
        choose("Partager", listOf("Plan coté (PDF)", "Modèle 3D (GLB)", "Métré pour tableur (CSV)")) {
            when (it) {
                0 -> Store.share(this, "$name.pdf", "application/pdf", pdf())
                1 -> Store.share(this, "$name.glb", "model/gltf-binary", home.exportGlb())
                else -> Store.share(this, "$name.csv", "text/csv", home.csv().toByteArray())
            }
        }
    }

    /** One A4 landscape page per level. */
    private fun pdf(): ByteArray {
        val document = PdfDocument()
        home.levels().forEachIndexed { i, l ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(842, 595, i + 1).create())
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 16f }
            page.canvas.drawText("${home.name()} · ${l.name}", 36f, 40f, text)
            text.textSize = 8f
            page.canvas.drawText("Mesures indicatives prises au téléphone avec Domuxel. À vérifier avant travaux.", 36f, 575f, text)
            PlanPainter(home, l.id, false).draw(page.canvas, RectF(36f, 60f, 806f, 555f), 0.9f)
            document.finishPage(page)
        }
        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }
}
