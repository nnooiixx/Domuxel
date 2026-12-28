@file:OptIn(ExperimentalMaterial3Api::class)

package app.domuxel

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The palette. One accent, everything else is neutral. */
class Look(
    val dark: Boolean, val page: Color, val card: Color, val ink: Color, val soft: Color, val line: Color, val fill: Color,
)

val Accent = Color(0xFFFF951F)
val Danger = Color(0xFFFF453A)
private val Day = Look(
    false, Color(0xFFF2F2F7), Color.White, Color(0xFF1C1C1E), Color(0xFF6C6C70), Color(0x1F3C3C43), Color(0x14767680),
)
private val Night = Look(
    true, Color(0xFF0B0B0D), Color(0xFF1C1C1F), Color(0xFFF5F5F7), Color(0xFF9A9AA1), Color(0x2EEBEBF5), Color(0x30767680),
)
val LocalLook = staticCompositionLocalOf { Day }
val look: Look @Composable get() = LocalLook.current

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_bold, FontWeight.Bold),
)

@Composable
fun DomuxelTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val l = if (dark) Night else Day
    val scheme = if (dark) darkColorScheme(primary = Accent, surface = l.card, background = l.page, onSurface = l.ink)
    else lightColorScheme(primary = Accent, surface = l.card, background = l.page, onSurface = l.ink)
    MaterialTheme(colorScheme = scheme) { CompositionLocalProvider(LocalLook provides l, content = content) }
}

@Composable
fun Label(
    text: String, size: Int, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal,
    color: Color = look.ink, align: TextAlign? = null, lines: Int = Int.MAX_VALUE,
) = Text(
    text, modifier, color, fontSize = size.sp, fontWeight = weight, fontFamily = Inter, textAlign = align,
    // Large text needs tighter letters.
    letterSpacing = (if (size >= 28) -0.028f * size else if (size >= 18) -0.016f * size else -0.006f * size).sp,
    lineHeight = (size * if (size >= 28) 1.12f else 1.32f).sp, maxLines = lines, overflow = TextOverflow.Ellipsis,
)

@Composable
fun Glyph(icon: Int, label: String?, size: Dp = 22.dp, tint: Color = look.ink) =
    Icon(painterResource(icon), label, Modifier.size(size), tint)

/** Shrinks slightly under the finger, like a physical key. */
fun Modifier.press(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (down) 0.955f else 1f, spring(0.55f, Spring.StiffnessMedium), label = "press")
    val touch = LocalHapticFeedback.current
    scale(size).clickable(source, null, enabled, role = Role.Button) {
        touch.performHapticFeedback(HapticFeedbackType.ContextClick)
        onClick()
    }
}

/** Tells the 3D or camera surface where to draw frosted glass. */
class GlassBoard(private val glass: Glass, private val redraw: () -> Unit = {}) {
    private val panes = LinkedHashMap<Any, Pane>()
    fun put(key: Any, pane: Pane) {
        if (panes[key] == pane) return
        panes[key] = pane
        send()
    }
    fun remove(key: Any) {
        panes.remove(key)
        send()
    }
    private fun send() {
        glass.panes = panes.values.toList()
        redraw()
    }
}

fun Modifier.glass(board: GlassBoard, radius: Dp): Modifier = composed {
    val key = remember { Any() }
    val r = with(LocalDensity.current) { radius.toPx() }
    DisposableEffect(board) { onDispose { board.remove(key) } }
    onGloballyPositioned {
        val at = it.positionInRoot()
        board.put(key, Pane(at.x, at.y, it.size.width.toFloat(), it.size.height.toFloat(), r))
    }
}

/** Round glass button. */
@Composable
fun GlassButton(
    board: GlassBoard, icon: Int, label: String, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true,
    size: Dp = 48.dp, onClick: () -> Unit,
) = Box(
    modifier.press(enabled, onClick).size(size).glass(board, size / 2).alpha(if (enabled) 1f else 0.35f),
    Alignment.Center,
) { Glyph(icon, label, tint = if (on) Accent else look.ink) }

enum class Tone { Main, Quiet, Danger }

@Composable
fun Pill(
    text: String, modifier: Modifier = Modifier, icon: Int? = null, tone: Tone = Tone.Quiet, enabled: Boolean = true, onClick: () -> Unit,
) {
    val l = look
    val ink = when (tone) { Tone.Main -> if (l.dark) Color.Black else Color.White; Tone.Quiet -> l.ink; Tone.Danger -> Danger }
    val back = when (tone) { Tone.Main -> l.ink; Tone.Quiet -> l.fill; Tone.Danger -> Danger.copy(alpha = 0.12f) }
    Row(
        modifier.press(enabled, onClick).alpha(if (enabled) 1f else 0.4f).height(54.dp).clip(CircleShape).background(back)
            .padding(horizontal = 24.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Glyph(icon, null, 20.dp, ink)
            Spacer(Modifier.width(9.dp))
        }
        Label(text, 16, weight = FontWeight.SemiBold, color = ink, lines = 1)
    }
}

/** Choice between a few values, with a thumb that slides. */
@Composable
fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) =
    BoxWithConstraints(modifier.height(40.dp).clip(CircleShape).background(look.fill).padding(3.dp)) {
        val width = maxWidth / options.size
        val x by animateDpAsState(width * selected, spring(0.8f, 500f), label = "thumb")
        Box(
            Modifier.offset(x = x).width(width).fillMaxHeight().shadow(3.dp, CircleShape)
                .background(if (look.dark) Color(0xFF5B5B61) else Color.White, CircleShape),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, name ->
                Box(Modifier.width(width).fillMaxHeight().press { onSelect(i) }, Alignment.Center) {
                    Label(name, 14, weight = if (i == selected) FontWeight.SemiBold else FontWeight.Medium, lines = 1)
                }
            }
        }
    }

@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), containerColor = look.card, contentColor = look.ink,
    scrimColor = Color.Black.copy(alpha = 0.28f),
    dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 14.dp).size(38.dp, 5.dp).background(look.line, CircleShape)) },
) { Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 24.dp), content = content) }

/** Rounded group of rows. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(look.fill), content = content)

@Composable
fun Line() = Box(Modifier.padding(start = 18.dp).fillMaxWidth().height(0.6.dp).background(look.line))

@Composable
fun Cell(title: String, icon: Int? = null, tint: Color = look.ink, onClick: (() -> Unit)? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier)
        .heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Glyph(icon, null, 21.dp, tint)
        Spacer(Modifier.width(14.dp))
    }
    Label(title, 16, Modifier.weight(1f), FontWeight.Medium, tint)
    end()
}

/** A length that can be typed, or adjusted by whole centimetres. */
@Composable
fun Measure(title: String, value: Double, step: Double = 0.05, onChange: (Double) -> Unit) = Cell(title) {
    val shown = metres(value).removeSuffix(" m")
    var text by remember(value) { mutableStateOf(shown) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun commit() {
        val v = parseNumber(text)
        if (v == null) text = shown else if (kotlin.math.abs(v - value) > 0.0005) onChange(v)
    }
    Knob(R.drawable.ic_minus, "Moins") { onChange(value - step) }
    BasicTextField(
        text, { text = it.take(6) },
        Modifier.width(66.dp).onFocusChanged { if (focused && !it.isFocused) commit(); focused = it.isFocused },
        textStyle = TextStyle(look.ink, 17.sp, FontWeight.SemiBold, fontFamily = Inter, textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }), singleLine = true, cursorBrush = SolidColor(Accent),
    )
    Knob(R.drawable.ic_plus, "Plus") { onChange(value + step) }
}

@Composable
private fun Knob(icon: Int, label: String, onClick: () -> Unit) =
    Box(Modifier.press(onClick = onClick).size(36.dp).clip(CircleShape).background(look.fill), Alignment.Center) { Glyph(icon, label, 17.dp) }

@Composable
fun NameField(text: String, onChange: (String) -> Unit, onDone: () -> Unit) = BasicTextField(
    text, { onChange(it.take(60)) },
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(look.fill).padding(horizontal = 18.dp, vertical = 17.dp),
    textStyle = TextStyle(look.ink, 18.sp, FontWeight.Medium, fontFamily = Inter), singleLine = true, cursorBrush = SolidColor(Accent),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
)

/** Asks for a name. */
@Composable
fun NameSheet(title: String, initial: String, action: String, onDismiss: () -> Unit, onName: (String) -> Unit) = Sheet(onDismiss) {
    var text by remember { mutableStateOf(initial) }
    fun send() { onName(text.trim().ifEmpty { initial }) }
    Label(title, 26, weight = FontWeight.Bold)
    Spacer(Modifier.height(18.dp))
    NameField(text, { text = it }, ::send)
    Spacer(Modifier.height(16.dp))
    Pill(action, Modifier.fillMaxWidth(), tone = Tone.Main, onClick = ::send)
}

@Composable
fun ConfirmSheet(title: String, detail: String, action: String, onDismiss: () -> Unit, onYes: () -> Unit) = Sheet(onDismiss) {
    Label(title, 24, weight = FontWeight.Bold)
    Label(detail, 16, Modifier.padding(top = 8.dp, bottom = 22.dp), color = look.soft)
    Pill(action, Modifier.fillMaxWidth(), R.drawable.ic_trash, Tone.Danger, onClick = onYes)
    Spacer(Modifier.height(10.dp))
    Pill("Annuler", Modifier.fillMaxWidth(), onClick = onDismiss)
}

@Composable
fun fade(on: Boolean, a: Color, b: Color): Color = animateColorAsState(if (on) a else b, label = "colour").value

/** Slider from 0 to 1. Touching anywhere on it moves the thumb there. */
@Composable
fun Track(value: Float, colour: Color, modifier: Modifier = Modifier, onChange: (Float) -> Unit) = BoxWithConstraints(
    modifier.height(36.dp).pointerInput(Unit) {
        val half = 13.dp.toPx()
        fun at(x: Float) = ((x - half) / (size.width - 2 * half)).coerceIn(0f, 1f)
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            onChange(at(down.position.x))
            drag(down.id) {
                it.consume()
                onChange(at(it.position.x))
            }
        }
    },
    Alignment.CenterStart,
) {
    val x = (maxWidth - 26.dp) * value
    Box(Modifier.fillMaxWidth().height(5.dp).background(look.fill, CircleShape))
    Box(Modifier.width(x + 13.dp).height(5.dp).background(colour, CircleShape))
    Box(Modifier.offset(x = x).size(26.dp).shadow(4.dp, CircleShape).background(Color.White, CircleShape))
}
