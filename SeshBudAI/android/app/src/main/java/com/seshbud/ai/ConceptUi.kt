package com.seshbud.ai

/**
 * Concept UI kit. Recreates Juan's SeshBud concept look natively:
 * drifting smoke, Bud orb artwork (1.9.0), glass panels, gradient logo,
 * sesh clock pill. Palette emerald/gold/amber only — no blue, no purple.
 */

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

// Cannabisy palette: deep forest, bud/leaf greens, amber haze, pistil
// orange-gold. No blue anywhere. 1.9.0: the surface/text tokens below are
// backed by paletteState so Dark / OLED / Light / System actually apply
// everywhere the tokens are read during composition, without threading a
// palette parameter through every screen.
internal data class SeshPalette(
    val bg: Color, val panel: Color, val border: Color,
    val text: Color, val muted: Color, val leaf: Color,
    val sheet: Color, val isLight: Boolean
)
internal val DarkPalette = SeshPalette(
    bg = Color(0xFF07130B), panel = Color(0x2416311E), border = Color(0x407FB069),
    text = Color(0xFFF0F7E8), muted = Color(0xFFA8C3A0), leaf = Color(0xFF7CF29A),
    sheet = Color(0xFF0A1F12), isLight = false)
internal val OledPalette = SeshPalette(
    bg = Color(0xFF000000), panel = Color(0x1F10261A), border = Color(0x407FB069),
    text = Color(0xFFF0F7E8), muted = Color(0xFFA8C3A0), leaf = Color(0xFF7CF29A),
    sheet = Color(0xFF000000), isLight = false)
internal val LightPalette = SeshPalette(
    bg = Color(0xFFF2F7E9), panel = Color(0xB3FFFFFF), border = Color(0x592E9E57),
    text = Color(0xFF14261A), muted = Color(0xFF4A6B52), leaf = Color(0xFF1E7A3C),
    sheet = Color(0xFFF7FBF0), isLight = true)
internal val paletteState = mutableStateOf(DarkPalette)
internal fun paletteFor(colorMode: String, systemDark: Boolean): SeshPalette = when (colorMode) {
    "oled" -> OledPalette
    "light" -> LightPalette
    "system" -> if (systemDark) DarkPalette else LightPalette
    else -> DarkPalette
}
internal val ConceptBg: Color get() = paletteState.value.bg
internal val GlassPanel: Color get() = paletteState.value.panel
internal val GlassBorder: Color get() = paletteState.value.border
internal val ConceptText: Color get() = paletteState.value.text
internal val ConceptMuted: Color get() = paletteState.value.muted
internal val SheetColor: Color get() = paletteState.value.sheet
internal val ConceptGold = Color(0xFFF5C542)
internal val LeafGreen: Color get() = paletteState.value.leaf
/** Raw (dark-mode) leaf, for accent identity comparisons / fixed accents. */
internal val LeafGreenRaw = Color(0xFF7CF29A)
internal val BudGreen = Color(0xFF2E9E57)
internal val DeepBud = Color(0xFF14532D)
internal val PistilOrange = Color(0xFFFF9E4F)
internal val AmberHaze = Color(0xFFFFC46B)

/** Secondary accent from the emerald/gold/amber/red family — no blue, no purple. */
internal fun accentPartner(accent: Color): Color = when {
    accent == LeafGreenRaw || accent == LeafGreen -> AmberHaze // chill leaf green -> amber haze
    accent == Color(0xFFFFC46B) -> Color(0xFFFF7A66) // creative amber haze -> coral red
    accent == PistilOrange -> ConceptGold // munchies pistil orange -> gold
    accent == Color(0xFFE8A33D) -> LeafGreen // sleepy deep amber -> leaf
    accent == Color(0xFFFF7A66) -> Color(0xFFFFC46B) // social coral red -> amber
    else -> AmberHaze
}

/**
 * Real smoke (2.0.0, realer: white-core lit wisps, 6-octave fbm, laminar->turbulent, exhale puffs + rings): thin wispy trails rising and curling like someone
 * smoking in a dark room — NOT fog blobs. API 33+: AGSL RuntimeShader with
 * domain-warped fbm; narrow gaussian plume columns whose centers sway and
 * warp more with height, widen + erode + dissipate as they rise, 3 depth
 * layers (different speed/scale/alpha), white-green/amber vibe tint.
 * API <33 fallback: procedurally generated value-noise alpha bitmap tiles
 * (plume-shaped, blurred by downscale/upscale) scrolling upward in
 * parallax layers. No hard-edged shapes anywhere.
 * Modes: Full / Subtle (lower alpha, slower, 2 layers) / Off.
 * Time only advances while the lifecycle is RESUMED.
 */
private const val SMOKE_AGSL = """
uniform float iTime;
uniform float2 iResolution;
uniform float3 tintA;
uniform float3 tintB;
uniform float intensity;
uniform float lightMode;
uniform float quality;

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}
float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), u.x),
               mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x), u.y);
}
float fbm(float2 p) {
    float v = 0.0;
    float a = 0.55;
    for (int i = 0; i < 6; i++) {
        v += a * vnoise(p);
        p = float2(p.x * 1.6 - p.y * 1.2, p.x * 1.2 + p.y * 1.6) + float2(3.7, 9.2);
        a *= 0.5;
    }
    return v;
}
// One depth layer: 3 thin plume columns rising from the bottom.
float plumeLayer(float2 uv, float seed, float speed, float scale, float baseWidth) {
    float h = 1.0 - uv.y;                       // height above bottom
    float rise = iTime * speed;
    // Domain warp grows with height: trails curl and break apart up top.
    float2 np = float2(uv.x * scale + seed * 17.0, h * scale * 0.9 - rise);
    float warp = fbm(np);
    float detail = fbm(np * 2.35 + float2(warp * 2.4, -rise * 0.6));
    float density = 0.0;
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float baseX = fract(seed * 0.37 + fi * 0.381966);
        float sway = sin(h * 5.2 - iTime * (0.35 + speed) + seed * 9.0 + fi * 2.4)
            * 0.045 * h;
        float cx = baseX + sway + (warp - 0.5) * (0.05 + 0.55 * h * h) + (detail - 0.5) * 0.22 * h * h;
        float width = baseWidth * (0.42 + h * 2.3);   // laminar thread low, spreads high
        float d = (uv.x - cx) / width;
        float column = exp(-d * d * 2.6);
        density += column;
    }
    // Erosion: fine fbm eats the trail, more with height -> dissipation.
    float erode = smoothstep(0.18, 0.92, detail + (1.0 - h) * 0.42 - h * 0.18);
    float heightFade = smoothstep(0.0, 0.10, h) * exp(-h * 1.35);
    return pow(clamp(density, 0.0, 1.2), 1.5) * erode * heightFade;
}
half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution;
    float aspect = iResolution.x / iResolution.y;
    float2 auv = float2(uv.x * aspect, uv.y);
    float d = 0.0;
    d += plumeLayer(auv, 0.13, 0.055, 3.1, 0.030) * 0.85;   // near, thin, slow
    d += plumeLayer(auv, 0.57, 0.085, 4.6, 0.022) * 0.60;   // mid
    if (quality > 0.5) {
        d += plumeLayer(auv, 0.91, 0.13, 6.8, 0.015) * 0.42; // far, fine, faster
    }
    // Whisper of ambient haze so the room itself feels smoky (very low).
    float haze = fbm(float2(auv.x * 2.2, (1.0 - uv.y) * 2.0 - iTime * 0.03));
    d += haze * haze * 0.10 * (1.0 - uv.y * 0.6);
    // Exhale puffs: periodic soft clouds drifting from orb/blunt height
    // (upper-centre) sideways and up, breaking into the trail field.
    float puffCycle = fract(iTime * 0.055);
    float2 puffC = float2(0.60 + puffCycle * 0.22, 0.30 - puffCycle * 0.20);
    float2 pd = (uv - puffC) * float2(aspect, 1.35);
    float puffN = fbm(auv * 5.0 + float2(-iTime * 0.05, iTime * 0.08));
    float puff = exp(-dot(pd, pd) * (14.0 - puffCycle * 8.0))
        * smoothstep(0.35, 0.85, puffN) * sin(puffCycle * 3.14159);
    d += puff * 0.55 * quality;
    // Occasional smoke ring expanding from the same source, very faint.
    float ringCycle = fract(iTime * 0.028 + 0.4);
    float ringR = 0.035 + ringCycle * 0.16;
    float ringD = abs(length((uv - float2(0.62, 0.28)) * float2(aspect, 1.25)) - ringR);
    float ring = exp(-ringD * ringD * 2600.0) * (1.0 - ringCycle)
        * smoothstep(0.4, 0.9, puffN) * quality;
    d += ring * 0.35;
    float alpha = clamp(d, 0.0, 1.0) * intensity;
    // Artwork match: amber haze + bud-green mist are always in the mix,
    // whatever the vibe accent is; the vibe tint rides on top.
    float3 amberHaze = float3(1.0, 0.72, 0.38);
    float3 darkBase = mix(float3(0.70, 0.95, 0.79), amberHaze, 0.22 + uv.x * 0.58);
    float3 darkSmoke = mix(darkBase, mix(tintA, tintB, uv.x), 0.38);
    float3 lightBase = mix(float3(0.40, 0.60, 0.46), amberHaze * 0.72, uv.x * 0.45);
    float3 lightSmoke = mix(lightBase, mix(tintA, tintB, uv.x), 0.22);
    float3 col = mix(darkSmoke, lightSmoke, lightMode);
    // Lit-smoke look: near-white core where density is high, green/amber
    // tint surviving at the wispy edges, plus a soft scattering glow.
    float core = smoothstep(0.45, 1.05, d);
    col = mix(col, float3(0.97, 0.99, 0.97), core * (1.0 - lightMode * 0.75) * 0.82);
    float scatter = pow(clamp(d, 0.0, 1.0), 3.0) * 0.35;
    col += mix(tintA, tintB, uv.x) * scatter;
    return half4(col * alpha, alpha);
}
"""

/** Frame clock that only advances while RESUMED (pauses in background). */
@Composable
private fun rememberSmokeTime(active: Boolean): Float {
    var timeSec by remember { mutableFloatStateOf(0f) }
    var resumed by remember { mutableStateOf(true) }
    val context = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(context) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            resumed = event == androidx.lifecycle.Lifecycle.Event.ON_RESUME ||
                event == androidx.lifecycle.Lifecycle.Event.ON_START
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE ||
                event == androidx.lifecycle.Lifecycle.Event.ON_STOP) resumed = false
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(active, resumed) {
        if (!active || !resumed) return@LaunchedEffect
        var lastMs = -1L
        while (true) {
            withFrameMillis { frameMs ->
                if (lastMs >= 0L) {
                    timeSec += ((frameMs - lastMs).coerceIn(0L, 100L)) / 1000f
                }
                lastMs = frameMs
            }
        }
    }
    return timeSec
}

// --- Procedural noise tile for the pre-API-33 fallback --------------------
private fun smokeHash(x: Int, y: Int, seed: Int): Float {
    var n = x * 374761393 + y * 668265263 + seed * 1442695041
    n = (n xor (n shr 13)) * 1274126177
    return ((n xor (n shr 16)) and 0xFFFF) / 65535f
}
private fun smokeNoise(x: Float, y: Float, seed: Int): Float {
    val xi = kotlin.math.floor(x).toInt(); val yi = kotlin.math.floor(y).toInt()
    val xf = x - xi; val yf = y - yi
    val u = xf * xf * (3f - 2f * xf); val v = yf * yf * (3f - 2f * yf)
    val a = smokeHash(xi, yi, seed); val b = smokeHash(xi + 1, yi, seed)
    val c = smokeHash(xi, yi + 1, seed); val d = smokeHash(xi + 1, yi + 1, seed)
    return (a + (b - a) * u) + ((c + (d - c) * u) - (a + (b - a) * u)) * v
}
private fun smokeFbm(x: Float, y: Float, seed: Int): Float {
    var value = 0f; var amp = 0.55f; var fx = x; var fy = y
    repeat(4) {
        value += amp * smokeNoise(fx, fy, seed)
        val nx = fx * 1.6f - fy * 1.2f + 3.7f; fy = fx * 1.2f + fy * 1.6f + 9.2f; fx = nx
        amp *= 0.5f
    }
    return value
}
/**
 * Plume-shaped smoke alpha tile (white RGB, density in alpha), vertically
 * tileable enough for scrolling; blurred via downscale->upscale so there
 * are no hard edges. Generated once at 192x384.
 */
private fun makeSmokeTile(seed: Int): android.graphics.Bitmap {
    val w = 192; val h = 384
    val pixels = IntArray(w * h)
    val centers = floatArrayOf(0.22f, 0.55f, 0.84f)
    for (py in 0 until h) {
        val heightFrac = 1f - py.toFloat() / h          // 1 at top of tile
        for (px in 0 until w) {
            val xFrac = px.toFloat() / w
            val warp = smokeFbm(xFrac * 3.1f + seed * 7f, heightFrac * 2.8f, seed)
            val detail = smokeFbm(xFrac * 7.3f + warp * 2.4f, heightFrac * 6.2f, seed + 31)
            var density = 0f
            for ((i, baseX) in centers.withIndex()) {
                val cx = baseX + (warp - 0.5f) * 0.30f +
                    sin(heightFrac * 5.2f + seed + i * 2.4f) * 0.04f
                val width = 0.035f + heightFrac * 0.075f
                val d = (xFrac - cx) / width
                density += kotlin.math.exp(-d * d * 2.6f)
            }
            val erode = ((detail + (1f - heightFrac) * 0.40f - 0.20f) / 0.72f)
                .coerceIn(0f, 1f)
            val a = (kotlin.math.min(density, 1.2f).let { it * it } * erode *
                kotlin.math.exp(-heightFrac * 1.1f) * 255f).toInt().coerceIn(0, 255)
            pixels[py * w + px] = (a shl 24) or 0x00FFFFFF
        }
    }
    val raw = android.graphics.Bitmap.createBitmap(pixels, w, h,
        android.graphics.Bitmap.Config.ARGB_8888)
    val small = android.graphics.Bitmap.createScaledBitmap(raw, w / 3, h / 3, true)
    val blurred = android.graphics.Bitmap.createScaledBitmap(small, w, h, true)
    if (small !== blurred) small.recycle()
    raw.recycle()
    return blurred
}

@android.annotation.SuppressLint("NewApi")
@Composable
internal fun SmokeBackground(accent: Color, mode: String = "Full") {
    if (mode == "Off") return
    val subtle = mode == "Subtle"
    val animatedAccent by animateColorAsState(accent, tween(700), label = "smokeAccent")
    val partner = accentPartner(animatedAccent)
    val light = paletteState.value.isLight
    val timeSec = rememberSmokeTime(active = true)
    val intensity = (if (subtle) 0.30f else 0.62f) * (if (light) 0.55f else 1f)
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        val shader = remember { android.graphics.RuntimeShader(SMOKE_AGSL) }
        Canvas(Modifier.fillMaxSize()) {
            shader.setFloatUniform("iTime", timeSec * if (subtle) 0.6f else 1f)
            shader.setFloatUniform("iResolution", size.width, size.height)
            shader.setFloatUniform("tintA", animatedAccent.red, animatedAccent.green,
                animatedAccent.blue)
            shader.setFloatUniform("tintB", partner.red, partner.green, partner.blue)
            shader.setFloatUniform("intensity", intensity)
            shader.setFloatUniform("lightMode", if (light) 1f else 0f)
            shader.setFloatUniform("quality", if (subtle) 0f else 1f)
            drawRect(brush = androidx.compose.ui.graphics.ShaderBrush(shader))
        }
    } else {
        // Fallback: parallax noise tiles rising, tinted, low alpha.
        val tileA = remember { makeSmokeTile(13) }
        val tileB = remember { makeSmokeTile(57) }
        val imgA = remember(tileA) { tileA.asImageBitmap() }
        val imgB = remember(tileB) { tileB.asImageBitmap() }
        Canvas(Modifier.fillMaxSize()) {
            val layers = listOf(
                Triple(imgA, 0.018f, intensity * 0.85f),
                Triple(imgB, 0.032f, intensity * 0.55f)
            )
            layers.forEachIndexed { index, (img, speed, alpha) ->
                val tileH = size.height * 1.15f
                val offsetY = ((timeSec * speed) % 1f) * tileH
                val swayX = sin(timeSec * 0.11f + index * 2.1f) * size.width * 0.02f
                var y = -tileH + offsetY
                while (y < size.height) {
                    drawImage(
                        image = img,
                        dstOffset = androidx.compose.ui.unit.IntOffset(
                            swayX.toInt(), y.toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(
                            size.width.toInt(), tileH.toInt()),
                        alpha = alpha.coerceIn(0f, 1f),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                            if (index == 0) lerp(animatedAccent, LeafGreenRaw, 0.20f)
                            else lerp(partner, AmberHaze, 0.45f)),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                    )
                    y += tileH
                }
            }
        }
    }
}


/**
 * Animated real-smoke wisps overlaid on the Bud artwork: the same plume
 * shader (API 33+) / noise tiles (<33) as SmokeBackground, clipped by the
 * parent shape, at low alpha so the face stays clear. Intensity rises
 * while listening / thinking / speaking.
 */
@android.annotation.SuppressLint("NewApi")
@Composable
private fun OrbSmokeOverlay(
    accent: Color,
    partner: Color,
    intensity: Float,
    timeSec: Float,
    highQuality: Boolean
) {
    val light = paletteState.value.isLight
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        val shader = remember { android.graphics.RuntimeShader(SMOKE_AGSL) }
        Canvas(Modifier.fillMaxSize()) {
            shader.setFloatUniform("iTime", timeSec)
            shader.setFloatUniform("iResolution", size.width, size.height)
            shader.setFloatUniform("tintA", accent.red, accent.green, accent.blue)
            shader.setFloatUniform("tintB", partner.red, partner.green, partner.blue)
            shader.setFloatUniform("intensity", intensity)
            shader.setFloatUniform("lightMode", if (light) 1f else 0f)
            shader.setFloatUniform("quality", if (highQuality) 1f else 0f)
            drawRect(brush = androidx.compose.ui.graphics.ShaderBrush(shader))
        }
    } else {
        val tileA = remember { makeSmokeTile(91) }
        val tileB = remember { makeSmokeTile(37) }
        val imgA = remember(tileA) { tileA.asImageBitmap() }
        val imgB = remember(tileB) { tileB.asImageBitmap() }
        Canvas(Modifier.fillMaxSize()) {
            val layers = listOf(
                Triple(imgA, 0.030f, intensity * 0.85f),
                Triple(imgB, 0.048f, intensity * 0.55f)
            )
            layers.forEachIndexed { index, (img, speed, alpha) ->
                val tileH = size.height * 1.6f
                val offsetY = ((timeSec * speed) % 1f) * tileH
                var y = -tileH + offsetY
                while (y < size.height) {
                    drawImage(
                        image = img,
                        dstOffset = androidx.compose.ui.unit.IntOffset(0, y.toInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(
                            size.width.toInt(), tileH.toInt()),
                        alpha = alpha.coerceIn(0f, 1f),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                            if (index == 0) lerp(accent, LeafGreenRaw, 0.20f)
                            else lerp(partner, AmberHaze, 0.45f)),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                    )
                    y += tileH
                }
            }
        }
    }
}


/**
 * Unit cannabis-leaf silhouette (2.0.2): seven serrated leaflets fanning
 * from one base point + stem. Built once at unit size (centre leaflet tip
 * at y=-1) and scaled/rotated per particle, so twinkling leaves around
 * the orb cost one drawPath each. Replaces the old trichome star sparkles
 * at Juan's request ("flashing marijuana leaves").
 */
private fun cannabisLeafPath(): Path {
    val path = Path()
    val angles = floatArrayOf(-78f, -52f, -26f, 0f, 26f, 52f, 78f)
    val lengths = floatArrayOf(0.52f, 0.72f, 0.90f, 1f, 0.90f, 0.72f, 0.52f)
    for (i in angles.indices) {
        val rad = Math.toRadians(angles[i].toDouble())
        val dirX = kotlin.math.sin(rad).toFloat()          // fan sideways
        val dirY = -kotlin.math.cos(rad).toFloat()         // tips point up
        val perpX = -dirY; val perpY = dirX
        val len = lengths[i]
        val maxHalfWidth = 0.085f * (0.55f + 0.45f * len)
        val teeth = 7
        // Right serrated edge, base -> tip.
        path.moveTo(0f, 0f)
        for (t in 1..teeth) {
            val f = t.toFloat() / teeth
            val along = f * len
            val profile = kotlin.math.sin(f * Math.PI).toFloat()
            val tooth = if (t % 2 == 0) 0.62f else 1f      // saw-tooth edge
            val hw = maxHalfWidth * profile * tooth
            path.lineTo(dirX * along + perpX * hw, dirY * along + perpY * hw)
        }
        path.lineTo(dirX * len, dirY * len)                // pointed tip
        // Left serrated edge, tip -> base.
        for (t in teeth downTo 1) {
            val f = t.toFloat() / teeth
            val along = f * len
            val profile = kotlin.math.sin(f * Math.PI).toFloat()
            val tooth = if (t % 2 == 0) 0.62f else 1f
            val hw = maxHalfWidth * profile * tooth
            path.lineTo(dirX * along - perpX * hw, dirY * along - perpY * hw)
        }
        path.close()
    }
    // Stem below the fan.
    path.moveTo(-0.022f, 0f); path.lineTo(0.022f, 0f)
    path.lineTo(0.012f, 0.30f); path.lineTo(-0.012f, 0.30f)
    path.close()
    return path
}

/**
 * The Bud orb (1.9.0): Juan's reference artwork — glossy green glass orb
 * face, beanie with neon "SeshBud AI", gold headphones, blunt + smoke.
 * Hero sizes (>= 110dp, age gate / login / fresh chat) show the wide
 * orb_hero crop in a rounded-corner frame centered in the square box;
 * small sizes (compact chat header) show the tight orb_face crop in a
 * circle. Both breathe, glow with accent rings (gold while listening),
 * carry animated smoke wisps over the art, and express state via overlay
 * only (vibe tint wash, sleepy dim + Zzz, thinking dots, speaking smoke
 * + bounce) so the face is never obscured. Tap = voice toggle.
 */
@Composable
internal fun BudOrb(
    size: Dp,
    accent: Color,
    active: Boolean,
    listening: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    expression: String = "Chill",
    speaking: Boolean = false
) {
    val hero = size >= 110.dp
    val sleepy = expression == "Sleepy" && !active && !listening && !speaking
    val thinking = active && !listening && !speaking
    val animatedAccent by animateColorAsState(accent, tween(700), label = "orbAccent")
    val partner = accentPartner(animatedAccent)
    val ringColor = if (listening) ConceptGold else animatedAccent
    val transition = rememberInfiniteTransition(label = "orb")
    val breathe by transition.animateFloat(
        initialValue = 1f,
        targetValue = when {
            speaking -> if (hero) 1.030f else 1.060f
            active || listening -> if (hero) 1.040f else 1.080f
            sleepy -> 1.010f
            else -> if (hero) 1.018f else 1.035f
        },
        animationSpec = infiniteRepeatable(
            tween(if (active || listening || speaking) 550 else 2600), RepeatMode.Reverse
        ), label = "orbBreathe"
    )
    // Expanding glow rings; faster while thinking.
    val ringT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (thinking) 1600 else 4000, easing = LinearEasing), RepeatMode.Restart),
        label = "orbRing"
    )
    // Ring/border pulse for listening + speaking.
    val pulseT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "orbPulse"
    )
    // Speaking bounce flap.
    val talkT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(190), RepeatMode.Reverse),
        label = "orbTalk"
    )
    val orbTimeSec = rememberSmokeTime(active = true)
    val leafPath = remember { cannabisLeafPath() }
    val smokeMode = smokeModeState.value
    val smokeIntensity = (when {
        speaking -> 0.52f
        thinking -> 0.40f
        listening -> 0.34f
        sleepy -> 0.12f
        else -> 0.20f
    }) * (if (hero) 1f else 0.6f)
    val frameShape = if (hero) RoundedCornerShape(size * 0.14f) else CircleShape
    val borderAlpha = when {
        listening || speaking -> 0.55f + 0.45f * pulseT
        thinking -> 0.65f + 0.35f * pulseT
        else -> 0.55f
    }
    Box(
        modifier.size(size)
            .semantics { contentDescription = "Bud orb — tap to talk" }
            .clickable { onTap() },
        contentAlignment = Alignment.Center
    ) {
        // Glow halo + expanding rings + flashing marijuana leaves, behind the art.
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val w = this.size.width
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (listening || speaking) 0.50f else 0.36f),
                        Color.Transparent),
                    center = center, radius = w * 0.56f
                ),
                radius = w * 0.56f, center = center
            )
            listOf(ringT, (ringT + 0.5f) % 1f).forEach { rt ->
                val ringAlpha = (if (listening || speaking) 0.55f else 0.40f) * (1f - rt)
                if (hero) {
                    val imgW = w * 0.94f
                    val imgH = imgW / 1.473f
                    val expand = rt * w * 0.055f
                    val corner = w * 0.14f + expand
                    drawRoundRect(
                        color = ringColor.copy(alpha = ringAlpha),
                        topLeft = Offset(center.x - imgW / 2f - expand,
                            center.y - imgH / 2f - expand),
                        size = androidx.compose.ui.geometry.Size(
                            imgW + expand * 2f, imgH + expand * 2f),
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(width = 2.5f)
                    )
                } else {
                    drawCircle(
                        color = ringColor.copy(alpha = ringAlpha),
                        radius = w * (0.43f + rt * 0.065f),
                        center = center,
                        style = Stroke(width = 2.5f)
                    )
                }
            }
            // Flashing marijuana leaves around the orb (2.0.2, Juan:
            // "make them flashing marijuana leaves") — no star sparkles.
            // Twinkle alpha/scale, gentle drift + sway, green/gold/amber
            // tints. Follows the smoke setting: Off = none, Subtle =
            // fewer + fainter, Full = all.
            if (smokeMode != "Off") {
                val subtleLeaves = smokeMode == "Subtle"
                data class LeafSpec(val x: Float, val y: Float, val r: Float,
                    val phase: Float, val rot: Float, val color: Color)
                val specs = if (hero) listOf(
                    LeafSpec(0.060f, 0.13f, 0.052f, 0.0f, -18f, LeafGreen),
                    LeafSpec(0.940f, 0.16f, 0.042f, 1.7f, 22f, ConceptGold),
                    LeafSpec(0.905f, 0.88f, 0.038f, 3.4f, 14f, PistilOrange),
                    LeafSpec(0.075f, 0.86f, 0.034f, 5.1f, -26f, BudGreen),
                    LeafSpec(0.50f, 0.045f, 0.030f, 2.6f, 6f, LeafGreen),
                    LeafSpec(0.025f, 0.50f, 0.028f, 4.2f, -38f, ConceptGold),
                    LeafSpec(0.975f, 0.52f, 0.028f, 0.9f, 38f, LeafGreen)
                ) else listOf(
                    LeafSpec(0.10f, 0.12f, 0.070f, 0.0f, -16f, LeafGreen),
                    LeafSpec(0.90f, 0.20f, 0.055f, 1.9f, 24f, ConceptGold),
                    LeafSpec(0.88f, 0.86f, 0.048f, 3.8f, 12f, PistilOrange),
                    LeafSpec(0.12f, 0.88f, 0.044f, 5.4f, -24f, BudGreen)
                )
                val shown = if (subtleLeaves) specs.take(3) else specs
                shown.forEach { spec ->
                    val twinkle = 0.5f + 0.5f * sin(orbTimeSec * 2.6f + spec.phase)
                    val flash = twinkle * twinkle
                    val alpha = (0.18f + 0.82f * flash) *
                        (if (subtleLeaves) 0.45f else 0.95f)
                    val scale = spec.r * w * (0.78f + 0.38f * flash)
                    val driftX = sin(orbTimeSec * 0.55f + spec.phase) * w * 0.008f
                    val driftY = kotlin.math.cos(orbTimeSec * 0.42f + spec.phase * 1.3f) * w * 0.010f
                    val sway = sin(orbTimeSec * 0.8f + spec.phase) * 14f
                    // Soft glow behind the leaf at flash peak.
                    drawCircle(
                        color = spec.color.copy(alpha = alpha * 0.22f),
                        radius = scale * 1.15f,
                        center = Offset(w * spec.x + driftX, w * spec.y + driftY)
                    )
                    withTransform({
                        translate(w * spec.x + driftX, w * spec.y + driftY)
                        rotate(spec.rot + sway)
                        scale(scale, scale)
                    }) {
                        drawPath(leafPath, color = spec.color.copy(alpha = alpha))
                    }
                }
            }
        }
        // The artwork, framed.
        Box(
            Modifier
                .then(
                    if (hero) Modifier.fillMaxWidth(0.94f).aspectRatio(915f / 545f)
                    else Modifier.fillMaxSize(0.86f)
                )
                .graphicsLayer {
                    val s = breathe + if (speaking) talkT * 0.010f else 0f
                    scaleX = s
                    scaleY = s
                    translationY = if (speaking) -talkT * 5f else 0f
                }
                .clip(frameShape)
                .border(
                    width = if (hero) 1.5.dp else 2.dp,
                    color = ringColor.copy(alpha = borderAlpha),
                    shape = frameShape
                )
        ) {
            Image(
                painter = painterResource(
                    if (hero) R.drawable.orb_hero else R.drawable.orb_face),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = if (sleepy) 0.85f else 1f
            )
            // Vibe tint wash — very subtle, edges-weighted by the gradient.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        listOf(
                            animatedAccent.copy(alpha = 0.10f),
                            Color.Transparent,
                            partner.copy(alpha = 0.10f)
                        )
                    )
                )
            )
            if (sleepy) {
                Box(Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.30f)))
            }
            OrbSmokeOverlay(
                accent = animatedAccent,
                partner = partner,
                intensity = smokeIntensity,
                timeSec = orbTimeSec,
                highQuality = hero
            )
            if (thinking) {
                Row(
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = if (hero) 8.dp else 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    repeat(3) { i ->
                        val phase = (pulseT + i * 0.22f) % 1f
                        val dotScale = 0.7f + 0.5f * sin(phase * 3.14159f)
                        Box(
                            Modifier.size(if (hero) 7.dp else 5.dp)
                                .graphicsLayer { scaleX = dotScale; scaleY = dotScale }
                                .clip(CircleShape)
                                .background(ConceptGold.copy(
                                    alpha = 0.35f + 0.65f * sin(phase * 3.14159f)))
                        )
                    }
                }
            }
        }
        if (sleepy) {
            Text("Z z", color = ConceptGold, fontWeight = FontWeight.Black,
                fontSize = maxOf(size.value * 0.13f, 11f).sp,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(end = size * 0.04f, top = size * 0.01f))
        }
    }
}

/** Gradient "SeshBud AI" logo text like the concept header. */
@Composable
internal fun GradientLogo(accent: Color, fontSize: Int = 22) {
    val partner = accentPartner(accent)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(brush = Brush.horizontalGradient(listOf(LeafGreen, accent, partner)))) {
                append("SeshBud")
            }
            withStyle(SpanStyle(color = ConceptText)) { append(" AI") }
        },
        fontSize = fontSize.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp
    )
}

/** Glass pill button (header actions, toolkit/theme). */
@Composable
internal fun GlassPillButton(label: String, accent: Color, onClick: () -> Unit) {
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(label, color = ConceptText, fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }
}

/**
 * Sesh clock pill: ring progress + elapsed, or "Start sesh".
 * Ring fills over a 2-hour sesh window like the concept.
 */
@Composable
internal fun SeshClockPill(
    activeStartedMs: Long?,
    nowMs: Long,
    accent: Color,
    onClick: () -> Unit
) {
    val elapsedSec = if (activeStartedMs != null)
        maxOf(0L, (nowMs - activeStartedMs) / 1000) else 0L
    val label = if (activeStartedMs != null)
        "%d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec % 3600) / 60, elapsedSec % 60)
    else "Start sesh"
    val frac = if (activeStartedMs != null)
        (elapsedSec / 7200f).coerceIn(0.02f, 1f) else 0f
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.clickable { onClick() }
            .semantics { contentDescription = "Sesh clock — $label" }
    ) {
        Row(
            Modifier.padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(Modifier.size(30.dp)) {
                val stroke = 3.dp.toPx()
                drawCircle(
                    color = GlassBorder, style = Stroke(width = stroke),
                    radius = (size.minDimension - stroke) / 2f
                )
                if (frac > 0f) {
                    drawArc(
                        color = accent, startAngle = -90f, sweepAngle = 360f * frac,
                        useCenter = false, style = Stroke(width = stroke, cap = StrokeCap.Round),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - stroke, size.height - stroke
                        )
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(label, color = ConceptText, fontSize = 13.sp,
                fontWeight = if (activeStartedMs != null) FontWeight.Bold else FontWeight.Normal)
        }
    }
}
