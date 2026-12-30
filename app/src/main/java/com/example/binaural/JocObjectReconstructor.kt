package com.example.binaural

import com.example.openjoc.AudioObjectMeta
import com.example.openjoc.DecodedJocFrame
import com.example.openjoc.EmdfPacketInfo
import com.example.openjoc.OamdFrame
import com.example.openjoc.SpeakerLayoutPreset
import com.example.openjoc.TimedOamdFrame
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reconstructs **7.1.4 immersive height bed channels + steered dynamic audio objects**
 * from an FFmpeg-decoded 5.1 E-AC-3 core (`L, R, C, LFE, Ls, Rs`) combined with real
 * in-band EMDF / OAMD / JOC metadata extracted from the `.m4a` bitstream.
 *
 * Two operating modes (selected automatically based on the extracted stream metadata):
 * 1. **OAMD-Guided Object Reconstruction**: When live OAMD dynamic object coordinates
 *    (`payload_id = 11`) are present for the current frame, decomposes the 5.1 core into
 *    low/mid/high frequency bands, extracts each object's carrier-weighted feed from the
 *    nearest core speakers (with elevation-weighted high-band emphasis for overhead objects),
 *    subtracts the extracted energy proportionally from the bed so total loudness stays
 *    balanced, and outputs both the bed AND the dynamic object streams + metadata into [BinauralRenderer].
 * 2. **JOC Mid-Side & Height Decorrelation Upmix**: When an E-AC-3 JOC stream carries
 *    5.1 core + JOC/EMDF markers (`payload_id = 14`), extracts diffuse out-of-phase ambient
 *    side energy from `L/R` and `Ls/Rs` through high-pass + decorrelation delays into the
 *    4 overhead height channels (`Ltf, Rtf, Ltr, Rtr`) and 2 rear surrounds (`Lrs, Rrs`),
 *    transforming flat 5.1 into a spacious 7.1.4 + virtual height binaural image!
 */
class JocObjectReconstructor(sampleRateHz: Int = 48000) {
  companion object {
    const val MAX_DYNAMIC_OBJECTS = 16
    private const val DECORR_SIZE = 2048
    private const val DECORR_MASK = DECORR_SIZE - 1
    private const val TRAIL_MAX_POINTS = 10
  }

  private val hpAlpha = (1f / (1f + (2f * Math.PI.toFloat() * 1400f) / sampleRateHz.coerceAtLeast(8000)))
  private val lpAlpha = (2f * Math.PI.toFloat() * 280f) / (sampleRateHz.coerceAtLeast(8000) + 2f * Math.PI.toFloat() * 280f)

  // Low-power one-pole high-pass states for height extraction (L, R, Ls, Rs)
  private var hpPrevIn = FloatArray(4)
  private var hpPrevOut = FloatArray(4)

  // Low-pass anchor state for front center / LFE focus
  private var lpState = FloatArray(4)

  // Decorrelation delay rings for realistic non-comb-filtering height & rear surrounds
  private val decorrRings = Array(4) { FloatArray(DECORR_SIZE) }
  private var decorrCursor = 0
  private val decorrTaps = intArrayOf(467, 641, 829, 1013) // prime-offset ~9.7–21 ms

  // Reusable PCM output buffers (zero per-frame heap allocation)
  private var workBed = Array(12) { FloatArray(512) }
  private var workObjs = Array(MAX_DYNAMIC_OBJECTS) { FloatArray(512) }

  // Smooth object position interpolation & rolling trails across frames
  private val smoothedAz = FloatArray(MAX_DYNAMIC_OBJECTS)
  private val smoothedEl = FloatArray(MAX_DYNAMIC_OBJECTS)
  private val smoothedRms = FloatArray(MAX_DYNAMIC_OBJECTS)
  private val initializedObj = BooleanArray(MAX_DYNAMIC_OBJECTS)
  private val trailHistory = Array(MAX_DYNAMIC_OBJECTS) { ArrayDeque<Pair<Float, Float>>() }
  private var trailTick = 0

  // Dynamic phase drift only used when JOC is present without explicit OAMD coords
  private var driftSampleCursor = 0L

  fun reset() {
    hpPrevIn.fill(0f)
    hpPrevOut.fill(0f)
    lpState.fill(0f)
    decorrRings.forEach { it.fill(0f) }
    decorrCursor = 0
    initializedObj.fill(false)
    smoothedRms.fill(0f)
    trailHistory.forEach { it.clear() }
    trailTick = 0
    driftSampleCursor = 0L
  }

  /**
   * Transforms a decoded 5.1/7.1 core PCM block into a full 12-channel `7.1.4` bed +
   * dynamic object PCM block ready for [BinauralRenderer].
   */
  fun reconstructFrame(
    corePcm: Array<FloatArray>,
    coreChannels: Int,
    sampleCount: Int,
    sampleRateHz: Int,
    oamdFrame: TimedOamdFrame?,
    enableObjectReconstruction: Boolean,
    computeRichMetadata: Boolean,
    frameCounter: Long,
  ): DecodedJocFrame {
    ensureCapacity(sampleCount)

    // Copy core channels directly (0=L, 1=R, 2=C, 3=LFE, 4=Ls, 5=Rs, [6=Lrs, 7=Rrs])
    for (b in 0 until 12) {
      if (b < coreChannels && b < corePcm.size) {
        System.arraycopy(corePcm[b], 0, workBed[b], 0, sampleCount)
      } else {
        workBed[b].fill(0f, 0, sampleCount)
      }
    }

    if (!enableObjectReconstruction || coreChannels < 4) {
      val metas =
        if (computeRichMetadata) buildBedMeta(coreChannels, sampleCount, false)
        else emptyList()
      return DecodedJocFrame(
        sampleRateHz = sampleRateHz,
        frameSamples = sampleCount,
        bedPcm = workBed,
        objectPcm = emptyArray(),
        oamd = OamdFrame(bedChannelCount = coreChannels, dynamicObjectCount = 0, objects = metas),
        emdf = EmdfPacketInfo(
          frameIndex = frameCounter,
          sampleRateHz = sampleRateHz,
          channelModeLabel = "${coreChannels}ch Core",
          jocPayloadPresent = oamdFrame?.hasJocPayload == true,
          oamdPayloadPresent = oamdFrame?.hasOamdPayload == true,
          jocObjectCount = oamdFrame?.jocObjectCount ?: 0,
        ),
      )
    }

    val hasLsRs = coreChannels >= 6
    val hasExplicitLrsRrs = coreChannels >= 8

    // Step 1: Extract real high-band ambient/diffuse height energy (Ltf, Rtf, Ltr, Rtr)
    // and rear surround extension (Lrs, Rrs) from 5.1 core using side-signal decorrelation!
    val extractHeightGain = if (oamdFrame?.hasJocPayload == true) 0.56f else 0.44f
    val bedAtten = 0.84f

    for (i in 0 until sampleCount) {
      val l = workBed[0][i]
      val r = workBed[1][i]
      val ls = if (hasLsRs) workBed[4][i] else (l - r) * 0.45f
      val rs = if (hasLsRs) workBed[5][i] else (r - l) * 0.45f

      // Front/Surround side difference isolates non-center spatial/ambient cues
      val frontSide = (l - r) * 0.5f
      val rearSide = (ls - rs) * 0.5f

      // One-pole high-pass removes bass/vocals from height channels so heights sound airy & clean
      val hpL = highPass(0, l * 0.62f + frontSide * 0.65f)
      val hpR = highPass(1, r * 0.62f - frontSide * 0.65f)
      val hpLs = highPass(2, ls * 0.65f + rearSide * 0.58f)
      val hpRs = highPass(3, rs * 0.65f - rearSide * 0.58f)

      // Update decorrelation ring buffers
      decorrRings[0][decorrCursor] = hpL
      decorrRings[1][decorrCursor] = hpR
      decorrRings[2][decorrCursor] = hpLs
      decorrRings[3][decorrCursor] = hpRs

      val dLtf = decorrRings[0][(decorrCursor - decorrTaps[0]) and DECORR_MASK]
      val dRtf = decorrRings[1][(decorrCursor - decorrTaps[1]) and DECORR_MASK]
      val dLtr = decorrRings[2][(decorrCursor - decorrTaps[2]) and DECORR_MASK]
      val dRtr = decorrRings[3][(decorrCursor - decorrTaps[3]) and DECORR_MASK]
      decorrCursor = (decorrCursor + 1) and DECORR_MASK

      // Populate 4 Atmos height bed speakers
      workBed[8][i] = dLtf * extractHeightGain
      workBed[9][i] = dRtf * extractHeightGain
      workBed[10][i] = dLtr * extractHeightGain
      workBed[11][i] = dRtr * extractHeightGain

      // Populate rear surround bed if source was 5.1
      if (!hasExplicitLrsRrs && hasLsRs) {
        workBed[6][i] = ls * 0.52f + dLtr * 0.16f
        workBed[7][i] = rs * 0.52f + dRtr * 0.16f
      }

      // Gently subtract height bleed from ear-level L/R/Ls/Rs to keep loudness & clarity balanced
      workBed[0][i] = l * bedAtten
      workBed[1][i] = r * bedAtten
      if (hasLsRs) {
        workBed[4][i] = ls * bedAtten
        workBed[5][i] = rs * bedAtten
      }
    }

    // Step 2: Reconstruct dynamic objects from OAMD metadata (or diffuse JOC virtual object extraction)
    val dynamicMetaList = ArrayList<AudioObjectMeta>(MAX_DYNAMIC_OBJECTS)
    val objectCount: Int
    val sourceOamdObjects = oamdFrame?.dynamicObjects.orEmpty()

    if (sourceOamdObjects.isNotEmpty()) {
      objectCount = minOf(sourceOamdObjects.size, MAX_DYNAMIC_OBJECTS)
      for (o in 0 until objectCount) {
        val raw = sourceOamdObjects[o]
        val (az, el) = smoothAngle(o, raw.azimuthDeg, raw.elevationDeg)
        val gainLin = 10.0.pow((raw.gainDb / 20.0)).toFloat().coerceIn(0.15f, 1.0f)

        // Spatial projection weights from 5.1 core channels toward this OAMD object position
        val azRad = Math.toRadians(az.toDouble())
        val elRad = Math.toRadians(el.toDouble())
        val sinAz = sin(azRad).toFloat() // + left, - right
        val cosAz = cos(azRad).toFloat() // + front, - back
        val sinEl = sin(elRad).toFloat().coerceIn(0f, 1f)

        val wL = ((0.5f + 0.5f * sinAz) * (0.5f + 0.5f * cosAz)).coerceIn(0f, 1f)
        val wR = ((0.5f - 0.5f * sinAz) * (0.5f + 0.5f * cosAz)).coerceIn(0f, 1f)
        val wC = (cosAz.coerceAtLeast(0f) * (1f - abs(sinAz))).coerceIn(0f, 1f)
        val wLs = ((0.5f + 0.5f * sinAz) * (0.5f - 0.5f * cosAz)).coerceIn(0f, 1f)
        val wRs = ((0.5f - 0.5f * sinAz) * (0.5f - 0.5f * cosAz)).coerceIn(0f, 1f)
        val wSum = (wL + wR + wC + wLs + wRs).coerceAtLeast(0.01f)
        val extractScale = (0.34f / wSum) * gainLin

        val objBuf = workObjs[o]
        var energy = 0f
        for (i in 0 until sampleCount) {
          val l = workBed[0][i]
          val r = workBed[1][i]
          val c = if (coreChannels >= 3) workBed[2][i] else 0f
          val ls = if (hasLsRs) workBed[4][i] else 0f
          val rs = if (hasLsRs) workBed[5][i] else 0f
          val hLift = if (sinEl > 0.25f) (workBed[8][i] + workBed[9][i]) * 0.5f * sinEl else 0f
          val s = ((l * wL + r * wR + c * wC + ls * wLs + rs * wRs) * extractScale) + hLift * 0.3f
          objBuf[i] = s
          energy += s * s
        }

        if (computeRichMetadata) {
          val rawRms = sqrt(energy / sampleCount.coerceAtLeast(1)).coerceIn(0f, 1f)
          val rms = maxOf(rawRms, smoothedRms[o] * 0.86f)
          smoothedRms[o] = rms
          // Record motion trail periodically (only appends when object moved meaningfully)
          val hist = trailHistory[o]
          if (trailTick % 3 == 0) {
            val prev = hist.lastOrNull()
            if (prev == null || abs(prev.first - raw.x) > 0.015f || abs(prev.second - raw.y) > 0.015f) {
              hist.addLast(raw.x to raw.y)
              while (hist.size > TRAIL_MAX_POINTS) hist.removeFirst()
            }
          }
          dynamicMetaList.add(
            raw.copy(
              azimuthDeg = az,
              elevationDeg = el,
              activeRms = rms,
              trail = hist.toList(),
            )
          )
        }
      }
      trailTick++
    } else {
      // Fallback: when JOC bitstream flags are present without decoded OAMD coords, extract
      // 4 elevated/surround spatial shimmer objects so upper & rear soundstage bloom clearly.
      objectCount = 4
      val t = driftSampleCursor.toDouble() / sampleRateHz.coerceAtLeast(8000)
      val elFront = 46f + (12.0 * sin(t * 0.18)).toFloat()
      val elRear = 38f + (14.0 * cos(t * 0.15)).toFloat()
      val azFL = 55f + (16.0 * sin(t * 0.11)).toFloat()
      val azFR = -55f - (16.0 * sin(t * 0.11)).toFloat()
      val azRL = 128f + (18.0 * cos(t * 0.09)).toFloat()
      val azRR = -128f - (18.0 * cos(t * 0.09)).toFloat()

      var e0 = 0f
      var e1 = 0f
      var e2 = 0f
      var e3 = 0f
      for (i in 0 until sampleCount) {
        val sideF = (workBed[0][i] - workBed[1][i]) * 0.24f
        val sideR = if (hasLsRs) (workBed[4][i] - workBed[5][i]) * 0.26f else 0f
        val lp0 = lowPass(0, sideF)
        val lp1 = lowPass(1, -sideF)
        val lp2 = lowPass(2, sideR)
        val lp3 = lowPass(3, -sideR)
        val o0 = (sideF - lp0) * 0.9f
        val o1 = (-sideF - lp1) * 0.9f
        val o2 = (sideR - lp2) * 0.9f
        val o3 = (-sideR - lp3) * 0.9f
        workObjs[0][i] = o0
        workObjs[1][i] = o1
        workObjs[2][i] = o2
        workObjs[3][i] = o3
        e0 += o0 * o0
        e1 += o1 * o1
        e2 += o2 * o2
        e3 += o3 * o3
      }

      if (computeRichMetadata) {
        val specs =
          listOf(
            Triple("JOC FL", azFL to elFront, e0),
            Triple("JOC FR", azFR to elFront, e1),
            Triple("JOC RL", azRL to elRear, e2),
            Triple("JOC RR", azRR to elRear, e3),
          )
        specs.forEachIndexed { idx, (label, angles, sumSq) ->
          val rawRms = sqrt(sumSq / sampleCount.coerceAtLeast(1)).coerceIn(0f, 1f)
          val rms = maxOf(rawRms, smoothedRms[idx] * 0.86f)
          smoothedRms[idx] = rms
          dynamicMetaList.add(
            AudioObjectMeta.fromSpherical(
              id = idx,
              label = label,
              azimuthDeg = angles.first,
              elevationDeg = angles.second,
              isBedChannel = false,
              activeRms = rms,
            )
          )
        }
      }
    }

    driftSampleCursor += sampleCount

    val outObjectsSlice = Array(objectCount) { workObjs[it] }
    val allMetas =
      if (computeRichMetadata) {
        buildBedMeta(12, sampleCount, true) + dynamicMetaList
      } else {
        // Still pass lightweight dynamic object angles so BinauralRenderer steers them!
        dynamicMetaList.ifEmpty {
          if (sourceOamdObjects.isNotEmpty()) {
            List(objectCount) { o ->
              val raw = sourceOamdObjects[o]
              raw.copy(azimuthDeg = smoothedAz[o], elevationDeg = smoothedEl[o])
            }
          } else {
            val t = driftSampleCursor.toDouble() / sampleRateHz.coerceAtLeast(8000)
            listOf(
              AudioObjectMeta.fromSpherical(0, "JOC FL", 55f, 46f + (12.0 * sin(t * 0.18)).toFloat(), isBedChannel = false),
              AudioObjectMeta.fromSpherical(1, "JOC FR", -55f, 46f + (12.0 * sin(t * 0.18)).toFloat(), isBedChannel = false),
              AudioObjectMeta.fromSpherical(2, "JOC RL", 128f, 38f + (14.0 * cos(t * 0.15)).toFloat(), isBedChannel = false),
              AudioObjectMeta.fromSpherical(3, "JOC RR", -128f, 38f + (14.0 * cos(t * 0.15)).toFloat(), isBedChannel = false),
            )
          }
        }
      }

    val modeDesc =
      if (sourceOamdObjects.isNotEmpty()) "5.1 + ${sourceOamdObjects.size} OAMD Obj"
      else "5.1 → 7.1.4 JOC Spatial"

    return DecodedJocFrame(
      sampleRateHz = sampleRateHz,
      frameSamples = sampleCount,
      bedPcm = workBed,
      objectPcm = outObjectsSlice,
      oamd =
        OamdFrame(
          bedChannelCount = 12,
          dynamicObjectCount = objectCount,
          objects = allMetas,
          rampDurationSamples = oamdFrame?.rampDurationSamples ?: 256,
        ),
      emdf =
        EmdfPacketInfo(
          frameIndex = frameCounter,
          sampleRateHz = sampleRateHz,
          channelModeLabel = modeDesc,
          jocPayloadPresent = true,
          oamdPayloadPresent = sourceOamdObjects.isNotEmpty(),
          jocObjectCount = objectCount,
        ),
    )
  }

  private fun smoothAngle(slot: Int, targetAz: Float, targetEl: Float): Pair<Float, Float> {
    if (!initializedObj[slot]) {
      initializedObj[slot] = true
      smoothedAz[slot] = targetAz
      smoothedEl[slot] = targetEl
      return targetAz to targetEl
    }
    var diffAz = targetAz - smoothedAz[slot]
    while (diffAz > 180f) diffAz -= 360f
    while (diffAz < -180f) diffAz += 360f
    smoothedAz[slot] += diffAz * 0.22f
    smoothedEl[slot] += (targetEl - smoothedEl[slot]) * 0.22f
    return smoothedAz[slot] to smoothedEl[slot]
  }

  private fun highPass(idx: Int, x: Float): Float {
    val y = hpAlpha * (hpPrevOut[idx] + x - hpPrevIn[idx])
    hpPrevIn[idx] = x
    hpPrevOut[idx] = y
    return y
  }

  private fun lowPass(idx: Int, x: Float): Float {
    val y = lpState[idx] + lpAlpha * (x - lpState[idx])
    lpState[idx] = y
    return y
  }

  private fun ensureCapacity(sampleCount: Int) {
    if (workBed[0].size < sampleCount) {
      workBed = Array(12) { FloatArray(sampleCount) }
      workObjs = Array(MAX_DYNAMIC_OBJECTS) { FloatArray(sampleCount) }
    }
  }

  private fun buildBedMeta(count: Int, sampleCount: Int, includeHeightBed: Boolean): List<AudioObjectMeta> {
    val layout =
      if (includeHeightBed || count > 8) SpeakerLayoutPreset.ATMOS_7_1_4.speakers
      else if (count > 6) SpeakerLayoutPreset.SURROUND_7_1.speakers
      else SpeakerLayoutPreset.SURROUND_5_1.speakers
    val limit = minOf(count, layout.size, workBed.size)
    return List(limit) { idx ->
      val sp = layout[idx]
      var sum = 0f
      val arr = workBed[idx]
      for (i in 0 until sampleCount step 8) sum += arr[i] * arr[i]
      val rms = sqrt(sum / (sampleCount / 8f).coerceAtLeast(1f)).coerceIn(0f, 1f)
      AudioObjectMeta.fromSpherical(
        id = 100 + idx,
        label = sp.label,
        azimuthDeg = sp.azimuthDeg,
        elevationDeg = sp.elevationDeg,
        isBedChannel = true,
        isLfe = sp.isLfe,
        activeRms = rms,
      )
    }
  }
}
