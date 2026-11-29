/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-FileCopyrightText: 2026 ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.expressiveos.updater.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import com.android.axion.compose.expressive.ExpressivePolygons
import com.android.axion.compose.expressive.MorphPolygonShape
import com.android.axion.compose.expressive.rememberExpressiveHaptics
import com.android.axion.compose.expressive.rememberExpressiveMorph
import com.android.axion.compose.expressive.rememberExpressiveReducedMotion
import com.android.axion.compose.theme.AxionTheme
import com.android.settingslib.spa.debug.UiModePreviews
import org.expressiveos.updater.R

private const val VIEWPORT_W = 1080f
private const val VIEWPORT_H = 240f

// The Bloom mark's petals in the boot animation wordmark's order, the first
// repeated so the sweep loops: mid tones for dark surfaces, deep tones for light ones.
private val BLOOM_ON_DARK = intArrayOf(
    0xFFAE69FC.toInt(), 0xFF417BFC.toInt(), 0xFF4AD29D.toInt(), 0xFFFD7771.toInt(), 0xFFAE69FC.toInt(),
)
private val BLOOM_ON_LIGHT = intArrayOf(
    0xFF6B2BBB.toInt(), 0xFF1842D1.toInt(), 0xFF18A07C.toInt(), 0xFFD33952.toInt(), 0xFF6B2BBB.toInt(),
)
private val BLOOM_STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

// Fringe: the blue petal left, the violet petal right (light tones on dark
// surfaces, deep tones on light ones)
private val FRINGE_LEFT_ON_DARK = 0xFF76BCFB.toInt()
private val FRINGE_RIGHT_ON_DARK = 0xFFF3B1FC.toInt()
private val FRINGE_LEFT_ON_LIGHT = 0xFF1842D1.toInt()
private val FRINGE_RIGHT_ON_LIGHT = 0xFF6B2BBB.toInt()

private class GlowPalette(
    val onDark: IntArray,
    val onLight: IntArray,
    val fringeLeftOnDark: Int,
    val fringeRightOnDark: Int,
    val fringeLeftOnLight: Int,
    val fringeRightOnLight: Int,
)

private val BLOOM = GlowPalette(
    onDark = BLOOM_ON_DARK,
    onLight = BLOOM_ON_LIGHT,
    fringeLeftOnDark = FRINGE_LEFT_ON_DARK,
    fringeRightOnDark = FRINGE_RIGHT_ON_DARK,
    fringeLeftOnLight = FRINGE_LEFT_ON_LIGHT,
    fringeRightOnLight = FRINGE_RIGHT_ON_LIGHT,
)

private const val KEY_HOLIDAY_PALETTE = "expressiveos_holiday_palette"

private const val GRAD_X1 = 190f
private const val GRAD_Y1 = 60f
private const val GRAD_X2 = 890f
private const val GRAD_Y2 = 180f
private const val SWEEP_MS = 5000L

private const val MAIN_STROKE = 1.6f
private const val GLOW_STROKE = 6f
private const val GLOW_SIGMA = 5f
private const val GLOW_ALPHA = 64 // subtle ambient halo behind crisp solid fill
private const val FRINGE_STROKE = 2f
private const val FRINGE_SIGMA = 1.5f
private const val FRINGE_SHIFT = 1f
private const val FRINGE_ALPHA = 48

private const val SHINE_MS = 5000L
private const val SHINE_ACTIVE = 0.3f
private const val SHINE_FROM = 120f
private const val SHINE_TO = 900f
private const val SHINE_WIDTH = 90f
private const val SHINE_SKEW = -0.36397f // tan(-20 deg)
private const val SHINE_REACH = 5000f
private const val SHINE_FILL_ALPHA = 64 // 25%

private const val SPARKLE_MS = 3200L
private val SPARKLES = arrayOf(
    floatArrayOf(880f, 66f, 9f, 0.00f, 0.20f, 0.40f),
    floatArrayOf(792f, 176f, 7f, 0.35f, 0.50f, 0.65f),
    floatArrayOf(548f, 80f, 6f, 0.60f, 0.75f, 0.90f),
)

/**
 * Morphing Material 3 Expressive [RoundedPolygon] hero emblem (`COOKIE_7 <-> SOFT_BURST`)
 * using unified Monet `primary` / `onPrimary` accent tokens matching the screen's primary CTA.
 * Subtly pulses and morphs while [active] (`checking` / `downloading` / `installing`), snapping
 * cleanly to its resting `COOKIE_7` geometry when [rememberExpressiveReducedMotion] is `true`.
 */
@Composable
fun ExpressiveHeroEmblem(
    active: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector = SystemUpdateIcon,
    size: Dp = 76.dp,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    val reducedMotion = rememberExpressiveReducedMotion()
    val haptics = rememberExpressiveHaptics()
    val morph = rememberExpressiveMorph(
        start = ExpressivePolygons.Cookie7,
        end = ExpressivePolygons.SoftBurst,
    )

    val morphProgress: Float
    val rotationDeg: Float
    val haloScale: Float

    if (active && !reducedMotion) {
        val infiniteTransition = rememberInfiniteTransition(label = "ExpressiveHeroEmblemPulse")
        val p by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "EmblemMorph",
        )
        val rot by infiniteTransition.animateFloat(
            initialValue = -8f,
            targetValue = 8f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "EmblemRotation",
        )
        val pulse by infiniteTransition.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "EmblemHaloScale",
        )
        morphProgress = p
        rotationDeg = rot
        haloScale = pulse
    } else {
        morphProgress = 0f
        rotationDeg = 0f
        haloScale = 1f
    }

    val shape = remember(morph, morphProgress, rotationDeg) {
        MorphPolygonShape(
            morph = morph,
            progress = morphProgress,
            rotationDegrees = rotationDeg,
        )
    }

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = if (active) 0.28f else 0.16f)
    val midGlow = MaterialTheme.colorScheme.primary.copy(alpha = if (active) 0.12f else 0.06f)

    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .size(size + 24.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClickLabel = onClickLabel,
                        onClick = {
                            haptics.performStepTick()
                            onClick()
                        },
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Ambient radial Monet glow unified on primary token
        Box(
            modifier = Modifier
                .size(size + 22.dp)
                .graphicsLayer {
                    scaleX = haloScale
                    scaleY = haloScale
                }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(primaryGlow, midGlow, ComposeColor.Transparent),
                    ),
                ),
        )

        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(size * 0.44f),
            )
        }
    }
}

/**
 * The ExpressiveOS wordmark rendered with crisp solid [MaterialTheme.colorScheme.onSurface] fill
 * and a subtle accent sweep/shine. Plays one seamless [SWEEP_MS] sweep (or loops smoothly while
 * [activePulse] is `true`), snaps immediately to its settled frame when
 * [rememberExpressiveReducedMotion] is `true`, and recycles offscreen mask bitmaps on dispose.
 */
@Composable
fun ExpressiveLogoGlow(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    activePulse: Boolean = false,
    logoHeight: Dp? = null,
) {
    val context = LocalContext.current
    val reducedMotion = rememberExpressiveReducedMotion()
    val haptics = rememberExpressiveHaptics()
    val renderer = remember {
        GlowRenderer(context.resources.getStringArray(R.array.expressiveos_logo_paths))
    }
    DisposableEffect(renderer) {
        onDispose {
            renderer.release()
        }
    }
    val ink = MaterialTheme.colorScheme.onSurface.toArgb() or 0xFF000000.toInt()
    val palette = remember { readHolidayPalette(context) ?: BLOOM }

    var replayCount by remember { mutableIntStateOf(0) }
    var time by remember { mutableLongStateOf(SWEEP_MS) }

    LaunchedEffect(reducedMotion, activePulse, replayCount) {
        if (reducedMotion) {
            time = SWEEP_MS
            return@LaunchedEffect
        }
        time = 0L
        val start = withFrameMillis { it }
        if (activePulse) {
            while (true) {
                withFrameMillis { now ->
                    time = (now - start) % SWEEP_MS
                }
            }
        } else {
            while (time < SWEEP_MS) {
                withFrameMillis { now ->
                    time = (now - start).coerceAtMost(SWEEP_MS)
                }
            }
        }
    }

    val replayLabel = stringResource(R.string.logo_replay_animation)
    val interactiveModifier = if (!reducedMotion) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClickLabel = replayLabel,
            onClick = {
                haptics.performStepTick()
                replayCount++
            },
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(interactiveModifier)
            .semantics { contentDescription?.let { this.contentDescription = it } },
        contentAlignment = Alignment.Center,
    ) {
        val canvasModifier = if (logoHeight != null) {
            Modifier
                .height(logoHeight)
                .aspectRatio(VIEWPORT_W / VIEWPORT_H)
        } else {
            Modifier
                .fillMaxWidth()
                .aspectRatio(VIEWPORT_W / VIEWPORT_H)
        }
        Canvas(modifier = canvasModifier) {
            val t = if (reducedMotion) SWEEP_MS else time
            drawIntoCanvas { canvas ->
                renderer.draw(
                    canvas.nativeCanvas,
                    size.width,
                    size.height,
                    t,
                    ink,
                    palette,
                    activePulse && !reducedMotion,
                )
            }
        }
    }
}

private class GlowRenderer(pathData: Array<String>) {
    private val logoUnits = Path().apply {
        pathData.forEach { addPath(PathParser.createPathFromPathData(it)) }
    }
    private val logo = Path()
    private val star = Path().apply {
        moveTo(0f, -1f)
        quadTo(0f, 0f, 1f, 0f)
        quadTo(0f, 0f, 0f, 1f)
        quadTo(0f, 0f, -1f, 0f)
        quadTo(0f, 0f, 0f, -1f)
        close()
    }
    private val matrix = Matrix()
    private val shaderMatrix = Matrix()

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = GLOW_ALPHA
    }
    private val leftFringePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rightFringePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val solidFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val shineFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shineStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val band = LinearGradient(
        0f, 0f, SHINE_WIDTH, 0f,
        intArrayOf(0x00FFFFFF, 0xFFFFFFFF.toInt(), 0x00FFFFFF), null,
        Shader.TileMode.CLAMP,
    )
    private var holo: LinearGradient? = null
    private var holoColors = BLOOM_ON_DARK
    private var glowMask: Bitmap? = null
    private var fringeMask: Bitmap? = null
    private var maskW = 0
    private var maskH = 0

    private var width = 0f
    private var height = 0f
    private var scale = 0f
    private var ox = 0f
    private var oy = 0f
    private var ink = 0
    private var palette = BLOOM

    fun release() {
        glowMask?.let { if (!it.isRecycled) it.recycle() }
        fringeMask?.let { if (!it.isRecycled) it.recycle() }
        glowMask = null
        fringeMask = null
        maskW = 0
        maskH = 0
        holo = null
    }

    private fun buildAlphaMask(bw: Int, bh: Int, strokeWidth: Float, radius: Float): Bitmap {
        val mask = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8)
        maskPaint.strokeWidth = strokeWidth
        maskPaint.maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        android.graphics.Canvas(mask).drawPath(logo, maskPaint)
        maskPaint.maskFilter = null
        mask.prepareToDraw()
        return mask
    }

    private fun rebuildHolo() {
        if (scale <= 0f) return
        holo = LinearGradient(
            ox + GRAD_X1 * scale, oy + GRAD_Y1 * scale,
            ox + GRAD_X2 * scale, oy + GRAD_Y2 * scale,
            holoColors,
            BLOOM_STOPS,
            Shader.TileMode.REPEAT,
        )
    }

    private fun layout(w: Float, h: Float) {
        width = w
        height = h
        scale = minOf(w / VIEWPORT_W, h / VIEWPORT_H)
        ox = (w - VIEWPORT_W * scale) / 2f
        oy = (h - VIEWPORT_H * scale) / 2f

        matrix.setScale(scale, scale)
        matrix.postTranslate(ox, oy)
        logoUnits.transform(matrix, logo)

        strokePaint.strokeWidth = MAIN_STROKE * scale
        shineStroke.strokeWidth = MAIN_STROKE * scale

        val bw = w.toInt()
        val bh = h.toInt()
        if (bw <= 0 || bh <= 0 || scale <= 0f) {
            release()
            return
        }
        val needsMasks = bw != maskW || bh != maskH ||
            glowMask == null || glowMask?.isRecycled == true ||
            fringeMask == null || fringeMask?.isRecycled == true
        if (needsMasks) {
            release()
            maskW = bw
            maskH = bh
            glowMask = buildAlphaMask(bw, bh, GLOW_STROKE * scale, blurRadius(GLOW_SIGMA * scale))
            fringeMask = buildAlphaMask(bw, bh, FRINGE_STROKE * scale, blurRadius(FRINGE_SIGMA * scale))
        }

        rebuildHolo()
    }

    private fun applyInk(color: Int, colors: GlowPalette) {
        ink = color
        palette = colors
        solidFillPaint.color = color
        shineFill.color = color
        shineFill.alpha = SHINE_FILL_ALPHA
        shineStroke.color = color
        sparklePaint.color = color

        val onDark = Color.luminance(color) > 0.5f
        holoColors = if (onDark) colors.onDark else colors.onLight
        leftFringePaint.color = if (onDark) colors.fringeLeftOnDark else colors.fringeLeftOnLight
        leftFringePaint.alpha = FRINGE_ALPHA
        rightFringePaint.color = if (onDark) colors.fringeRightOnDark else colors.fringeRightOnLight
        rightFringePaint.alpha = FRINGE_ALPHA
        holo = null
    }

    fun draw(
        canvas: android.graphics.Canvas,
        w: Float,
        h: Float,
        t: Long,
        inkColor: Int,
        colors: GlowPalette,
        continuous: Boolean,
    ) {
        if (inkColor != ink || colors !== palette) applyInk(inkColor, colors)
        if (w != width || h != height || glowMask?.isRecycled == true || fringeMask?.isRecycled == true) {
            layout(w, h)
        } else if (holo == null) {
            rebuildHolo()
        }
        val holo = holo ?: return
        if (scale <= 0f) return

        val sweep = (t % SWEEP_MS) / SWEEP_MS.toFloat()
        shaderMatrix.setTranslate(
            sweep * (GRAD_X2 - GRAD_X1) * scale,
            sweep * (GRAD_Y2 - GRAD_Y1) * scale,
        )
        holo.setLocalMatrix(shaderMatrix)
        glowPaint.shader = holo
        strokePaint.shader = holo

        glowMask?.takeIf { !it.isRecycled }?.let { canvas.drawBitmap(it, 0f, 0f, glowPaint) }
        fringeMask?.takeIf { !it.isRecycled }?.let { mask ->
            canvas.drawBitmap(mask, -FRINGE_SHIFT * scale, 0f, leftFringePaint)
            canvas.drawBitmap(mask, FRINGE_SHIFT * scale, 0f, rightFringePaint)
        }

        canvas.drawPath(logo, solidFillPaint)
        canvas.drawPath(logo, strokePaint)

        drawShine(canvas, t, continuous)
        drawSparkles(canvas, t, continuous)
    }

    private fun drawShine(canvas: android.graphics.Canvas, t: Long, continuous: Boolean) {
        val p = (t % SHINE_MS) / SHINE_MS.toFloat()
        if (p >= SHINE_ACTIVE || (!continuous && !endsInTime(t, SHINE_MS, SHINE_ACTIVE))) return

        val bx = SHINE_FROM + (SHINE_TO - SHINE_FROM) * (p / SHINE_ACTIVE)

        val layer = canvas.saveLayer(0f, 0f, width, height, null)
        canvas.drawPath(logo, shineFill)
        canvas.drawPath(logo, shineStroke)

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(scale, scale)
        canvas.skew(SHINE_SKEW, 0f)
        shaderMatrix.setTranslate(bx, 0f)
        band.setLocalMatrix(shaderMatrix)
        bandPaint.shader = band
        canvas.drawRect(-SHINE_REACH, -SHINE_REACH, SHINE_REACH, SHINE_REACH, bandPaint)
        canvas.restore()
        canvas.restoreToCount(layer)
    }

    private fun drawSparkles(canvas: android.graphics.Canvas, t: Long, continuous: Boolean) {
        val p = (t % SPARKLE_MS) / SPARKLE_MS.toFloat()
        for (s in SPARKLES) {
            val k = pulse(p, s[3], s[4], s[5]) * s[2] * scale
            if (k <= 0f || (!continuous && !endsInTime(t, SPARKLE_MS, s[5]))) continue
            canvas.save()
            canvas.translate(ox + s[0] * scale, oy + s[1] * scale)
            canvas.scale(k, k)
            canvas.drawPath(star, sparklePaint)
            canvas.restore()
        }
    }

    private fun endsInTime(t: Long, period: Long, end: Float): Boolean =
        t - t % period + (end * period).toLong() <= SWEEP_MS

    private fun pulse(p: Float, start: Float, peak: Float, end: Float): Float {
        if (p <= start || p >= end) return 0f
        return if (p < peak) (p - start) / (peak - start) else (end - p) / (end - peak)
    }

    private fun blurRadius(sigma: Float): Float = maxOf(1f, (sigma - 0.5f) / 0.57735f)
}

private fun readHolidayPalette(context: Context): GlowPalette? {
    val value = runCatching {
        Settings.Secure.getString(context.contentResolver, KEY_HOLIDAY_PALETTE)
    }.getOrNull() ?: return null

    val groups = value.trim().split(';')
    if (groups.size != 5 || groups[0].isEmpty() || ',' in groups[0]) return null
    val onDark = parseColors(groups[1], 4) ?: return null
    val onLight = parseColors(groups[2], 4) ?: return null
    val fringeOnDark = parseColors(groups[3], 2) ?: return null
    val fringeOnLight = parseColors(groups[4], 2) ?: return null
    return GlowPalette(
        onDark = onDark + onDark[0],
        onLight = onLight + onLight[0],
        fringeLeftOnDark = fringeOnDark[0],
        fringeRightOnDark = fringeOnDark[1],
        fringeLeftOnLight = fringeOnLight[0],
        fringeRightOnLight = fringeOnLight[1],
    )
}

private fun parseColors(group: String, count: Int): IntArray? {
    val parts = group.split(',')
    if (parts.size != count) return null
    val colors = IntArray(count)
    for (i in 0 until count) {
        val part = parts[i]
        if (part.length != 6 || !part.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) {
            return null
        }
        colors[i] = part.toInt(16) or 0xFF000000.toInt()
    }
    return colors
}

@UiModePreviews
@Composable
private fun ExpressiveLogoGlowPreview() {
    AxionTheme {
        ExpressiveLogoGlow()
    }
}
