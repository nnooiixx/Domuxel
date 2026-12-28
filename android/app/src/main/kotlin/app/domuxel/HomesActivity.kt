package app.domuxel

import android.content.Context
import android.graphics.RectF
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** First screen: the saved homes. */
class HomesActivity : ComponentActivity() {
    private var homes by mutableStateOf<List<HomeEntry>>(emptyList())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContent { DomuxelTheme { Screen() } }
    }

    override fun onResume() {
        super.onResume()
        homes = Store.list(this)
    }

    private fun <T> open(screen: Class<T>, file: String) = startActivity(Store.intent(this, screen, file))

    @Composable
    private fun Screen() {
        val l = look
        var naming by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf<HomeEntry?>(null) }
        var renaming by remember { mutableStateOf<HomeEntry?>(null) }
        var deleting by remember { mutableStateOf<HomeEntry?>(null) }
        Box(Modifier.fillMaxSize().background(l.page)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = WindowInsets.safeDrawing.add(WindowInsets(20.dp, 18.dp, 20.dp, 110.dp)).asPaddingValues(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Column(Modifier.padding(start = 2.dp, bottom = 4.dp)) {
                        Label("Domuxel", 38, weight = FontWeight.Bold)
                        Label("Ta maison en 3D, sur ton téléphone.", 17, Modifier.padding(top = 2.dp), color = l.soft)
                    }
                }
                items(homes, key = { it.file }) { Card(it, Modifier.animateItem()) { menu = it } }
                item(key = "example") { Example(homes.isEmpty()) }
            }
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(l.page.copy(alpha = 0f), l.page)))
                    .windowInsetsPadding(WindowInsets.navigationBars).padding(20.dp, 28.dp, 20.dp, 14.dp),
            ) {
                Pill(
                    "Nouvelle maison", Modifier.fillMaxWidth().shadow(16.dp, CircleShape, spotColor = Color.Black.copy(alpha = 0.35f)),
                    R.drawable.ic_plus, Tone.Main,
                ) { naming = true }
            }
        }
        if (naming) NameSheet("Nouvelle maison", "Ma maison", "Commencer", { naming = false }) {
            naming = false
            open(CaptureActivity::class.java, Store.create(this, it))
        }
        menu?.let { home ->
            Sheet({ menu = null }) {
                Label(home.name, 24, Modifier.padding(bottom = 16.dp), FontWeight.Bold)
                Group {
                    Cell("Capturer une pièce", R.drawable.ic_plus, onClick = { menu = null; open(CaptureActivity::class.java, home.file) })
                    Line()
                    Cell("Renommer", R.drawable.ic_edit, onClick = { menu = null; renaming = home })
                    Line()
                    Cell("Supprimer", R.drawable.ic_trash, Danger, { menu = null; deleting = home })
                }
            }
        }
        renaming?.let { home ->
            NameSheet("Renommer", home.name, "Enregistrer", { renaming = null }) {
                Store.rename(this, home.file, it)
                homes = Store.list(this)
                renaming = null
            }
        }
        deleting?.let { home ->
            ConfirmSheet("Supprimer « ${home.name} » ?", "Cette action est définitive.", "Supprimer", { deleting = null }) {
                Store.delete(this, home.file)
                homes = Store.list(this)
                deleting = null
            }
        }
    }

    @Composable
    private fun Card(home: HomeEntry, modifier: Modifier, onMenu: () -> Unit) = Column(
        modifier.press { open(ViewerActivity::class.java, home.file) }.fillMaxWidth()
            .clip(RoundedCornerShape(30.dp)).background(look.card),
    ) {
        val dates = remember { DateFormat.getDateInstance(DateFormat.LONG, Locale.FRANCE) }
        if (home.rooms > 0) Thumbnail(home)
        Row(Modifier.padding(start = 20.dp, end = 10.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(home.name, 20, weight = FontWeight.SemiBold, lines = 1)
                val rooms = if (home.rooms > 1) "${home.rooms} pièces" else "${home.rooms} pièce"
                Label(
                    if (home.rooms == 0) "Aucune pièce pour l'instant" else "$rooms · ${squareMetres(home.area)} · ${dates.format(Date(home.modified))}",
                    14, Modifier.padding(top = 2.dp), color = look.soft, lines = 1,
                )
            }
            Box(Modifier.press(onClick = onMenu).size(46.dp), Alignment.Center) { Glyph(R.drawable.ic_more, "Options", tint = look.soft) }
        }
    }

    @Composable
    private fun Thumbnail(home: HomeEntry) {
        val dark = look.dark
        val painter = remember(home, dark) { home.home.levels().firstOrNull()?.let { PlanPainter(home.home, it.id, dark) } }
        val top = if (dark) Color(0xFF2A2B30) else Color(0xFFE9EBF0)
        val bottom = if (dark) Color(0xFF1F2024) else Color(0xFFF4F5F8)
        Canvas(Modifier.fillMaxWidth().height(190.dp).background(Brush.verticalGradient(listOf(top, bottom)))) {
            val m = 24.dp.toPx()
            drawIntoCanvas { painter?.draw(it.nativeCanvas, RectF(m, m, size.width - m, size.height - m), density, words = false) }
        }
    }

    @Composable
    private fun Example(first: Boolean) = Column(
        Modifier.press { open(ViewerActivity::class.java, Store.demo(this)) }.fillMaxWidth()
            .clip(RoundedCornerShape(30.dp)).background(look.card),
    ) {
        Image(
            painterResource(if (look.dark) R.drawable.hero_dark else R.drawable.hero_light), null,
            Modifier.fillMaxWidth().aspectRatio(if (first) 4f / 3f else 2.1f), contentScale = ContentScale.Crop,
        )
        Row(Modifier.padding(20.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("Voir un exemple", 20, weight = FontWeight.SemiBold)
                Label("Explore une maison déjà capturée", 14, Modifier.padding(top = 2.dp), color = look.soft)
            }
            Glyph(R.drawable.ic_next, null, tint = look.soft)
        }
    }
}
