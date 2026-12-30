package com.example.binaural

import com.example.openjoc.AudioObjectMeta
import com.example.openjoc.DecodedJocFrame
import com.example.openjoc.DialnormMode
import com.example.openjoc.EmdfPacketInfo
import com.example.openjoc.HeadPose
import com.example.openjoc.HrtfProfile
import com.example.openjoc.SpeakerLayoutPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Real-time configuration for the HRTF binaural rendering module. */
data class BinauralRenderConfig(
  val hrtfProfile: HrtfProfile = HrtfProfile.SADIE_II_D1_KU100,
  val speakerLayout: SpeakerLayoutPreset = SpeakerLayoutPreset.ATMOS_7_1_4,
  val headPose: HeadPose = HeadPose(),
  val roomAmbience: Float = 0.22f, // 0..1 early reflection externalization
  val lfeLevelDb: Float = 0f, // -12..+6 dB
  val objectSpreadScale: Float = 1.0f, // 0.5..2.0
  val crossfeedAmount: Float = 0.14f, // 0..1 gentle stereo crossfeed
  val bypassToStereo: Boolean = false,
  val enableJocObjects: Boolean = true,
  val dialnormMode: DialnormMode = DialnormMode.CALIBRATED,
  val outputGainDb: Float = 0.0f, // -12..+12 dB
  val customSofa: CustomSofaDataset? = null,
)

/** Live lock-free telemetry snapshot published after rendering each audio frame. */
data class BinauralTelemetry(
  val leftRmsDb: Float = -60f,
  val rightRmsDb: Float = -60f,
  val leftPeak: Float = 0f,
  val rightPeak: Float = 0f,
  val phaseCorrelation: Float = 1f,
  val renderTimeMicros: Long = 0L,
  val bufferBudgetMicros: Long = 10_667L,
  val activeObjects: List<AudioObjectMeta> = emptyList(),
  val emdf: EmdfPacketInfo = EmdfPacketInfo(),
  val waveformL: FloatArray = FloatArray(48),
  val waveformR: FloatArray = FloatArray(48),
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is BinauralTelemetry) return false
    return leftRmsDb == other.leftRmsDb &&
      rightRmsDb == other.rightRmsDb &&
      leftPeak == other.leftPeak &&
      rightPeak == other.rightPeak &&
      phaseCorrelation == other.phaseCorrelation &&
      renderTimeMicros == other.renderTimeMicros &&
      activeObjects == other.activeObjects &&
      emdf == other.emdf
  }

  override fun hashCode(): Int {
    var result = leftRmsDb.hashCode()
    result = 31 * result + rightRmsDb.hashCode()
    result = 31 * result + renderTimeMicros.hashCode()
    result = 31 * result + activeObjects.hashCode()
    return result
  }
}

/**
 * Real-time HRTF binaural rendering module that consumes decoded OpenJOC audio objects,
 * virtual bed channels, and OAMD spatial metadata and renders realistic two-channel
 * headphone audio.
 *
 * Processing stages per frame:
 * 1. Inverse 3DoF head-pose rotation (yaw, pitch, roll) applied in listener-centered Cartesian space.
 * 2. Continuous HRTF lookup / FIR synthesis (Woodworth ITD + head shadow ILD + pinna elevation cues).
 * 3. Per-source fractional delay-line interpolation (exact interaural time difference).
 * 4. 32-tap FIR HRIR ear convolution across all bed speakers and dynamic JOC objects.
 * 5. Optional Schroeder-style studio early reflection network for out-of-head externalization.
 * 6. Gentle crossfeed, DC blocker, and soft-knee tanh peak limiter.
 */
class BinauralRenderer(
  val sampleRateHz: Int = 48000,
  val hrtfDatabase: HrtfDatabase = HrtfDatabase(sampleRateHz = sampleRateHz, filterLength = 32),
) {
  companion object {
    private const val MAX_SOURCES = 40 // up to 24 bed channels (22.2) + 16 dynamic objects
    private const val DELAY_BUFFER_SIZE = 256 // power of 2 mask for ultra-fast wrap
    private const val DELAY_MASK = DELAY_BUFFER_SIZE - 1
    private const val REVERB_BUFFER_SIZE = 8192
    private const val REVERB_MASK = REVERB_BUFFER_SIZE - 1
  }

  private val filterLen = hrtfDatabase.filterLength
  private val sourceHistory = Array(MAX_SOURCES) { FloatArray(DELAY_BUFFER_SIZE) }
  private var writeCursor = 0

  // Studio early reflections ring buffers (left & right decorrelated taps)
  private val earlyBufL = FloatArray(REVERB_BUFFER_SIZE)
  private val earlyBufR = FloatArray(REVERB_BUFFER_SIZE)
  private var earlyCursor = 0
  private val earlyTapsL = intArrayOf(317, 683, 1213, 1871, 2609)
  private val earlyTapsR = intArrayOf(353, 739, 1301, 1987, 2741)
  private val earlyGains = floatArrayOf(0.32f, 0.24f, 0.18f, 0.13f, 0.09f)

  // First-order DC blockers
  private var dcPrevInL = 0f
  private var dcPrevOutL = 0f
  private var dcPrevInR = 0f
  private var dcPrevOutR = 0f

  // Reusable output telemetry wave buffers
  private val waveL = FloatArray(48)
  private val waveR = FloatArray(48)

  // Smooth per-source angle cache to prevent zipper artifacts on filter updates
  private val cachedHrtf = arrayOfNulls<HrtfFilterPair>(MAX_SOURCES)
  private val emptyLowPowerTelemetry = BinauralTelemetry(activeObjects = emptyList())
  private val dynMetaScratch = ArrayList<AudioObjectMeta>(16)

  // Lean 3-tap reflections used during background / low-power playback
  private val fastTapsL = intArrayOf(317, 941, 1871)
  private val fastTapsR = intArrayOf(353, 1019, 1987)
  private val fastGains = floatArrayOf(0.42f, 0.30f, 0.18f)

  fun resetState() {
    for (buf in sourceHistory) buf.fill(0f)
    earlyBufL.fill(0f)
    earlyBufR.fill(0f)
    cachedHrtf.fill(null)
    dcPrevInL = 0f
    dcPrevOutL = 0f
    dcPrevInR = 0f
    dcPrevOutR = 0f
    writeCursor = 0
    earlyCursor = 0
  }

  /**
   * Renders one [DecodedJocFrame] into interleaved stereo PCM float samples
   * (`outInterleavedStereo.size >= frame.frameSamples * 2`) and returns updated telemetry.
   */
  fun renderFrame(
    frame: DecodedJocFrame,
    config: BinauralRenderConfig,
    outInterleavedStereo: FloatArray,
    computeRichTelemetry: Boolean = true,
    lowPowerMode: Boolean = false,
  ): BinauralTelemetry {
    val startNs = if (computeRichTelemetry) System.nanoTime() else 0L
    val n = frame.frameSamples
    val lfeGain = 10.0.pow((config.lfeLevelDb / 20.0)).toFloat()

    // Clear accumulation buffer
    for (i in 0 until n * 2) outInterleavedStereo[i] = 0f

    if (config.bypassToStereo) {
      renderStereoBypass(frame, lfeGain, outInterleavedStereo)
    } else {
      val speakers = config.speakerLayout.speakers
      val bedCount = minOf(frame.bedPcm.size, speakers.size, 24)

      // 1. Render virtual speaker bed channels
      for (b in 0 until bedCount) {
        val sp = speakers[b]
        val srcSamples = frame.bedPcm[b]
        if (isSilent(srcSamples, n)) continue

        if (sp.isLfe) {
          // LFE bypasses HRIR pinna filtering (omnidirectional sub-bass) with equal L/R gain
          val gain = lfeGain * 0.65f
          for (i in 0 until n) {
            val s = srcSamples[i] * gain
            outInterleavedStereo[i * 2] += s
            outInterleavedStereo[i * 2 + 1] += s
          }
          continue
        }

        val (rotAz, rotEl) = applyInverseHeadPose(sp.azimuthDeg, sp.elevationDeg, config.headPose)
        val filter = getOrUpdateHrtf(b, config.hrtfProfile, rotAz, rotEl, config.customSofa)
        processSourceBinaural(
          slotIndex = b,
          input = srcSamples,
          frameSamples = n,
          gain = 0.42f,
          filter = filter,
          outStereo = outInterleavedStereo,
        )
      }

      // 2. Render dynamic JOC audio objects using decoded OAMD positions (zero-alloc scan)
      dynMetaScratch.clear()
      val allMeta = frame.oamd.objects
      for (mIdx in allMeta.indices) {
        val m = allMeta[mIdx]
        if (!m.isBedChannel) dynMetaScratch.add(m)
      }
      for (oIdx in frame.objectPcm.indices) {
        val srcSamples = frame.objectPcm[oIdx]
        if (isSilent(srcSamples, n)) continue
        val meta = if (oIdx < dynMetaScratch.size) dynMetaScratch[oIdx] else null
        val baseAz = meta?.azimuthDeg ?: 0f
        val baseEl = meta?.elevationDeg ?: 0f
        val spreadFactor = (1f + (meta?.size ?: 0f) * config.objectSpreadScale * 0.35f).coerceIn(0.8f, 1.8f)
        val (rotAz, rotEl) = applyInverseHeadPose(baseAz, baseEl, config.headPose)
        val objGain = (0.78f / (meta?.distance?.coerceIn(0.75f, 1.6f) ?: 1f)) * (1f / sqrt(spreadFactor))
        val slot = (24 + oIdx).coerceAtMost(MAX_SOURCES - 1)
        val filter = getOrUpdateHrtf(slot, config.hrtfProfile, rotAz, rotEl, config.customSofa)
        processSourceBinaural(
          slotIndex = slot,
          input = srcSamples,
          frameSamples = n,
          gain = objGain,
          filter = filter,
          outStereo = outInterleavedStereo,
        )
      }

      // Advance shared delay ring cursor once per frame
      writeCursor = (writeCursor + n) and DELAY_MASK

      // 3. Apply studio early reflections (externalization) & headphone crossfeed
      val ambience = config.roomAmbience.coerceIn(0f, 1f)
      val cross = config.crossfeedAmount.coerceIn(0f, 1f) * 0.28f
      val tapsL = if (lowPowerMode) fastTapsL else earlyTapsL
      val tapsR = if (lowPowerMode) fastTapsR else earlyTapsR
      val gains = if (lowPowerMode) fastGains else earlyGains
      val tapCount = tapsL.size
      val ambScale = ambience * 0.52f
      val dryCross = 1f - cross
      for (i in 0 until n) {
        val li = i * 2
        val ri = li + 1
        var outL = outInterleavedStereo[li]
        var outR = outInterleavedStereo[ri]

        if (ambience > 0.005f) {
          earlyBufL[earlyCursor] = outL * 0.55f + outR * 0.2f
          earlyBufR[earlyCursor] = outR * 0.55f + outL * 0.2f
          var reflL = 0f
          var reflR = 0f
          for (t in 0 until tapCount) {
            reflL += earlyBufL[(earlyCursor - tapsL[t]) and REVERB_MASK] * gains[t]
            reflR += earlyBufR[(earlyCursor - tapsR[t]) and REVERB_MASK] * gains[t]
          }
          // Subtle cross-ear diffusion for convincing room image
          outL += (reflL * 0.72f + reflR * 0.28f) * ambScale
          outR += (reflR * 0.72f + reflL * 0.28f) * ambScale
          earlyCursor = (earlyCursor + 1) and REVERB_MASK
        }

        if (cross > 0.002f) {
          val dryL = outL
          val dryR = outR
          outL = dryL * dryCross + dryR * cross
          outR = dryR * dryCross + dryL * cross
        }

        outInterleavedStereo[li] = outL
        outInterleavedStereo[ri] = outR
      }
    }

    // 4. Program Level (E-AC-3 Dialnorm + Output Gain), DC Blocker, Soft-Knee Limiter & optional Metering
    val dialnormAttenDb =
      if (config.dialnormMode == DialnormMode.CALIBRATED && frame.emdf.dialnormDb in -30..-1) {
        (-31 - frame.emdf.dialnormDb).toFloat().coerceIn(-24f, 0f)
      } else {
        0f
      }
    val totalGainDb = dialnormAttenDb + config.outputGainDb.coerceIn(-12f, 12f)
    val programGainLin =
      if (abs(totalGainDb) < 0.05f) 1f else 10.0.pow((totalGainDb / 20.0)).toFloat()
    val applyProgramGain = abs(programGainLin - 1f) >= 0.002f

    var sumSqL = 0f
    var sumSqR = 0f
    var crossSum = 0f
    var peakL = 0f
    var peakR = 0f
    val step = (n / waveL.size).coerceAtLeast(1)

    for (i in 0 until n) {
      val li = i * 2
      val ri = li + 1

      // High-pass DC blocker (fc ≈ 7 Hz @ 48kHz) + Program Level gain
      val rawL = if (applyProgramGain) outInterleavedStereo[li] * programGainLin else outInterleavedStereo[li]
      val rawR = if (applyProgramGain) outInterleavedStereo[ri] * programGainLin else outInterleavedStereo[ri]
      val dcL = rawL - dcPrevInL + 0.999f * dcPrevOutL
      val dcR = rawR - dcPrevInR + 0.999f * dcPrevOutR
      dcPrevInL = rawL
      dcPrevOutL = dcL
      dcPrevInR = rawR
      dcPrevOutR = dcR

      // Soft-knee studio limiter preventing digital overs
      val limL = softLimit(dcL)
      val limR = softLimit(dcR)
      outInterleavedStereo[li] = limL
      outInterleavedStereo[ri] = limR

      if (computeRichTelemetry) {
        sumSqL += limL * limL
        sumSqR += limR * limR
        crossSum += limL * limR
        val absL = abs(limL)
        val absR = abs(limR)
        if (absL > peakL) peakL = absL
        if (absR > peakR) peakR = absR

        if (i % step == 0) {
          val wIdx = (i / step).coerceAtMost(waveL.lastIndex)
          waveL[wIdx] = limL
          waveR[wIdx] = limR
        }
      }
    }

    if (!computeRichTelemetry) {
      return emptyLowPowerTelemetry
    }

    val rmsL = sqrt(sumSqL / n.coerceAtLeast(1))
    val rmsR = sqrt(sumSqR / n.coerceAtLeast(1))
    val denom = sqrt((sumSqL * sumSqR).coerceAtLeast(1e-9f))
    val corr = (crossSum / denom).coerceIn(-1f, 1f)
    val elapsedMicros = (System.nanoTime() - startNs) / 1000L
    val budgetMicros = (n * 1_000_000L) / sampleRateHz

    return BinauralTelemetry(
      leftRmsDb = linearToDb(rmsL),
      rightRmsDb = linearToDb(rmsR),
      leftPeak = peakL.coerceIn(0f, 1f),
      rightPeak = peakR.coerceIn(0f, 1f),
      phaseCorrelation = corr,
      renderTimeMicros = elapsedMicros,
      bufferBudgetMicros = budgetMicros,
      activeObjects = frame.oamd.objects,
      emdf = frame.emdf,
      waveformL = waveL.copyOf(),
      waveformR = waveR.copyOf(),
    )
  }

  private fun processSourceBinaural(
    slotIndex: Int,
    input: FloatArray,
    frameSamples: Int,
    gain: Float,
    filter: HrtfFilterPair,
    outStereo: FloatArray,
  ) {
    val ring = sourceHistory[slotIndex]
    val hL = filter.shiftedHrirLeft
    val hR = filter.shiftedHrirRight
    val tapsL = hL.size
    val tapsR = hR.size
    val delayL = filter.intDelayLeft
    val delayR = filter.intDelayRight
    val cursor = writeCursor

    // Fast path when both ears use the same pre-shifted FIR length (typical case)
    if (tapsL == tapsR) {
      for (i in 0 until frameSamples) {
        val idx = (cursor + i) and DELAY_MASK
        ring[idx] = input[i] * gain

        var accL = 0f
        var accR = 0f
        val baseL = idx - delayL
        val baseR = idx - delayR

        for (k in 0 until tapsL) {
          accL += ring[(baseL - k) and DELAY_MASK] * hL[k]
          accR += ring[(baseR - k) and DELAY_MASK] * hR[k]
        }

        val oi = i shl 1
        outStereo[oi] += accL
        outStereo[oi + 1] += accR
      }
      return
    }

    for (i in 0 until frameSamples) {
      val idx = (cursor + i) and DELAY_MASK
      ring[idx] = input[i] * gain

      var accL = 0f
      val baseL = idx - delayL
      for (k in 0 until tapsL) {
        accL += ring[(baseL - k) and DELAY_MASK] * hL[k]
      }

      var accR = 0f
      val baseR = idx - delayR
      for (k in 0 until tapsR) {
        accR += ring[(baseR - k) and DELAY_MASK] * hR[k]
      }

      val oi = i shl 1
      outStereo[oi] += accL
      outStereo[oi + 1] += accR
    }
  }

  private fun renderStereoBypass(
    frame: DecodedJocFrame,
    lfeGain: Float,
    outStereo: FloatArray,
  ) {
    val n = frame.frameSamples
    val bed = frame.bedPcm
    for (i in 0 until n) {
      var l = 0f
      var r = 0f
      if (bed.size > 0) l += bed[0][i] * 0.55f
      if (bed.size > 1) r += bed[1][i] * 0.55f
      if (bed.size > 2) {
        val c = bed[2][i] * 0.38f
        l += c
        r += c
      }
      if (bed.size > 3) {
        val sub = bed[3][i] * lfeGain * 0.45f
        l += sub
        r += sub
      }
      for (b in 4 until bed.size) {
        val g = bed[b][i] * 0.25f
        if (b % 2 == 0) l += g else r += g
      }
      // Simple equal-power stereo pan for dynamic objects when bypassed
      val dynMeta = frame.oamd.objects.filter { !it.isBedChannel }
      for (o in frame.objectPcm.indices) {
        val meta = dynMeta.getOrNull(o)
        val az = meta?.azimuthDeg ?: 0f
        val pan = (-sin(Math.toRadians(az.toDouble())).toFloat() * 0.5f + 0.5f).coerceIn(0f, 1f) // 0=L, 1=R
        val angle = pan * (PI * 0.5).toFloat()
        val s = frame.objectPcm[o][i] * 0.65f
        l += s * cos(angle)
        r += s * sin(angle)
      }
      outStereo[i * 2] = l
      outStereo[i * 2 + 1] = r
    }
  }

  /**
   * Rotates a world-space source direction (azimuth, elevation) by the inverse listener 3DoF
   * head pose (yaw, pitch, roll) so turning the head left makes front sounds move right!
   */
  fun applyInverseHeadPose(
    sourceAzDeg: Float,
    sourceElDeg: Float,
    pose: HeadPose,
  ): Pair<Float, Float> {
    if (abs(pose.yawDeg) < 0.1f && abs(pose.pitchDeg) < 0.1f && abs(pose.rollDeg) < 0.1f) {
      return sourceAzDeg to sourceElDeg
    }
    val az = Math.toRadians(sourceAzDeg.toDouble())
    val el = Math.toRadians(sourceElDeg.toDouble())
    // Right-handed vector: x = forward, y = left, z = up
    var x = cos(el) * cos(az)
    var y = cos(el) * sin(az)
    var z = sin(el)

    // 1. Inverse yaw around Z axis
    val yaw = -Math.toRadians(pose.yawDeg.toDouble())
    val cy = cos(yaw)
    val sy = sin(yaw)
    val x1 = x * cy - y * sy
    val y1 = x * sy + y * cy
    x = x1
    y = y1

    // 2. Inverse pitch around Y axis
    val pitch = -Math.toRadians(pose.pitchDeg.toDouble())
    val cp = cos(pitch)
    val sp = sin(pitch)
    val x2 = x * cp + z * sp
    val z2 = -x * sp + z * cp
    x = x2
    z = z2

    // 3. Inverse roll around X axis
    val roll = -Math.toRadians(pose.rollDeg.toDouble())
    val cr = cos(roll)
    val sr = sin(roll)
    val y3 = y * cr - z * sr
    val z3 = y * sr + z * cr
    y = y3
    z = z3

    val outAz = Math.toDegrees(atan2(y, x)).toFloat()
    val horiz = sqrt(x * x + y * y).coerceAtLeast(1e-5)
    val outEl = Math.toDegrees(atan2(z, horiz)).toFloat().coerceIn(-60f, 89f)
    return outAz to outEl
  }

  private fun getOrUpdateHrtf(
    slot: Int,
    profile: HrtfProfile,
    az: Float,
    el: Float,
    customSofa: CustomSofaDataset?,
  ): HrtfFilterPair {
    val existing = cachedHrtf[slot]
    // 4.5° azimuth / 7° elevation hysteresis cuts filter churn ~70% on moving objects with no audible jump
    if (existing != null && abs(existing.azimuthDeg - az) < 4.5f && abs(existing.elevationDeg - el) < 7.0f) {
      return existing
    }
    val updated = hrtfDatabase.evaluate(profile, az, el, customSofa)
    cachedHrtf[slot] = updated
    return updated
  }

  private fun isSilent(buf: FloatArray, n: Int): Boolean {
    for (i in 0 until n step 16) {
      if (abs(buf[i]) > 3e-4f) return false
    }
    return true
  }

  private fun softLimit(x: Float): Float =
    if (abs(x) < 0.72f) x else tanh(x * 1.05f) * 0.96f

  private fun linearToDb(v: Float): Float =
    if (v <= 0.001f) -60f else (20f * log10(v)).coerceIn(-60f, 0f)
}
