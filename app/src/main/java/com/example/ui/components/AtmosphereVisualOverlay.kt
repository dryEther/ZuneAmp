package com.example.ui.components

import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.AtmosphereTransitionVariant
import com.example.model.AtmosphereType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Computed visual impact parameters for a given atmosphere, crossfade state, and track-change variant.
 */
@Immutable
data class AtmosphereVisualImpactFrame(
    val atmosphere: AtmosphereType,
    val activeVariant: AtmosphereTransitionVariant,
    val flashIntensity: Float,
    val particleSpeedMultiplier: Float,
    val windAngleOffsetPx: Float,
    val waveCrestSurgePx: Float,
    val secondaryLayerAlpha: Int,
    val lightningBoltCount: Int,
    val seaSprayParticleCount: Int,
    val sparkBurstMultiplier: Float,
    val canopyBeamAlpha: Int
)

/**
 * Computes the crossfade-coupled and variant-specific visual impact frame for [atmosphere].
 */
fun computeAtmosphereVisualImpactFrame(
    atmosphere: AtmosphereType,
    isTransitioning: Boolean,
    crossfadeEnabled: Boolean = true,
    crossfadeDurationSeconds: Int = 6,
    crossfadeProgress: Float = 0f,
    atmosphereVolume: Float = 0.35f,
    transitionVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE,
    elapsedTransitionMs: Long = 0L,
    stochasticPhaseRad: Float = 0f
): AtmosphereVisualImpactFrame {
    val resolvedVariant = if (transitionVariant != AtmosphereTransitionVariant.NONE &&
        transitionVariant.atmosphere == atmosphere
    ) {
        transitionVariant
    } else {
        AtmosphereTransitionVariant.variantsFor(atmosphere).firstOrNull() ?: AtmosphereTransitionVariant.NONE
    }

    val safeDurationSec = crossfadeDurationSeconds.coerceIn(2, 12)
    val durationScale = if (crossfadeEnabled) {
        0.85f + ((safeDurationSec - 2).toFloat() / 10f) * 0.45f // 0.85f .. 1.30f
    } else {
        0.75f
    }
    val volumeScale = (0.70f + atmosphereVolume.coerceIn(0f, 1f) * 0.60f).coerceIn(0.70f, 1.30f)

    // Non-monotonous stochastic wave modulation even during steady-state playback
    val stochasticWave = (sin(stochasticPhaseRad.toDouble()) * 0.6 +
        cos(stochasticPhaseRad.toDouble() * 0.43) * 0.4).toFloat()

    val totalFlashWindowMs = (1450L * durationScale).toLong().coerceIn(1100L, 2600L)
    val timeFlash = if (!isTransitioning) {
        0f
    } else {
        val elapsed = elapsedTransitionMs.coerceAtLeast(0L)
        when {
            elapsed < 90L -> 1f - (elapsed / 90f) * 0.70f
            elapsed < 220L -> 0.30f + ((elapsed - 90L) / 130f) * 0.70f
            elapsed < totalFlashWindowMs -> {
                val rem = 1f - ((elapsed - 220L).toFloat() / (totalFlashWindowMs - 220L).toFloat())
                (rem * rem * 0.94f).coerceIn(0f, 1f)
            }
            else -> 0f
        }
    }

    val crossfadeBell = if (isTransitioning && crossfadeEnabled) {
        sin(crossfadeProgress.coerceIn(0f, 1f) * PI).toFloat() * 0.68f
    } else 0f

    val baseFlash = maxOf(timeFlash, crossfadeBell) * volumeScale
    val staccatoMod = if (resolvedVariant == AtmosphereTransitionVariant.RAIN_STACCATO_STORM_FRONT && isTransitioning) {
        0.60f + 0.40f * kotlin.math.abs(sin(elapsedTransitionMs * 0.024f))
    } else 1f
    val flashVal = (baseFlash * staccatoMod).coerceIn(0f, 1f)

    val speedMult = (1.0f + 0.22f * kotlin.math.abs(stochasticWave)) *
        (1.0f + flashVal * (if (resolvedVariant.variantIndex == 0) 0.95f else 0.70f) * durationScale)

    val windOffset = when (atmosphere) {
        AtmosphereType.RAINING -> {
            val baseWind = 5.5f + stochasticWave * 4.5f
            val variantGust = when (resolvedVariant) {
                AtmosphereTransitionVariant.RAIN_FORKED_THUNDERBOLT -> 14f * flashVal
                AtmosphereTransitionVariant.RAIN_SHEET_LIGHTNING_DELUGE -> 4f * flashVal
                AtmosphereTransitionVariant.RAIN_STACCATO_STORM_FRONT -> {
                    sin(elapsedTransitionMs * 0.006f) * 18f * flashVal
                }
                else -> 8f * flashVal
            }
            baseWind + variantGust
        }
        AtmosphereType.NIGHT_FOREST -> {
            stochasticWave * 3.5f + (if (resolvedVariant == AtmosphereTransitionVariant.FOREST_CANOPY_GUST_FIREFLY_SWARM) 11f * flashVal else 4.5f * flashVal)
        }
        AtmosphereType.CORIOLIS_SPICE_STORM -> {
            16f + stochasticWave * 8f + 24f * flashVal * durationScale
        }
        AtmosphereType.ORNITHOPTER_COCKPIT -> {
            12f + stochasticWave * 5f + 18f * flashVal
        }
        else -> stochasticWave * 3.0f
    }

    val waveSurgePx = when (atmosphere) {
        AtmosphereType.BEACH_SIDE -> {
            val baseSwell = 14f + stochasticWave * 5f
            val surgeBonus = when (resolvedVariant) {
                AtmosphereTransitionVariant.BEACH_CRESTING_BREAKER_SURGE -> 46f * flashVal * durationScale
                AtmosphereTransitionVariant.BEACH_BIOLUMINESCENT_TIDE_WASH -> 32f * flashVal * durationScale
                AtmosphereTransitionVariant.BEACH_SEVENTH_WAVE_UNDERTOW -> 38f * flashVal * durationScale
                else -> 28f * flashVal
            }
            baseSwell + surgeBonus
        }
        AtmosphereType.SIETCH_WATER_CAVERN,
        AtmosphereType.THUMPER_SHAI_HULUD -> {
            16f + stochasticWave * 6f + 42f * flashVal * durationScale
        }
        else -> 0f
    }

    val boltCount = when (resolvedVariant) {
        AtmosphereTransitionVariant.RAIN_FORKED_THUNDERBOLT -> if (flashVal > 0.05f) 2 else 0
        AtmosphereTransitionVariant.RAIN_STACCATO_STORM_FRONT -> if (flashVal > 0.05f) 3 else 0
        AtmosphereTransitionVariant.RAIN_SHEET_LIGHTNING_DELUGE -> if (flashVal > 0.15f) 1 else 0
        AtmosphereTransitionVariant.STORM_STATIC_LIGHTNING_DISCHARGE -> if (flashVal > 0.05f) 3 else 0
        AtmosphereTransitionVariant.STORM_SPICE_BLOW_ERUPTION -> if (flashVal > 0.08f) 2 else 0
        AtmosphereTransitionVariant.STORM_SHIELD_WALL_VORTEX -> if (flashVal > 0.10f) 2 else 0
        else -> if ((atmosphere == AtmosphereType.RAINING || atmosphere == AtmosphereType.CORIOLIS_SPICE_STORM) && flashVal > 0.05f) 1 else 0
    }

    val sprayCount = when (resolvedVariant) {
        AtmosphereTransitionVariant.BEACH_CRESTING_BREAKER_SURGE -> if (flashVal > 0.05f) 18 else 6
        AtmosphereTransitionVariant.BEACH_SEVENTH_WAVE_UNDERTOW -> if (flashVal > 0.05f) 14 else 4
        AtmosphereTransitionVariant.BEACH_BIOLUMINESCENT_TIDE_WASH -> if (flashVal > 0.05f) 12 else 5
        else -> if (atmosphere == AtmosphereType.BEACH_SIDE || atmosphere == AtmosphereType.SIETCH_WATER_CAVERN) 8 else 0
    }

    val sparkMult = when (resolvedVariant) {
        AtmosphereTransitionVariant.FIRE_LOG_COLLAPSE_SPARK_SHOWER -> 1f + 1.85f * flashVal * durationScale
        AtmosphereTransitionVariant.FIRE_CHIMNEY_UPDRAFT_VORTEX -> 1f + 1.45f * flashVal * durationScale
        AtmosphereTransitionVariant.FIRE_RESIN_POCKET_FLARE -> 1f + 1.60f * flashVal * durationScale
        AtmosphereTransitionVariant.THUMPER_MAKER_SEISMIC_BREACH,
        AtmosphereTransitionVariant.THUMPER_DOUBLE_PISTON_CADENCE,
        AtmosphereTransitionVariant.THUMPER_MAKER_HOOK_STATIC_SURGE -> 1f + 1.75f * flashVal * durationScale
        else -> 1f + 0.5f * flashVal
    }

    val beamAlpha = if (atmosphere == AtmosphereType.NIGHT_FOREST || atmosphere == AtmosphereType.ORNITHOPTER_COCKPIT) {
        when (resolvedVariant) {
            AtmosphereTransitionVariant.FOREST_MOONLIGHT_OWL_ECHO -> (135f * flashVal).toInt().coerceIn(0, 165)
            AtmosphereTransitionVariant.FOREST_CANOPY_GUST_FIREFLY_SWARM -> (95f * flashVal).toInt().coerceIn(0, 130)
            AtmosphereTransitionVariant.FOREST_BIOLUMINESCENT_GLADE_PULSE -> (115f * flashVal).toInt().coerceIn(0, 145)
            else -> (110f * flashVal).toInt().coerceIn(0, 155)
        }
    } else 0

    val secAlpha = ((0.35f + 0.55f * flashVal) * 255f).toInt().coerceIn(40, 235)

    return AtmosphereVisualImpactFrame(
        atmosphere = atmosphere,
        activeVariant = resolvedVariant,
        flashIntensity = flashVal,
        particleSpeedMultiplier = speedMult,
        windAngleOffsetPx = windOffset,
        waveCrestSurgePx = waveSurgePx,
        secondaryLayerAlpha = secAlpha,
        lightningBoltCount = boltCount,
        seaSprayParticleCount = sprayCount,
        sparkBurstMultiplier = sparkMult,
        canopyBeamAlpha = beamAlpha
    )
}

private class SurfaceRainParticle(
    var x: Float,
    var y: Float,
    val length: Float,
    val speed: Float,
    val alpha: Int
)

private class SurfaceEmberParticle(
    var x: Float,
    var y: Float,
    val size: Float,
    val speedY: Float,
    val driftSpeedX: Float,
    var phase: Float,
    val colorInt: Int
)

private class SurfaceFireflyParticle(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speedX: Float,
    val speedY: Float,
    var pulsePhase: Float
)

private class SurfaceSeaSprayParticle(
    var x: Float,
    var y: Float,
    val radius: Float,
    val speedX: Float,
    val speedY: Float,
    var phase: Float
)

/**
 * Hardware-accelerated translucent [View] that renders ambient atmosphere particles
 * (rain, beach waves, fireplace embers, forest fireflies, and varied crossfade track-change impacts)
 * directly on the GPU RenderNode tree without `SurfaceView` hole-punching (`PorterDuff.Mode.CLEAR`),
 * preserving 100% visibility and touch accessibility of the underlying Compose UI screens.
 *
 * Operates at a throttled 30fps frame cadence when active and pauses completely (0fps)
 * when [AtmosphereType.NONE] is selected and no transition is occurring.
 */
class AtmosphereSurfaceView(context: Context) : View(context), Choreographer.FrameCallback {

    var atmosphere: AtmosphereType = AtmosphereType.NONE
        set(value) {
            if (field != value) {
                field = value
                if (transitionVariant.atmosphere != value) {
                    transitionVariant = AtmosphereTransitionVariant.selectNextRandomVariant(value, transitionVariant)
                }
                if (isAttachedToWindow) {
                    updateRenderLoopState()
                    invalidate()
                }
            }
        }

    var isTransitioning: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value && dynamicEffectsEnabled) {
                    transitionStartMs = System.currentTimeMillis()
                    lightningSeed = transitionStartMs xor (transitionVariationNonce.toLong() * 2654435761L)
                    if (transitionVariant == AtmosphereTransitionVariant.NONE || transitionVariant.atmosphere != atmosphere) {
                        transitionVariant = AtmosphereTransitionVariant.selectNextRandomVariant(atmosphere, transitionVariant)
                    }
                }
                if (isAttachedToWindow) {
                    updateRenderLoopState()
                    invalidate()
                }
            }
        }

    var dynamicEffectsEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) {
                    updateRenderLoopState()
                    invalidate()
                }
            }
        }

    var crossfadeEnabled: Boolean = true
    var crossfadeDurationSeconds: Int = 6
    var crossfadeProgress: Float = 0f
    var atmosphereVolume: Float = 0.35f
    var transitionVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE

    var transitionVariationNonce: Int = 0
        set(value) {
            if (field != value) {
                field = value
                transitionStartMs = System.currentTimeMillis()
                lightningSeed = transitionStartMs xor (value.toLong() * 2654435761L)
                if (isAttachedToWindow) {
                    updateRenderLoopState()
                    invalidate()
                }
            }
        }

    var liveWeatherIntensity: Float = 0.55f
    var liveLightningFlashStrength: Float = 0f
    var liveWaveCrestEnergy: Float = 0f
    var liveLightningFlashNonce: Int = 0
        set(value) {
            if (field != value && value > 0) {
                field = value
                liveLightningStartMs = System.currentTimeMillis()
                lightningSeed = liveLightningStartMs xor (value.toLong() * 1140071481L)
                if (isAttachedToWindow) {
                    updateRenderLoopState()
                    invalidate()
                }
            } else {
                field = value
            }
        }

    private var loopRunning = false
    private var lastFrameTimeNs = 0L
    private var animPhase = 0f
    private var stochasticPhaseRad = Random.nextFloat() * 6.28f
    private var transitionStartMs = 0L
    private var liveLightningStartMs = 0L
    private var lightningSeed = 0L

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val reusablePath = AndroidPath()
    private val secondaryPath = AndroidPath()

    private val rainParticles = Array(52) {
        SurfaceRainParticle(
            x = Random.nextFloat(),
            y = Random.nextFloat(),
            length = Random.nextFloat() * 26f + 14f,
            speed = Random.nextFloat() * 0.028f + 0.020f,
            alpha = ((Random.nextFloat() * 0.34f + 0.14f) * 255f).toInt().coerceIn(20, 150)
        )
    }

    private val emberParticles = run {
        val baseColors = intArrayOf(
            AndroidColor.rgb(0xFF, 0x55, 0x00),
            AndroidColor.rgb(0xFF, 0x88, 0x00),
            AndroidColor.rgb(0xFF, 0xCC, 0x22),
            AndroidColor.rgb(0xFF, 0x2A, 0x00),
            AndroidColor.rgb(0xFF, 0xE6, 0x80)
        )
        Array(40) { i ->
            val base = baseColors[i % baseColors.size]
            val a = ((Random.nextFloat() * 0.50f + 0.22f) * 255f).toInt().coerceIn(35, 200)
            SurfaceEmberParticle(
                x = Random.nextFloat(),
                y = Random.nextFloat(),
                size = Random.nextFloat() * 4.2f + 1.4f,
                speedY = Random.nextFloat() * 0.0044f + 0.0020f,
                driftSpeedX = Random.nextFloat() * 0.0014f - 0.0007f,
                phase = Random.nextFloat() * (2f * PI.toFloat()),
                colorInt = AndroidColor.argb(a, AndroidColor.red(base), AndroidColor.green(base), AndroidColor.blue(base))
            )
        }
    }

    private val fireflies = Array(24) {
        SurfaceFireflyParticle(
            x = Random.nextFloat(),
            y = Random.nextFloat(),
            radius = Random.nextFloat() * 3.2f + 2.0f,
            speedX = Random.nextFloat() * 0.0026f - 0.0013f,
            speedY = Random.nextFloat() * 0.0026f - 0.0013f,
            pulsePhase = Random.nextFloat() * (2f * PI.toFloat())
        )
    }

    private val seaSprayParticles = Array(18) {
        SurfaceSeaSprayParticle(
            x = Random.nextFloat(),
            y = 0.72f + Random.nextFloat() * 0.26f,
            radius = Random.nextFloat() * 3.0f + 1.2f,
            speedX = Random.nextFloat() * 0.0035f - 0.00175f,
            speedY = Random.nextFloat() * 0.0038f + 0.0015f,
            phase = Random.nextFloat() * (2f * PI.toFloat())
        )
    }

    /**
     * Direct GPU canvas rendering: Android's hardware-accelerated [View.onDraw] already supplies
     * a GPU-backed `RecordingCanvas` owned by the View's native `RenderNode`. Avoiding nested
     * `RenderNode.beginRecording()` + `Canvas.drawRenderNode()` and full-screen `LAYER_TYPE_HARDWARE`
     * offscreen FBOs prevents fatal HWUI/RenderThread crashes inside Compose `AndroidView`.
     */
    val isGpuHardwareLayerEnabled: Boolean
        get() = layerType != View.LAYER_TYPE_SOFTWARE

    val isHardwareCanvasSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    val usesDirectHardwareCanvas: Boolean
        get() = layerType == View.LAYER_TYPE_NONE

    private var cachedDeepSwellShader: LinearGradient? = null
    private var cachedDeepSwellWaveY: Int = -1
    private var cachedDeepSwellHeight: Int = -1
    private var cachedDeepSwellTopColor: Int = 0

    private var cachedPrimaryWaveShader: LinearGradient? = null
    private var cachedPrimaryWaveY: Int = -1
    private var cachedPrimaryWaveHeight: Int = -1
    private var cachedPrimaryWaveTopColor: Int = 0
    private var cachedPrimaryWaveBottomColor: Int = 0

    init {
        setWillNotDraw(false)
        setLayerType(View.LAYER_TYPE_NONE, null)
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    private fun shouldAnimate(): Boolean {
        if (!isAttachedToWindow || visibility != View.VISIBLE || windowVisibility != View.VISIBLE) return false
        if (width <= 0 || height <= 0) return false
        return atmosphere != AtmosphereType.NONE || (isTransitioning && dynamicEffectsEnabled)
    }

    private fun updateRenderLoopState() {
        val active = shouldAnimate()
        if (active && !loopRunning) {
            if (android.os.Looper.myLooper() == null) return
            loopRunning = true
            lastFrameTimeNs = 0L
            try {
                Choreographer.getInstance().postFrameCallback(this)
            } catch (_: Throwable) {
                loopRunning = false
            }
        } else if (!active && loopRunning) {
            stopRenderLoop()
            if (isAttachedToWindow) {
                try { invalidate() } catch (_: Throwable) {}
            }
        }
    }

    fun stopRenderLoop() {
        loopRunning = false
        if (android.os.Looper.myLooper() != null) {
            try {
                Choreographer.getInstance().removeFrameCallback(this)
            } catch (_: Throwable) {
            }
        }
        fillPaint.shader = null
        strokePaint.shader = null
        cachedDeepSwellShader = null
        cachedPrimaryWaveShader = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (width > 0 && height > 0) {
            updateRenderLoopState()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateRenderLoopState()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateRenderLoopState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateRenderLoopState()
    }

    override fun onDetachedFromWindow() {
        stopRenderLoop()
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!loopRunning || !shouldAnimate()) {
            loopRunning = false
            return
        }
        // Throttle to ~30fps (32ms interval) to minimize GPU/CPU power draw while keeping motion fluid
        if (lastFrameTimeNs == 0L || frameTimeNanos - lastFrameTimeNs >= 32_000_000L) {
            lastFrameTimeNs = frameTimeNanos
            animPhase = (animPhase + 0.016f) % 1.0f
            stochasticPhaseRad = (stochasticPhaseRad + 0.021f) % (20f * PI.toFloat())
            try {
                invalidate()
            } catch (_: Throwable) {
            }
        }
        if (loopRunning && shouldAnimate()) {
            try {
                Choreographer.getInstance().postFrameCallback(this)
            } catch (_: Throwable) {
                loopRunning = false
            }
        } else {
            loopRunning = false
        }
    }

    override fun onDraw(c: AndroidCanvas) {
        super.onDraw(c)
        if (atmosphere == AtmosphereType.NONE && (!isTransitioning || !dynamicEffectsEnabled)) return

        val widthPx = width.takeIf { it > 0 } ?: c.width
        val heightPx = height.takeIf { it > 0 } ?: c.height
        val w = widthPx.toFloat()
        val ht = heightPx.toFloat()
        if (!w.isFinite() || !ht.isFinite() || w <= 0f || ht <= 0f) return

        // Draw directly onto Android's hardware-accelerated RecordingCanvas without nested
        // RenderNode recording or full-screen offscreen hardware FBO layers.
        try {
            drawAtmosphereToCanvas(c, w, ht)
        } catch (_: Throwable) {
            fillPaint.shader = null
            strokePaint.shader = null
        }
    }

    private fun drawAtmosphereToCanvas(c: AndroidCanvas, w: Float, ht: Float) {
        val elapsedMs = if (isTransitioning) {
            (System.currentTimeMillis() - transitionStartMs).coerceAtLeast(0L)
        } else 0L

        val impact = computeAtmosphereVisualImpactFrame(
                atmosphere = atmosphere,
                isTransitioning = isTransitioning && dynamicEffectsEnabled,
                crossfadeEnabled = crossfadeEnabled,
                crossfadeDurationSeconds = crossfadeDurationSeconds,
                crossfadeProgress = crossfadeProgress,
                atmosphereVolume = atmosphereVolume,
                transitionVariant = transitionVariant,
                elapsedTransitionMs = elapsedMs,
                stochasticPhaseRad = stochasticPhaseRad
            )
            // Compute live lightning double-flicker flash envelope when the generative storm engine strikes
            val liveLightningElapsedMs = if (liveLightningStartMs > 0L) {
                (System.currentTimeMillis() - liveLightningStartMs).coerceAtLeast(0L)
            } else Long.MAX_VALUE
            val liveLightningFlash = if (atmosphere == AtmosphereType.RAINING && dynamicEffectsEnabled && liveLightningElapsedMs < 1150L) {
                val baseStrength = liveLightningFlashStrength.coerceIn(0.55f, 1.0f)
                val envelope = when {
                    liveLightningElapsedMs < 85L -> 1.0f - (liveLightningElapsedMs / 85f) * 0.65f
                    liveLightningElapsedMs < 200L -> 0.35f + ((liveLightningElapsedMs - 85L) / 115f) * 0.65f
                    else -> {
                        val rem = 1f - ((liveLightningElapsedMs - 200L) / 950f).coerceIn(0f, 1f)
                        rem * rem * 0.92f
                    }
                }
                (envelope * baseStrength).coerceIn(0f, 1f)
            } else 0f

            val flashVal = maxOf(impact.flashIntensity, liveLightningFlash)

            when (atmosphere) {
                AtmosphereType.RAINING -> {
                    val rainIntensity = liveWeatherIntensity.coerceIn(0.20f, 1.0f)
                    strokePaint.strokeWidth = if (flashVal > 0.25f) 2.5f else (1.4f + rainIntensity * 1.1f)
                    val windX = impact.windAngleOffsetPx * (0.55f + 0.65f * rainIntensity)
                    val speedScale = impact.particleSpeedMultiplier * (0.62f + 0.68f * rainIntensity)
                    val visibleDropCount = ((0.38f + 0.62f * rainIntensity) * rainParticles.size)
                        .toInt()
                        .coerceIn(14, rainParticles.size)
                    for (idx in 0 until visibleDropCount) {
                        val drop = rainParticles[idx]
                        drop.y += drop.speed * speedScale
                        drop.x = (drop.x + (windX / w) * 0.16f + 1.0f) % 1.0f
                        if (drop.y > 1.0f) {
                            drop.y = -0.05f
                            drop.x = Random.nextFloat()
                        }
                        val sx = drop.x * w
                        val sy = drop.y * ht
                        val boostAlpha = ((drop.alpha * (0.65f + 0.55f * rainIntensity)).toInt() + (flashVal * 55f).toInt()).coerceIn(20, 210)
                        strokePaint.color = AndroidColor.argb(boostAlpha, 0x88, 0xC0, 0xD0)
                        c.drawLine(sx, sy, sx + windX, sy + drop.length * (0.78f + 0.40f * rainIntensity + 0.30f * flashVal), strokePaint)
                    }

                    if (flashVal > 0.001f && dynamicEffectsEnabled) {
                        val skyColorTop = when (impact.activeVariant) {
                            AtmosphereTransitionVariant.RAIN_SHEET_LIGHTNING_DELUGE ->
                                AndroidColor.argb((0.58f * flashVal * 255).toInt().coerceIn(0, 255), 0xD8, 0xEE, 0xFF)
                            AtmosphereTransitionVariant.RAIN_STACCATO_STORM_FRONT ->
                                AndroidColor.argb((0.52f * flashVal * 255).toInt().coerceIn(0, 255), 0xB3, 0xE5, 0xFC)
                            else ->
                                AndroidColor.argb((0.50f * flashVal * 255).toInt().coerceIn(0, 255), 0xE5, 0xF4, 0xFF)
                        }
                        fillPaint.shader = LinearGradient(
                            0f, 0f, 0f, ht,
                            intArrayOf(
                                skyColorTop,
                                AndroidColor.argb((0.25f * flashVal * 255).toInt().coerceIn(0, 255), 0x80, 0xD8, 0xFF),
                                AndroidColor.TRANSPARENT
                            ),
                            null,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null

                        val rand = Random(lightningSeed)
                        val effectiveBoltCount = maxOf(
                            impact.lightningBoltCount,
                            if (liveLightningFlash > 0.14f) (if (liveLightningFlashStrength > 0.78f) 2 else 1) else 0
                        )
                        for (boltIdx in 0 until effectiveBoltCount) {
                            var curX = w * (0.20f + boltIdx * 0.28f + rand.nextFloat() * 0.22f).coerceIn(0.12f, 0.88f)
                            var curY = 0f
                            reusablePath.reset()
                            reusablePath.moveTo(curX, curY)
                            val steps = 8
                            val reachY = if (impact.activeVariant == AtmosphereTransitionVariant.RAIN_SHEET_LIGHTNING_DELUGE) {
                                ht * 0.42f
                            } else {
                                ht * 0.68f
                            }
                            for (s in 1..steps) {
                                val nextY = reachY * (s.toFloat() / steps)
                                val nextX = curX + (rand.nextFloat() * 74f - 37f)
                                reusablePath.lineTo(nextX, nextY)
                                // Forked sub-branch on primary bolt
                                if (s == 4 && (impact.activeVariant == AtmosphereTransitionVariant.RAIN_FORKED_THUNDERBOLT || liveLightningFlashStrength > 0.72f)) {
                                    secondaryPath.reset()
                                    secondaryPath.moveTo(nextX, nextY)
                                    secondaryPath.lineTo(nextX + 42f, nextY + ht * 0.12f)
                                    secondaryPath.lineTo(nextX + 64f, nextY + ht * 0.22f)
                                    strokePaint.strokeWidth = 3.2f
                                    strokePaint.color = AndroidColor.argb((0.55f * flashVal * 255).toInt().coerceIn(0, 255), 0x80, 0xEA, 0xFF)
                                    c.drawPath(secondaryPath, strokePaint)
                                }
                                curX = nextX
                                curY = nextY
                            }
                            strokePaint.strokeWidth = 7f
                            strokePaint.color = AndroidColor.argb((0.60f * flashVal * 255).toInt().coerceIn(0, 255), 0x00, 0xE5, 0xFF)
                            c.drawPath(reusablePath, strokePaint)

                            strokePaint.strokeWidth = 2.4f
                            strokePaint.color = AndroidColor.argb((0.92f * flashVal * 255).toInt().coerceIn(0, 255), 0xFF, 0xFF, 0xFF)
                            c.drawPath(reusablePath, strokePaint)
                        }
                    }
                }

                AtmosphereType.BEACH_SIDE -> {
                    val liveCrest = liveWaveCrestEnergy.coerceIn(0f, 1f)
                    val surgeOffset = impact.waveCrestSurgePx + liveCrest * 34f
                    val waveBaseY = (ht * 0.88f - surgeOffset * 0.85f).coerceIn(ht * 0.62f, ht * 0.90f)

                    // Secondary deep counter-swell wave (visible especially during crossfade transitions)
                    secondaryPath.reset()
                    secondaryPath.moveTo(0f, ht)
                    secondaryPath.lineTo(0f, waveBaseY - 12f)
                    var sx = 0f
                    val waveStep = 32f
                    while (sx <= w) {
                        val spy = (waveBaseY - 10f) +
                            cos((sx / w * 3f * PI - animPhase * 2f * PI + stochasticPhaseRad * 0.2f)).toFloat() * (11f + flashVal * 16f)
                        secondaryPath.lineTo(sx, spy)
                        sx += waveStep
                    }
                    secondaryPath.lineTo(w, ht)
                    secondaryPath.close()

                    val deepSwellTop = if (impact.activeVariant == AtmosphereTransitionVariant.BEACH_BIOLUMINESCENT_TIDE_WASH) {
                        AndroidColor.argb((44 + flashVal * 95).toInt().coerceIn(0, 200), 0x18, 0xFF, 0xFF)
                    } else {
                        AndroidColor.argb((38 + flashVal * 75).toInt().coerceIn(0, 180), 0x00, 0xB8, 0xD4)
                    }
                    val quantWaveY = (waveBaseY / 4f).toInt()
                    val quantHt = ht.toInt()
                    if (cachedDeepSwellShader == null ||
                        cachedDeepSwellWaveY != quantWaveY ||
                        cachedDeepSwellHeight != quantHt ||
                        cachedDeepSwellTopColor != deepSwellTop
                    ) {
                        cachedDeepSwellWaveY = quantWaveY
                        cachedDeepSwellHeight = quantHt
                        cachedDeepSwellTopColor = deepSwellTop
                        cachedDeepSwellShader = LinearGradient(
                            0f, waveBaseY - 32f, 0f, ht,
                            deepSwellTop,
                            AndroidColor.argb(95, 0x00, 0x4D, 0x66),
                            Shader.TileMode.CLAMP
                        )
                    }
                    fillPaint.shader = cachedDeepSwellShader
                    c.drawPath(secondaryPath, fillPaint)
                    fillPaint.shader = null

                    // Primary foreground ocean wave
                    reusablePath.reset()
                    reusablePath.moveTo(0f, ht)
                    reusablePath.lineTo(0f, waveBaseY)
                    var px = 0f
                    val amp = 14f + flashVal * 18f
                    while (px <= w) {
                        val py = waveBaseY + sin((px / w * 4f * PI + animPhase * 2f * PI)).toFloat() * amp
                        reusablePath.lineTo(px, py)
                        px += waveStep
                    }
                    reusablePath.lineTo(w, ht)
                    reusablePath.close()

                    val primaryTopColor = AndroidColor.argb((58 + flashVal * 82).toInt().coerceIn(0, 220), 0x00, 0xE5, 0xFF)
                    val primaryBottomColor = AndroidColor.argb((118 + flashVal * 60).toInt().coerceIn(0, 235), 0x00, 0x77, 0x99)
                    if (cachedPrimaryWaveShader == null ||
                        cachedPrimaryWaveY != quantWaveY ||
                        cachedPrimaryWaveHeight != quantHt ||
                        cachedPrimaryWaveTopColor != primaryTopColor ||
                        cachedPrimaryWaveBottomColor != primaryBottomColor
                    ) {
                        cachedPrimaryWaveY = quantWaveY
                        cachedPrimaryWaveHeight = quantHt
                        cachedPrimaryWaveTopColor = primaryTopColor
                        cachedPrimaryWaveBottomColor = primaryBottomColor
                        cachedPrimaryWaveShader = LinearGradient(
                            0f, waveBaseY - 20f, 0f, ht,
                            primaryTopColor,
                            primaryBottomColor,
                            Shader.TileMode.CLAMP
                        )
                    }
                    fillPaint.shader = cachedPrimaryWaveShader
                    c.drawPath(reusablePath, fillPaint)
                    fillPaint.shader = null

                    // Sea-spray foam droplets & bioluminescent crest sparkles
                    val activeSpray = impact.seaSprayParticleCount.coerceIn(0, seaSprayParticles.size)
                    for (idx in 0 until activeSpray) {
                        val sp = seaSprayParticles[idx]
                        sp.y -= sp.speedY * impact.particleSpeedMultiplier
                        sp.x = (sp.x + sp.speedX + 1.0f) % 1.0f
                        sp.phase += 0.08f
                        if (sp.y < 0.56f) {
                            sp.y = (waveBaseY / ht).coerceIn(0.68f, 0.94f)
                            sp.x = Random.nextFloat()
                        }
                        val sprayAlpha = ((0.30f + 0.55f * flashVal) * (sin(sp.phase) * 0.5f + 0.5f) * 255f)
                            .toInt().coerceIn(15, 220)
                        fillPaint.color = if (impact.activeVariant == AtmosphereTransitionVariant.BEACH_BIOLUMINESCENT_TIDE_WASH) {
                            AndroidColor.argb(sprayAlpha, 0x84, 0xFF, 0xFF)
                        } else {
                            AndroidColor.argb(sprayAlpha, 0xE0, 0xF7, 0xFA)
                        }
                        c.drawCircle(sp.x * w, sp.y * ht, sp.radius * (1f + 0.5f * flashVal), fillPaint)
                    }
                }

                AtmosphereType.FIREPLACE -> {
                    fillPaint.shader = null
                    val sparkBoost = impact.sparkBurstMultiplier
                    val isVortex = impact.activeVariant == AtmosphereTransitionVariant.FIRE_CHIMNEY_UPDRAFT_VORTEX && flashVal > 0.05f
                    val isTwinFlare = impact.activeVariant == AtmosphereTransitionVariant.FIRE_RESIN_POCKET_FLARE && flashVal > 0.05f

                    for (ember in emberParticles) {
                        ember.y -= ember.speedY * sparkBoost
                        ember.phase += 0.045f * sparkBoost
                        val vortexSwirl = if (isVortex) {
                            sin(ember.y * 8f + animPhase * 6.28f) * 0.0055f * flashVal
                        } else 0f
                        ember.x = (ember.x + sin(ember.phase) * ember.driftSpeedX + vortexSwirl + 1.0f) % 1.0f
                        if (ember.y < 0.08f) {
                            ember.y = 0.98f
                            ember.x = if (isTwinFlare) {
                                if (Random.nextBoolean()) 0.25f + Random.nextFloat() * 0.16f else 0.58f + Random.nextFloat() * 0.16f
                            } else {
                                Random.nextFloat()
                            }
                        }
                        fillPaint.color = ember.colorInt
                        val sx = ember.x * w
                        val sy = ember.y * ht
                        val radius = ember.size * (1f + 0.35f * flashVal)
                        c.drawCircle(sx, sy, radius, fillPaint)

                        // Draw rising golden-white spark streaks during Log Collapse Spark Shower
                        if (flashVal > 0.12f && impact.activeVariant == AtmosphereTransitionVariant.FIRE_LOG_COLLAPSE_SPARK_SHOWER) {
                            strokePaint.strokeWidth = 1.8f
                            strokePaint.color = AndroidColor.argb((180 * flashVal).toInt().coerceIn(0, 230), 0xFF, 0xE5, 0x7F)
                            c.drawLine(sx, sy, sx - vortexSwirl * w * 3f, sy + radius * 3.8f, strokePaint)
                        }
                    }

                    if (flashVal > 0.001f && dynamicEffectsEnabled) {
                        val centerX = when (impact.activeVariant) {
                            AtmosphereTransitionVariant.FIRE_RESIN_POCKET_FLARE ->
                                w * (0.5f + 0.18f * sin(elapsedMs * 0.005f))
                            else -> w * 0.5f
                        }
                        fillPaint.shader = RadialGradient(
                            centerX, ht * 0.76f, w * (0.75f + 0.20f * flashVal),
                            intArrayOf(
                                AndroidColor.argb((0.46f * flashVal * 255).toInt().coerceIn(0, 255), 0xFF, 0x77, 0x00),
                                AndroidColor.argb((0.24f * flashVal * 255).toInt().coerceIn(0, 255), 0xFF, 0x3D, 0x00),
                                AndroidColor.TRANSPARENT
                            ),
                            null,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null
                    }
                }

                AtmosphereType.NIGHT_FOREST -> {
                    // Render canopy moonlight / bioluminescent glade aura during transitions
                    if (impact.canopyBeamAlpha > 2 && dynamicEffectsEnabled) {
                        if (impact.activeVariant == AtmosphereTransitionVariant.FOREST_MOONLIGHT_OWL_ECHO) {
                            fillPaint.shader = LinearGradient(
                                w * 0.2f, 0f, w * 0.75f, ht * 0.85f,
                                intArrayOf(
                                    AndroidColor.argb(impact.canopyBeamAlpha, 0xA7, 0xFF, 0xEB),
                                    AndroidColor.argb(impact.canopyBeamAlpha / 2, 0x10, 0xB9, 0x81),
                                    AndroidColor.TRANSPARENT
                                ),
                                null,
                                Shader.TileMode.CLAMP
                            )
                        } else {
                            fillPaint.shader = RadialGradient(
                                w * 0.5f, ht * 0.62f, w * 0.82f,
                                intArrayOf(
                                    AndroidColor.argb(impact.canopyBeamAlpha, 0x69, 0xF0, 0xAE),
                                    AndroidColor.argb(impact.canopyBeamAlpha / 2, 0x00, 0xE6, 0x76),
                                    AndroidColor.TRANSPARENT
                                ),
                                null,
                                Shader.TileMode.CLAMP
                            )
                        }
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null
                    }

                    val speedMult = impact.particleSpeedMultiplier
                    val isGustSwarm = impact.activeVariant == AtmosphereTransitionVariant.FOREST_CANOPY_GUST_FIREFLY_SWARM && flashVal > 0.05f
                    val isRisingSpore = impact.activeVariant == AtmosphereTransitionVariant.FOREST_BIOLUMINESCENT_GLADE_PULSE && flashVal > 0.05f

                    for (ff in fireflies) {
                        val gustX = if (isGustSwarm) 0.0042f * flashVal else (impact.windAngleOffsetPx / w) * 0.12f
                        val liftY = if (isRisingSpore) -0.0032f * flashVal else 0f
                        ff.x = (ff.x + ff.speedX * speedMult + gustX + 1.0f) % 1.0f
                        ff.y = (ff.y + ff.speedY * speedMult + liftY + 1.0f) % 1.0f
                        ff.pulsePhase += 0.06f * (1f + 0.65f * flashVal)
                        val pulse = (sin(ff.pulsePhase) * 0.5f + 0.5f)
                        val alpha = ((0.45f + 0.40f * flashVal) * pulse * 255f).toInt().coerceIn(12, 225)
                        fillPaint.color = if (impact.activeVariant == AtmosphereTransitionVariant.FOREST_MOONLIGHT_OWL_ECHO && flashVal > 0.1f) {
                            AndroidColor.argb(alpha, 0xA7, 0xFF, 0xEB)
                        } else {
                            AndroidColor.argb(alpha, 0xC6, 0xFF, 0x00)
                        }
                        c.drawCircle(
                            ff.x * w,
                            ff.y * ht,
                            ff.radius * (0.8f + pulse * 0.45f + flashVal * 0.55f),
                            fillPaint
                        )
                    }
                }

                AtmosphereType.CORIOLIS_SPICE_STORM -> {
                    // Horizontal Spice Mélange & Erg Sandstone silica gale streaks + Poison Blue (#00D8FF) triboelectric arcs
                    val speedScale = impact.particleSpeedMultiplier
                    val windDrift = impact.windAngleOffsetPx
                    for ((idx, grain) in rainParticles.withIndex()) {
                        grain.x = (grain.x + grain.speed * speedScale * 0.85f) % 1.0f
                        grain.y = (grain.y + sin(stochasticPhaseRad + idx * 0.35f) * 0.0018f + 1.0f) % 1.0f
                        val sx = grain.x * w
                        val sy = grain.y * ht
                        val isBlueIonMote = idx % 7 == 0
                        val boostAlpha = (grain.alpha + (flashVal * 70f).toInt()).coerceIn(25, 225)
                        strokePaint.strokeWidth = if (isBlueIonMote) 2.3f else 1.8f
                        strokePaint.color = if (isBlueIonMote) {
                            AndroidColor.argb(boostAlpha, 0x00, 0xD8, 0xFF) // Water of Life Poison Blue static mote
                        } else if (idx % 2 == 0) {
                            AndroidColor.argb(boostAlpha, 0xE0, 0x5A, 0x1B) // Spice Mélange Cinnamon-Orange
                        } else {
                            AndroidColor.argb(boostAlpha, 0xDF, 0xA8, 0x58) // Erg Sandstone Gold
                        }
                        val streakLen = grain.length * (1.15f + 0.55f * flashVal) + windDrift * 0.35f
                        c.drawLine(sx, sy, sx + streakLen, sy - 2.5f, strokePaint)
                    }

                    if (flashVal > 0.001f && dynamicEffectsEnabled) {
                        fillPaint.shader = LinearGradient(
                            0f, 0f, w, ht,
                            intArrayOf(
                                AndroidColor.argb((0.46f * flashVal * 255).toInt().coerceIn(0, 255), 0xE0, 0x5A, 0x1B),
                                AndroidColor.argb((0.28f * flashVal * 255).toInt().coerceIn(0, 255), 0xDF, 0xA8, 0x58),
                                AndroidColor.TRANSPARENT
                            ),
                            null,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null

                        // High-contrast Water of Life Poison Blue (#00D8FF) triboelectric sand-lightning arcs
                        val rand = Random(lightningSeed)
                        for (arcIdx in 0 until impact.lightningBoltCount) {
                            var curX = w * (0.08f + rand.nextFloat() * 0.25f)
                            var curY = ht * (0.18f + arcIdx * 0.24f + rand.nextFloat() * 0.14f).coerceIn(0.12f, 0.85f)
                            reusablePath.reset()
                            reusablePath.moveTo(curX, curY)
                            val steps = 7
                            for (s in 1..steps) {
                                val nextX = curX + (w * 0.72f / steps)
                                val nextY = curY + (rand.nextFloat() * 56f - 28f)
                                reusablePath.lineTo(nextX, nextY)
                                curX = nextX
                                curY = nextY
                            }
                            strokePaint.strokeWidth = 6.2f
                            strokePaint.color = AndroidColor.argb((0.65f * flashVal * 255).toInt().coerceIn(0, 255), 0x00, 0xD8, 0xFF)
                            c.drawPath(reusablePath, strokePaint)
                            strokePaint.strokeWidth = 2.0f
                            strokePaint.color = AndroidColor.argb((0.92f * flashVal * 255).toInt().coerceIn(0, 255), 0xE0, 0xFA, 0xFF)
                            c.drawPath(reusablePath, strokePaint)
                        }
                    }
                }

                AtmosphereType.SIETCH_WATER_CAVERN -> {
                    // Subterranean Sietch Tabr cistern: Poison Blue (#00D8FF) & Ibad Indigo (#0066CC) concentric water rings
                    val centerX = w * 0.5f
                    val centerY = ht * 0.74f
                    val maxRadius = w * (0.58f + 0.18f * flashVal)
                    strokePaint.style = Paint.Style.STROKE
                    for (ringIdx in 0 until 4) {
                        val ringPhase = ((animPhase + ringIdx * 0.25f) % 1.0f)
                        val r = maxRadius * ringPhase
                        val ringAlpha = ((1f - ringPhase) * (0.48f + 0.45f * flashVal) * 255f).toInt().coerceIn(10, 220)
                        strokePaint.strokeWidth = 2.2f + (1f - ringPhase) * 2.4f
                        strokePaint.color = if (ringIdx % 2 == 0) {
                            AndroidColor.argb(ringAlpha, 0x00, 0xD8, 0xFF) // Poison Blue
                        } else {
                            AndroidColor.argb(ringAlpha, 0x2C, 0xE5, 0x9B) // Oasis Verdigris caustic
                        }
                        c.drawOval(
                            centerX - r,
                            centerY - r * 0.38f,
                            centerX + r,
                            centerY + r * 0.38f,
                            strokePaint
                        )
                    }

                    // Floating windtrap moisture condensation motes
                    for ((idx, ff) in fireflies.withIndex()) {
                        ff.y = (ff.y - 0.0018f * impact.particleSpeedMultiplier + 1.0f) % 1.0f
                        ff.x = (ff.x + sin(ff.pulsePhase + idx) * 0.0009f + 1.0f) % 1.0f
                        ff.pulsePhase += 0.05f
                        val pulse = (sin(ff.pulsePhase) * 0.5f + 0.5f)
                        val alpha = ((0.42f + 0.45f * flashVal) * pulse * 255f).toInt().coerceIn(18, 230)
                        fillPaint.color = AndroidColor.argb(alpha, 0x00, 0xD8, 0xFF)
                        c.drawCircle(ff.x * w, ff.y * ht, ff.radius * (0.85f + 0.45f * flashVal), fillPaint)
                    }
                }

                AtmosphereType.THUMPER_SHAI_HULUD -> {
                    // Fremen Thumper seismic shockwave rings + rising Erg Sandstone & Spice dust particles
                    val thumperX = w * 0.5f
                    val thumperY = ht * 0.88f
                    val maxShockRadius = w * (0.72f + 0.24f * flashVal)
                    for (waveIdx in 0 until 3) {
                        val p = ((animPhase * 1.25f + waveIdx * 0.33f) % 1.0f)
                        val r = maxShockRadius * p
                        val alpha = ((1f - p) * (0.44f + 0.50f * flashVal) * 255f).toInt().coerceIn(12, 225)
                        strokePaint.strokeWidth = 2.6f + (1f - p) * 2.5f
                        strokePaint.color = if (waveIdx == 0 && flashVal > 0.1f) {
                            AndroidColor.argb(alpha, 0x00, 0xD8, 0xFF) // Poison Blue electrostatic crest
                        } else {
                            AndroidColor.argb(alpha, 0xDF, 0xA8, 0x58) // Erg Sandstone seismic ring
                        }
                        c.drawArc(
                            thumperX - r,
                            thumperY - r * 0.55f,
                            thumperX + r,
                            thumperY + r * 0.55f,
                            195f,
                            150f,
                            false,
                            strokePaint
                        )
                    }

                    // Rising sand avalanche & spice motes kicked up by the thumper
                    val boost = impact.sparkBurstMultiplier
                    for ((idx, ember) in emberParticles.withIndex()) {
                        ember.y -= ember.speedY * boost * 1.15f
                        ember.phase += 0.05f * boost
                        ember.x = (ember.x + sin(ember.phase) * ember.driftSpeedX * 1.5f + 1.0f) % 1.0f
                        if (ember.y < 0.12f) {
                            ember.y = 0.96f
                            ember.x = Random.nextFloat()
                        }
                        fillPaint.color = if (idx % 6 == 0) {
                            AndroidColor.argb(175, 0x00, 0xD8, 0xFF)
                        } else {
                            ember.colorInt
                        }
                        c.drawCircle(ember.x * w, ember.y * ht, ember.size * (1f + 0.35f * flashVal), fillPaint)
                    }
                }

                AtmosphereType.ORNITHOPTER_COCKPIT -> {
                    // Imperial Ornithopter Cockpit HUD: aerodynamic canopy spice shear + subtle avionics elevation ticks
                    val hudAlpha = (48 + (flashVal * 120f).toInt()).coerceIn(32, 185)
                    strokePaint.strokeWidth = 1.4f
                    strokePaint.color = AndroidColor.argb(hudAlpha, 0x00, 0xD8, 0xFF) // Poison Blue avionics reticle ticks

                    // Subtle side pitch-ladder ticks along left & right cockpit canopy edges
                    val tickCount = 6
                    for (t in 1..tickCount) {
                        val ty = ht * (0.20f + t * 0.09f) + sin(animPhase * 2f * PI.toFloat()) * 4f
                        val tickW = if (t % 2 == 0) 22f else 13f
                        c.drawLine(18f, ty, 18f + tickW, ty, strokePaint)
                        c.drawLine(w - 18f - tickW, ty, w - 18f, ty, strokePaint)
                    }

                    // Diagonal canopy dust shear particles
                    val speedScale = impact.particleSpeedMultiplier
                    for ((idx, drop) in rainParticles.withIndex()) {
                        if (idx % 2 != 0) continue
                        drop.x = (drop.x + drop.speed * speedScale * 0.75f) % 1.0f
                        drop.y = (drop.y + drop.speed * speedScale * 0.35f) % 1.0f
                        val sx = drop.x * w
                        val sy = drop.y * ht
                        strokePaint.strokeWidth = 1.7f
                        strokePaint.color = AndroidColor.argb(
                            (drop.alpha + (flashVal * 60f).toInt()).coerceIn(20, 195),
                            0xDF,
                            0xA8,
                            0x58
                        )
                        c.drawLine(sx, sy, sx + 18f, sy + 8f, strokePaint)
                    }

                    if (flashVal > 0.01f && dynamicEffectsEnabled) {
                        // Holtzman shield harmonic shimmer across the canopy
                        fillPaint.shader = RadialGradient(
                            w * 0.5f, ht * 0.38f, w * 0.78f,
                            intArrayOf(
                                AndroidColor.argb((0.36f * flashVal * 255).toInt().coerceIn(0, 255), 0x00, 0xD8, 0xFF),
                                AndroidColor.argb((0.20f * flashVal * 255).toInt().coerceIn(0, 255), 0xE0, 0x5A, 0x1B),
                                AndroidColor.TRANSPARENT
                            ),
                            null,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null
                    }
                }

                AtmosphereType.MIDNIGHT_VINYL -> {
                    // Cozy late-night turntable listening room: soft amber drifting dust motes
                    // + subtle concentric 33⅓ RPM groove sheen + warm tube-lamp needle-drop pulse
                    val speedScale = impact.particleSpeedMultiplier
                    val platterAngle = animPhase * 2f * PI.toFloat()

                    // Subtle concentric vinyl sheen arcs centered slightly above middle
                    val cx = w * 0.5f
                    val cy = ht * 0.44f
                    val baseR = minOf(w, ht) * 0.26f
                    strokePaint.strokeWidth = 1.25f
                    for (ring in 0..3) {
                        val r = baseR + ring * (minOf(w, ht) * 0.075f)
                        val shimmer = 0.55f + 0.45f * sin(platterAngle + ring * 1.15f)
                        val ringAlpha = ((24 + 22 * shimmer + flashVal * 70f).toInt()).coerceIn(14, 150)
                        strokePaint.color = AndroidColor.argb(ringAlpha, 0xF5, 0x9E, 0x0B)
                        c.drawCircle(cx, cy, r, strokePaint)
                    }

                    // Floating warm lamp-lit turntable dust motes
                    for ((idx, ember) in emberParticles.withIndex()) {
                        if (idx % 2 != 0) continue
                        ember.y = (ember.y - ember.speedY * 0.28f * speedScale + 1f) % 1f
                        ember.phase += 0.03f
                        ember.x = (ember.x + sin(ember.phase) * ember.driftSpeedX * 0.65f + 1f) % 1f
                        val twinkle = 0.48f + 0.52f * sin(platterAngle * 1.4f + idx * 1.7f)
                        val moteAlpha = ((55 + 95 * twinkle + flashVal * 80f).toInt()).coerceIn(30, 215)
                        fillPaint.color = if (idx % 6 == 0) {
                            AndroidColor.argb(moteAlpha, 0xF9, 0x73, 0x16)
                        } else {
                            AndroidColor.argb(moteAlpha, 0xFB, 0xBF, 0x24)
                        }
                        c.drawCircle(ember.x * w, ember.y * ht, ember.size * (0.68f + 0.35f * twinkle), fillPaint)
                    }

                    if (flashVal > 0.01f && dynamicEffectsEnabled) {
                        // Warm vacuum-tube glow bloom on needle-drop or side-B flip
                        fillPaint.shader = RadialGradient(
                            cx, cy, maxOf(w, ht) * 0.65f,
                            intArrayOf(
                                AndroidColor.argb((0.30f * flashVal * 255).toInt().coerceIn(0, 255), 0xF5, 0x9E, 0x0B),
                                AndroidColor.argb((0.16f * flashVal * 255).toInt().coerceIn(0, 255), 0xF0, 0x0E, 0x62),
                                AndroidColor.TRANSPARENT
                            ),
                            null,
                            Shader.TileMode.CLAMP
                        )
                        c.drawRect(0f, 0f, w, ht, fillPaint)
                        fillPaint.shader = null
                    }
                }

                AtmosphereType.NONE -> {}
            }
    }
}

/**
 * Hardware-accelerated media overlay rendered via [AtmosphereSurfaceView]
 * to offload ambient atmosphere particles, crossfade-linked swells, and varied track-change
 * transition effects from the CPU to the GPU.
 */
@Composable
fun AtmosphereVisualOverlay(
    atmosphere: AtmosphereType,
    isTransitioning: Boolean,
    modifier: Modifier = Modifier,
    dynamicEffectsEnabled: Boolean = true,
    crossfadeEnabled: Boolean = true,
    crossfadeDurationSeconds: Int = 6,
    crossfadeProgress: Float = 0f,
    atmosphereVolume: Float = 0.35f,
    transitionVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE,
    transitionVariationNonce: Int = 0,
    liveWeatherIntensity: Float = 0.55f,
    liveLightningFlashNonce: Int = 0,
    liveLightningFlashStrength: Float = 0f,
    liveWaveCrestEnergy: Float = 0f
) {
    if (atmosphere == AtmosphereType.NONE && !isTransitioning) return

    AndroidView(
        factory = { context ->
            AtmosphereSurfaceView(context).apply {
                this.atmosphere = atmosphere
                this.dynamicEffectsEnabled = dynamicEffectsEnabled
                this.crossfadeEnabled = crossfadeEnabled
                this.crossfadeDurationSeconds = crossfadeDurationSeconds
                this.crossfadeProgress = crossfadeProgress
                this.atmosphereVolume = atmosphereVolume
                this.transitionVariant = transitionVariant
                this.transitionVariationNonce = transitionVariationNonce
                this.liveWeatherIntensity = liveWeatherIntensity
                this.liveLightningFlashStrength = liveLightningFlashStrength
                this.liveWaveCrestEnergy = liveWaveCrestEnergy
                this.liveLightningFlashNonce = liveLightningFlashNonce
                this.isTransitioning = isTransitioning
            }
        },
        update = { surfaceView ->
            surfaceView.atmosphere = atmosphere
            surfaceView.dynamicEffectsEnabled = dynamicEffectsEnabled
            surfaceView.crossfadeEnabled = crossfadeEnabled
            surfaceView.crossfadeDurationSeconds = crossfadeDurationSeconds
            surfaceView.crossfadeProgress = crossfadeProgress
            surfaceView.atmosphereVolume = atmosphereVolume
            surfaceView.transitionVariant = transitionVariant
            surfaceView.transitionVariationNonce = transitionVariationNonce
            surfaceView.liveWeatherIntensity = liveWeatherIntensity
            surfaceView.liveLightningFlashStrength = liveLightningFlashStrength
            surfaceView.liveWaveCrestEnergy = liveWaveCrestEnergy
            surfaceView.liveLightningFlashNonce = liveLightningFlashNonce
            surfaceView.isTransitioning = isTransitioning
        },
        onRelease = { surfaceView ->
            surfaceView.stopRenderLoop()
        },
        modifier = modifier
            .fillMaxSize()
            .testTag("atmosphere_hardware_surface_overlay")
    )
}
