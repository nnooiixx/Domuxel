package app.domuxel

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.graphics.drawable.GradientDrawable
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** First screen: the saved homes. */
class HomesActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        list = column()
        val content = column(
            label("Domuxel", 34f, bold = true),
            label("Ta maison en 3D, sans Internet.", 16f, PALE).apply { setPadding(0, 0, 0, dp(20)) },
            button("Nouvelle maison", primary = true) {
                ask("Nom de la maison", "Ma maison") { name ->
                    val file = Store.create(this, name.ifEmpty { "Ma maison" })
                    startActivity(Store.intent(this, CaptureActivity::class.java, file))
                }
            }.also { it.minHeight = dp(60) },
            button("Voir un exemple") { view(Store.demo(this)) }
                .also { it.layoutParams = spaced(12) },
            list.apply { layoutParams = spaced(20) },
        )
        val scroll = ScrollView(this).apply { addView(content) }
        show(FrameLayout(this).apply { addView(scroll, fill()) }) { top, bottom ->
            content.setPadding(dp(20), top + dp(24), dp(20), bottom + dp(24))
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun spaced(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun view(file: String) = startActivity(Store.intent(this, ViewerActivity::class.java, file))

    private fun refresh() {
        list.removeAllViews()
        val dates = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.FRANCE)
        for (home in Store.list(this)) {
            val rooms = if (home.rooms > 1) "${home.rooms} pièces" else "${home.rooms} pièce"
            val card = column(
                label(home.name, 19f, bold = true),
                label("$rooms · ${squareMetres(home.area)} · ${dates.format(Date(home.modified))}", 14f, PALE),
                row(
                    button("Voir") { view(home.file) },
                    button("Capturer") { startActivity(Store.intent(this, CaptureActivity::class.java, home.file)) },
                    button("Supprimer") {
                        confirm("Supprimer « ${home.name} » ?", "Supprimer") {
                            Store.delete(this, home.file)
                            refresh()
                        }
                    },
                ).apply { setPadding(0, dp(8), 0, 0) },
            )
            card.background = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(20).toFloat(); setStroke(dp(1), CARD) }
            card.setPadding(dp(16), dp(14), dp(16), dp(10))
            list.addView(card, spaced(12))
        }
    }
}
