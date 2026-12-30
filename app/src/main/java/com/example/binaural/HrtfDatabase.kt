package com.example.binaural

import com.example.openjoc.HrtfProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Computed HRTF filter pair for a specific listener-relative (azimuth, elevation) coordinate.
 * - [itdSamplesLeft] / [itdSamplesRight]: Woodworth spherical-head interaural time delays in fractional samples.
 * - [hrirLeft] / [hrirRight]: 32-tap FIR ear impulse responses combining head-shadow ILD,
 *   elevation-dependent pinna notch cues, and front-back concha timbre shaping.
 * - [ildDb]: Broadband interaural level difference (Left - Right in dB).
 */
data class HrtfFilterPair(
  val azimuthDeg: Float,
  val elevationDeg: Float,
  val itdSamplesLeft: Float,
  val itdSamplesRight: Float,
  val itdMicros: Float,
  val ildDb: Float,
  val hrirLeft: FloatArray,
  val hrirRight: FloatArray,
  val intDelayLeft: Int = itdSamplesLeft.toInt(),
  val intDelayRight: Int = itdSamplesRight.toInt(),
  val shiftedHrirLeft: FloatArray = hrirLeft,
  val shiftedHrirRight: FloatArray = hrirRight,
)

/**
 * Physically modeled HRTF database inspired by OpenJOC's embedded SADIE II D1 (KU100) and
 * D2 (KEMAR) dummy-head profiles, plus optional custom SOFA/HRIR overrides.
 *
 * Acoustic cues synthesized:
 * 1. Woodworth Spherical Head ITD: tau = (a / c) * (theta + sin(theta)) * cos(elevation)
 * 2. Frequency-dependent Head Shadow ILD (acoustic diffraction cutoff around ~1.2–1.8 kHz)
 * 3. Pinna & Concha Elevation Notch (6.2–10.8 kHz notch shifts smoothly with elevation & front/rear)
 * 4. Front-Back Hemisphere Shading (subtle high-frequency pinna roll-off for rear sources)
 */
class HrtfDatabase(
  val sampleRateHz: Int = 48000,
  val filterLength: Int = 32,
) {
  companion object {
    const val SPEED_OF_SOUND_M_S = 343.0f
    private const val FFT_SIZE = 64
  }

  private val plotFrequenciesHz = floatArrayOf(
    180f, 250f, 350f, 500f, 700f, 1000f, 1400f, 2000f,
    2800f, 4000f, 5600f, 7200f, 9000f, 11000f, 14000f, 17500f,
  )

  private val idftHalf = FFT_SIZE / 2
  private val hannWindow = FloatArray(filterLength) { n ->
    0.5f * (1f - cos((2.0 * PI * n) / (filterLength - 1).coerceAtLeast(1)).toFloat())
  }
  private val idftCosTable = Array(filterLength) { n ->
    val shift = n - (filterLength - 1) * 0.5f
    FloatArray(idftHalf + 1) { k ->
      cos((2.0 * PI * k * shift) / FFT_SIZE).toFloat()
    }
  }
  private val nyquistCosTable = FloatArray(filterLength) { n ->
    val shift = n - (filterLength - 1) * 0.5f
    cos(PI * shift).toFloat()
  }
  private val idftFreqHz = FloatArray(idftHalf + 1) { k ->
    (k.toFloat() * sampleRateHz) / FFT_SIZE
  }
  private val filterCache = LinkedHashMap<Int, HrtfFilterPair>(256, 0.75f, true)
  private val maxCacheEntries = 512

  fun getPlotFrequencies(): FloatArray = plotFrequenciesHz

  /**
   * Computes a real-time [HrtfFilterPair] for any continuous angle relative to the listener.
   * Azimuth convention: 0° = Front, +90° = Left ear, -90° = Right ear, ±180° = Rear.
   */
  fun evaluate(
    profile: HrtfProfile,
    azimuthDeg: Float,
    elevationDeg: Float,
    customSofa: CustomSofaDataset? = null,
  ): HrtfFilterPair {
    val normAz = normalizeAngle(azimuthDeg)
    val clampedEl = elevationDeg.coerceIn(-60f, 89f)

    // Use real imported CSV HRIR taps directly when available
    if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null && customSofa.hrirLeftByAzimuthDeg.isNotEmpty()) {
      val nearestAz = customSofa.hrirLeftByAzimuthDeg.keys.minByOrNull { abs(normalizeAngle(it - normAz)) } ?: 0
      val rawL = customSofa.hrirLeftByAzimuthDeg[nearestAz]
      val rawR = customSofa.hrirRightByAzimuthDeg[nearestAz]
      if (rawL != null && rawR != null) {
        val radius = customSofa.headRadiusMeters
        val itdSec = computeWoodworthItdSeconds(normAz, clampedEl, radius)
        val itdSamples = abs(itdSec * sampleRateHz)
        return HrtfFilterPair(
          azimuthDeg = normAz,
          elevationDeg = clampedEl,
          itdSamplesLeft = if (itdSec < 0f) itdSamples else 0f,
          itdSamplesRight = if (itdSec > 0f) itdSamples else 0f,
          itdMicros = itdSec * 1_000_000f,
          ildDb = computeBroadbandIld(normAz, clampedEl, customSofa.earShadowDb),
          hrirLeft = rawL.copyOf(filterLength),
          hrirRight = rawR.copyOf(filterLength),
        )
      }
    }

    // O(1) quantized lookup cache (5° az × 10° el) eliminates trig recalculation on moving objects
    if (profile != HrtfProfile.CUSTOM_SOFA || customSofa == null) {
      val qAz = (Math.round(normAz / 5f) * 5).coerceIn(-180, 180)
      val qEl = (Math.round(clampedEl / 10f) * 10).coerceIn(-60, 89)
      val key = (profile.ordinal shl 20) or ((qAz + 180) shl 8) or (qEl + 60)
      synchronized(filterCache) {
        filterCache[key]?.let { return it }
      }
      val computed = computeStandardFilter(profile, qAz.toFloat(), qEl.toFloat(), customSofa)
      synchronized(filterCache) {
        if (filterCache.size >= maxCacheEntries) {
          val iter = filterCache.entries.iterator()
          if (iter.hasNext()) {
            iter.next()
            iter.remove()
          }
        }
        filterCache[key] = computed
      }
      return computed
    }

    return computeStandardFilter(profile, normAz, clampedEl, customSofa)
  }

  private fun computeStandardFilter(
    profile: HrtfProfile,
    normAz: Float,
    clampedEl: Float,
    customSofa: CustomSofaDataset?,
  ): HrtfFilterPair {
    val headRadius =
      if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null) customSofa.headRadiusMeters
      else profile.headRadiusMeters
    val baseNotchHz =
      if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null) customSofa.pinnaNotchCenterHz
      else profile.pinnaNotchCenterHz
    val earShadowDb =
      if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null) customSofa.earShadowDb
      else profile.earShadowDb

    // Positive ITD means left ear receives sound FIRST (+90° left -> right ear delayed)
    val itdSec = computeWoodworthItdSeconds(normAz, clampedEl, headRadius)
    val itdSamples = abs(itdSec * sampleRateHz)
    val itdSamplesL = if (itdSec < 0f) itdSamples else 0f
    val itdSamplesR = if (itdSec > 0f) itdSamples else 0f

    // Incidence cosine toward Left ear (+90°) and Right ear (-90°)
    val azRad = Math.toRadians(normAz.toDouble())
    val elRad = Math.toRadians(clampedEl.toDouble())
    val cosEl = cos(elRad).toFloat()
    val sinLeft = (sin(azRad) * cosEl).toFloat().coerceIn(-1f, 1f) // +1 at Left ear, -1 at Right ear
    val cosFront = (cos(azRad) * cosEl).toFloat().coerceIn(-1f, 1f) // +1 front, -1 rear

    val hrirL = synthesizeEarHrir(sinLeft, cosFront, clampedEl, baseNotchHz, profile.pinnaQFactor, earShadowDb)
    val hrirR = synthesizeEarHrir(-sinLeft, cosFront, clampedEl, baseNotchHz, profile.pinnaQFactor, earShadowDb)

    // Pre-apply fractional ITD linear interpolation directly into the FIR taps so the audio loop
    // runs purely integer-indexed multiply-adds (eliminating floor() inside the inner loop!).
    val intDelayL = itdSamplesL.toInt()
    val fracL = itdSamplesL - intDelayL
    val intDelayR = itdSamplesR.toInt()
    val fracR = itdSamplesR - intDelayR
    val shiftedL = buildFractionalShiftedTaps(hrirL, fracL)
    val shiftedR = buildFractionalShiftedTaps(hrirR, fracR)

    val ildDb = computeBroadbandIld(normAz, clampedEl, earShadowDb)
    return HrtfFilterPair(
      azimuthDeg = normAz,
      elevationDeg = clampedEl,
      itdSamplesLeft = itdSamplesL,
      itdSamplesRight = itdSamplesR,
      itdMicros = itdSec * 1_000_000f,
      ildDb = ildDb,
      hrirLeft = hrirL,
      hrirRight = hrirR,
      intDelayLeft = intDelayL,
      intDelayRight = intDelayR,
      shiftedHrirLeft = shiftedL,
      shiftedHrirRight = shiftedR,
    )
  }

  private fun buildFractionalShiftedTaps(hrir: FloatArray, frac: Float): FloatArray {
    if (frac <= 0.001f) return hrir
    val out = FloatArray(hrir.size + 1)
    val w0 = 1f - frac
    for (k in hrir.indices) {
      val h = hrir[k]
      out[k] += h * w0
      out[k + 1] += h * frac
    }
    return out
  }

  /** Computes magnitude response in dB at [plotFrequenciesHz] for live HRTF graph display. */
  fun evaluateMagnitudeCurveDb(
    profile: HrtfProfile,
    azimuthDeg: Float,
    elevationDeg: Float,
    customSofa: CustomSofaDataset? = null,
  ): Pair<FloatArray, FloatArray> {
    val normAz = normalizeAngle(azimuthDeg)
    val clampedEl = elevationDeg.coerceIn(-60f, 89f)
    val baseNotchHz =
      if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null) customSofa.pinnaNotchCenterHz
      else profile.pinnaNotchCenterHz
    val earShadowDb =
      if (profile == HrtfProfile.CUSTOM_SOFA && customSofa != null) customSofa.earShadowDb
      else profile.earShadowDb

    val azRad = Math.toRadians(normAz.toDouble())
    val elRad = Math.toRadians(clampedEl.toDouble())
    val cosEl = cos(elRad).toFloat()
    val sinLeft = (sin(azRad) * cosEl).toFloat().coerceIn(-1f, 1f)
    val cosFront = (cos(azRad) * cosEl).toFloat().coerceIn(-1f, 1f)

    val curveL = FloatArray(plotFrequenciesHz.size)
    val curveR = FloatArray(plotFrequenciesHz.size)
    for (i in plotFrequenciesHz.indices) {
      val f = plotFrequenciesHz[i]
      curveL[i] = earGainDb(f, sinLeft, cosFront, clampedEl, baseNotchHz, profile.pinnaQFactor, earShadowDb)
      curveR[i] = earGainDb(f, -sinLeft, cosFront, clampedEl, baseNotchHz, profile.pinnaQFactor, earShadowDb)
    }
    return curveL to curveR
  }

  /**
   * Woodworth formula for interaural time delay (in seconds):
   * positive = left ear leads (source on left), negative = right ear leads (source on right).
   */
  fun computeWoodworthItdSeconds(azimuthDeg: Float, elevationDeg: Float, headRadiusMeters: Float): Float {
    val normAz = normalizeAngle(azimuthDeg)
    val absAzDeg = abs(normAz)
    val foldedDeg = if (absAzDeg > 90f) 180f - absAzDeg else absAzDeg
    val thetaRad = Math.toRadians(foldedDeg.toDouble())
    val elRad = Math.toRadians(elevationDeg.toDouble())
    val rawDelaySec = (headRadiusMeters / SPEED_OF_SOUND_M_S) * (thetaRad + sin(thetaRad)) * cos(elRad)
    return (if (normAz >= 0f) rawDelaySec else -rawDelaySec).toFloat()
  }

  private fun computeBroadbandIld(azimuthDeg: Float, elevationDeg: Float, maxShadowDb: Float): Float {
    val azRad = Math.toRadians(azimuthDeg.toDouble())
    val elRad = Math.toRadians(elevationDeg.toDouble())
    return (sin(azRad) * cos(elRad)).toFloat() * (maxShadowDb * 0.72f)
  }

  /**
   * Physical magnitude spectrum model of a single ear (in dB) at frequency [freqHz].
   * [earSide] = +1 when source faces directly toward this ear (ipsilateral), -1 when contralateral.
   */
  private fun earGainDb(
    freqHz: Float,
    earSide: Float,
    cosFront: Float,
    elevationDeg: Float,
    baseNotchHz: Float,
    pinnaQ: Float,
    earShadowDb: Float,
  ): Float {
    // 1. Acoustic head shadow shelf above ~900 Hz (stronger attenuation on contralateral side)
    val shadowNorm = (freqHz / 1600f).let { it * it / (1f + it * it) } // 0 at LF -> 1 at HF
    val headShadow =
      if (earSide >= 0f) earSide * 2.2f * shadowNorm
      else earSide * earShadowDb * shadowNorm

    // 2. Front-back pinna shading (rear sounds lose subtle brightness around 3–10 kHz)
    val rearAmt = ((1f - cosFront) * 0.5f).coerceIn(0f, 1f)
    val rearShelfNorm = (freqHz / 2800f).let { it * it / (1f + it * it) }
    val rearCut = -rearAmt * 4.5f * rearShelfNorm

    // 3. Elevation-dependent pinna notch (shifts upward with elevation: ~6.2 kHz low -> ~10.8 kHz high)
    val elNorm = ((elevationDeg + 30f) / 120f).coerceIn(0f, 1f)
    val notchCenter = baseNotchHz * (0.78f + elNorm * 0.56f)
    val octaveDist = abs(ln((freqHz / notchCenter).coerceAtLeast(0.05f)))
    val notchDepth = 6.5f + (1f - elNorm) * 4.0f
    val pinnaNotch = -notchDepth * exp(-(octaveDist * pinnaQ).pow(2))

    // 4. Concha resonance lift around 3.2 kHz (increases slightly for overhead cues)
    val conchaDist = abs(ln((freqHz / 3200f).coerceAtLeast(0.05f)))
    val conchaBoost = (1.8f + elNorm * 2.6f) * exp(-(conchaDist * 2.4f).pow(2))

    // 5. Outer ear roll-off above 15 kHz for smooth natural timbre
    val airRoll = if (freqHz > 14000f) -((freqHz - 14000f) / 3500f) * 3.0f else 0f

    return (headShadow + rearCut + pinnaNotch + conchaBoost + airRoll).coerceIn(-22f, 9f)
  }

  /**
   * Builds a smooth windowed linear-phase FIR HRIR from the analytical ear magnitude curve.
   * Uses a compact cosine-sum IDFT over 64 points windowed to [filterLength] taps so it is
   * rock-solid, zero-instability, and ultra-fast on Android CPU.
   */
  private fun synthesizeEarHrir(
    earSide: Float,
    cosFront: Float,
    elevationDeg: Float,
    baseNotchHz: Float,
    pinnaQ: Float,
    earShadowDb: Float,
  ): FloatArray {
    val half = idftHalf
    val mag = FloatArray(half + 1)
    for (k in 0..half) {
      val db =
        if (k == 0) 0f
        else earGainDb(idftFreqHz[k], earSide, cosFront, elevationDeg, baseNotchHz, pinnaQ, earShadowDb)
      mag[k] = 10.0.pow((db / 20.0)).toFloat()
    }

    val h = FloatArray(filterLength)
    var energy = 0f
    val invFft = 1f / FFT_SIZE
    for (n in 0 until filterLength) {
      val cosRow = idftCosTable[n]
      var acc = mag[0]
      for (k in 1 until half) {
        acc += 2f * mag[k] * cosRow[k]
      }
      acc += mag[half] * nyquistCosTable[n]
      val sample = acc * invFft * hannWindow[n]
      h[n] = sample
      energy += sample * sample
    }

    // Gentle energy normalization keeping relative ILD intact
    val maxExpected = sqrt(energy.coerceAtLeast(1e-6f))
    val targetNorm = 1.0f.coerceAtMost(1.35f / maxExpected)
    if (targetNorm < 1f) {
      for (n in 0 until filterLength) h[n] *= targetNorm
    }
    return h
  }

  private fun normalizeAngle(angleDeg: Float): Float {
    var a = angleDeg % 360f
    if (a > 180f) a -= 360f
    if (a < -180f) a += 360f
    return a
  }
}
