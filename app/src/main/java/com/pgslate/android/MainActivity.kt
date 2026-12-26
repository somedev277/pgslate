package com.pgslate.android

import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.pgslate.android.ui.components.ToastHost
import com.pgslate.android.ui.screens.ConnectionEditorScreen
import com.pgslate.android.ui.screens.ConnectionsScreen
import com.pgslate.android.ui.screens.CreateTableScreen
import com.pgslate.android.ui.screens.DatabaseScreen
import com.pgslate.android.ui.screens.TableScreen
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.ui.theme.PgSlateTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PgSlateTheme(vm.theme) { App(vm) }
        }
    }
}

/** Profundidad de cada pantalla: decide si la transición avanza o regresa. */
private fun Screen.depth(): Int = when (this) {
    Screen.Connections -> 0
    is Screen.EditConnection, Screen.Database -> 1
    is Screen.Table, is Screen.CreateTable -> 2
    is Screen.Record -> 3
}

private fun Screen.key(): String = javaClass.name + when (this) {
    is Screen.Table -> "#" + state.id
    is Screen.Record -> "#" + state.id
    is Screen.EditConnection -> profile?.id ?: "nueva"
    else -> ""
}

/** Una pantalla viva en la pila. [p] va de 0 (dentro del botón que la abrió) a 1 (pantalla completa). */
private class NavEntry(val screen: Screen, val key: String, val origin: TransformOrigin, initial: Float) {
    val p = Animatable(initial)
    var exiting by mutableStateOf(false)
    /** Ya terminó de entrar: el contenido pesado (cuadrículas) puede aparecer sin trabar la animación. */
    var settled by mutableStateOf(initial >= 1f)
    /** Foto pequeña y desenfocada de la pantalla, tomada al empezar a cerrarse. */
    var blurred by mutableStateOf<ImageBitmap?>(null)
}

/**
 * Desenfoque barato: reduce la foto a ~120 px de ancho y la desenfoca en el procesador (≈1 ms). Dibujada ampliada
 * se ve borrosa sin que la GPU tenga que desenfocar la pantalla completa en cada cuadro.
 */
private fun smallBlur(src: ImageBitmap): ImageBitmap {
    val a = src.asAndroidBitmap().let { if (it.config == android.graphics.Bitmap.Config.HARDWARE) it.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else it }
    val w = 120
    val h = (a.height * w / a.width.toFloat()).toInt().coerceAtLeast(1)
    val small = android.graphics.Bitmap.createScaledBitmap(a, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    repeat(3) {
        boxBlur(px, tmp, w, h, 2, horizontal = true)
        boxBlur(tmp, px, w, h, 2, horizontal = false)
    }
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    out.setPixels(px, 0, w, 0, 0, w, h)
    return out.asImageBitmap()
}

private fun boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val n = if (horizontal) w else h
    val lines = if (horizontal) h else w
    val div = 2 * r + 1
    for (line in 0 until lines) {
        var sa = 0; var sr = 0; var sg = 0; var sb = 0
        fun at(i: Int): Int { val k = i.coerceIn(0, n - 1); return if (horizontal) src[line * w + k] else src[k * w + line] }
        for (i in -r..r) { val c = at(i); sa += c ushr 24; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
        for (i in 0 until n) {
            val idx = if (horizontal) line * w + i else i * w + line
            dst[idx] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
            val o = at(i - r); val ni = at(i + r + 1)
            sa += (ni ushr 24) - (o ushr 24); sr += ((ni shr 16) and 255) - ((o shr 16) and 255)
            sg += ((ni shr 8) and 255) - ((o shr 8) and 255); sb += (ni and 255) - (o and 255)
        }
    }
}

/** true cuando la pantalla terminó su animación de entrada. */
val LocalScreenSettled = androidx.compose.runtime.compositionLocalOf { true }

private val enterSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 360f)
private val exitSpring = spring<Float>(dampingRatio = 1f, stiffness = 520f)

@Composable
fun App(vm: AppViewModel) {
    val c = Nv.c
    val view = LocalView.current
    val cfg = LocalConfiguration.current
    val immersive = cfg.screenHeightDp < 520
    LaunchedEffect(c.dark, immersive) {
        val win = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(win, view).apply {
            isAppearanceLightStatusBars = !c.dark
            isAppearanceLightNavigationBars = !c.dark
            // En horizontal la pantalla es baja: se ocultan las barras del sistema y vuelven deslizando desde el borde.
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Último punto tocado (en fracción de la pantalla): de ahí nace la siguiente pantalla.
    val touch = remember { floatArrayOf(0.5f, 0.5f) }
    val scope = rememberCoroutineScope()
    val entries = remember { mutableStateListOf(vm.stack.first().let { NavEntry(it, it.key(), TransformOrigin.Center, 1f) }) }
    var gestureP by remember { mutableFloatStateOf(0f) }
    var gestureKey by remember { mutableStateOf<String?>(null) }
    var gestureDir by remember { mutableFloatStateOf(1f) }

    // Las pantallas de abajo se quedan armadas: regresar solo anima la de arriba, sin reconstruir nada.
    val keys = vm.stack.map { it.key() }
    LaunchedEffect(keys) {
        entries.filter { !it.exiting && it.key !in keys }.forEach { e ->
            e.exiting = true
            scope.launch {
                e.p.animateTo(0f, exitSpring)
                entries.remove(e)
                if (gestureKey == e.key) { gestureKey = null; gestureP = 0f }
            }
        }
        vm.stack.forEach { s ->
            val k = s.key()
            if (entries.none { it.key == k && !it.exiting }) {
                val e = NavEntry(s, k, TransformOrigin(touch[0], touch[1]), 0f)
                entries.add(e)
                scope.launch {
                    // El primer cuadro arma la pantalla nueva (lo más pesado); la animación empieza después,
                    // así no se come sus primeros cuadros.
                    withFrameNanos { }; withFrameNanos { }
                    e.p.animateTo(1f, enterSpring)
                    e.settled = true
                }
            }
        }
    }

    // Gesto atrás predictivo: la pantalla sigue al dedo; al soltar se encoge de vuelta hacia su botón.
    PredictiveBackHandler(enabled = vm.stack.size > 1) { progress ->
        gestureKey = entries.lastOrNull { !it.exiting }?.key
        try {
            progress.collect { e ->
                gestureDir = if (e.swipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 1f else -1f
                gestureP = e.progress
            }
            vm.back()
        } catch (e: CancellationException) {
            animate(gestureP, 0f, animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f)) { v, _ -> gestureP = v }
            gestureKey = null
        }
    }

    Box(
        Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touch[0] = (down.position.x / size.width).coerceIn(0f, 1f)
                touch[1] = (down.position.y / size.height).coerceIn(0f, 1f)
            }
        },
    ) {
        val hi = Color.White.copy(alpha = if (c.dark) .18f else .8f)
        val line = c.line
        entries.forEachIndexed { i, e ->
            key(e.key) {
                val above = entries.getOrNull(i + 1)
                val snap = androidx.compose.ui.graphics.rememberGraphicsLayer()
                // Al empezar a cerrarse: una sola foto de la pantalla, desenfocada fuera del hilo de la interfaz.
                LaunchedEffect(e.exiting) {
                    if (e.exiting && e.blurred == null && android.os.Build.VERSION.SDK_INT >= 28) {
                        runCatching {
                            val img = snap.toImageBitmap()
                            e.blurred = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { smallBlur(img) }
                        }
                    }
                }
                Box(
                    Modifier.fillMaxSize().zIndex(i.toFloat())
                        .graphicsLayer {
                            val p = e.p.value.coerceAtLeast(0f)
                            val g = if (e.key == gestureKey) gestureP else 0f
                            val ap = above?.p?.value?.coerceIn(0f, 1f) ?: 0f
                            val ag = if (above != null && above.key == gestureKey) gestureP else 0f
                            // La de abajo retrocede un poco mientras la de arriba la cubre.
                            val behind = 1f - 0.06f * ap * (1f - ag)
                            val s = (0.1f + 0.9f * p) * (1f - 0.1f * g) * behind
                            scaleX = s; scaleY = s
                            transformOrigin = e.origin
                            translationX = gestureDir * 24.dp.toPx() * g
                            // La pantalla inmediata de abajo se sigue dibujando (tapada): así, al regresar, ya está
                            // lista y no se reconstruye en pleno cuadro. Las que están más abajo sí se apagan.
                            val twoAbove = entries.getOrNull(i + 2)
                            val buried = twoAbove != null && twoAbove.p.value >= 0.999f && !twoAbove.exiting &&
                                above != null && !above.exiting
                            alpha = (p * 3f).coerceIn(0f, 1f) * (if (buried) 0f else 1f)
                            val r = 60.dp.toPx() * (1f - p).coerceIn(0f, 1f) + 32.dp.toPx() * g
                            shape = RoundedCornerShape(r)
                            clip = r > 0.5f
                            // Al cerrarse se desenfoca mientras se encoge (Android 12+; en versiones anteriores no hace nada).
                            // Solo en la segunda mitad, cuando ya mide la mitad o menos: desenfocar la pantalla completa
                            // satura la GPU (sobre todo tras un rato quieto, cuando el teléfono la tiene a baja velocidad).
                        }
                        .drawWithContent {
                            drawContent()
                            val p = e.p.value.coerceIn(0f, 1f)
                            val g = if (e.key == gestureKey) gestureP else 0f
                            val r = 60.dp.toPx() * (1f - p) + 32.dp.toPx() * g
                            if (r > 0.5f) drawRoundRect(
                                Brush.verticalGradient(0f to hi, .25f to line, 1f to line),
                                cornerRadius = CornerRadius(r), style = Stroke(1.5.dp.toPx() / maxOf(0.2f, 0.1f + 0.9f * p)),
                            )
                        }
                        .drawWithContent {
                            snap.record { this@drawWithContent.drawContent() }
                            drawLayer(snap)
                            // En la segunda mitad del cierre aparece encima la versión desenfocada.
                            val b = e.blurred
                            if (b != null && e.exiting) {
                                val a = ((0.6f - e.p.value) / 0.45f).coerceIn(0f, 1f)
                                if (a > 0f) drawImage(b, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()),
                                    alpha = a, filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
                            }
                        }
                        .background(c.bg)
                        // Bloquea los toques hacia las pantallas de abajo.
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Final) } },
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalScreenSettled provides e.settled) {
                    when (val s = e.screen) {
                        Screen.Connections -> ConnectionsScreen(vm)
                        is Screen.EditConnection -> ConnectionEditorScreen(vm, s.profile)
                        Screen.Database -> DatabaseScreen(vm)
                        is Screen.Table -> TableScreen(vm, vm.db?.let { d -> d.tableTabs.getOrNull(d.activeTableTab) } ?: s.state)
                        is Screen.Record -> com.pgslate.android.ui.screens.RecordScreen(vm, s.state)
                        is Screen.CreateTable -> CreateTableScreen(vm, s.schema)
                    }
                    }
                }
            }
        }
        Box(Modifier.zIndex(1000f)) { ToastHost(vm.toast) }
    }
}
