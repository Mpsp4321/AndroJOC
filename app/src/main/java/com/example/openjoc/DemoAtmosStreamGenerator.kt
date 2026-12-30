package com.example.openjoc

import com.example.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates real-time 48 kHz multi-channel 7.1.4 bed + dynamic JOC audio object frames
 * wrapped in [DecodedJocFrame] structs identical to OpenJOC's decoder output.
 *
 * Allows immediate headphone verification of binaural HRTF rendering, ITD/ILD cues,
 * elevation pinna notches, and 3DoF head tracking with zero external files required.
 */
class DemoAtmosStreamGenerator(private val sampleRateHz: Int = 48000) {
  private var sampleCursor: Long = 0L
  private var frameCounter: Long = 0L
  private var rngState: Long = 0x5DEECE66DL

  // Reusable trail rings for up to 4 dynamic objects
  private val objectTrails = Array(4) { ArrayDeque<Pair<Float, Float>>() }

  // Noise smoother states for atmospheric rain/wind textures
  private var rainLpL = 0f
  private var rainLpR = 0f
  private var rainLpH1 = 0f
  private var rainLpH2 = 0f

  fun seekToMs(positionMs: Long) {
    sampleCursor = (positionMs * sampleRateHz) / 1000L
    objectTrails.forEach { it.clear() }
  }

  fun currentPositionMs(): Long = (sampleCursor * 1000L) / sampleRateHz

  fun reset() {
    sampleCursor = 0L
    frameCounter = 0L
    objectTrails.forEach { it.clear() }
    rainLpL = 0f
    rainLpR = 0f
    rainLpH1 = 0f
    rainLpH2 = 0f
  }

  private fun nextNoise(): Float {
    rngState = (rngState * 6364136223846793005L + 1442695040888963407L)
    return ((rngState ushr 40).toInt() / 8388608f) - 1f
  }

  fun nextFrame(program: DemoProgramId, frameSamples: Int): DecodedJocFrame {
    val bedPcm = Array(12) { FloatArray(frameSamples) }
    val objectPcm = Array(4) { FloatArray(frameSamples) }
    val tStart = sampleCursor.toDouble() / sampleRateHz
    val sr = sampleRateHz.toDouble()
    val twoPi = 2.0 * PI

    val objects = ArrayList<AudioObjectMeta>(16)

    when (program) {
      DemoProgramId.ORBITAL_HORIZON -> {
        val bedLevels = FloatArray(12)
        val objLevels = FloatArray(4)

        for (i in 0 until frameSamples) {
          val t = (sampleCursor + i) / sr
          // 120 BPM harmonic pulse
          val beatPhase = (t * 2.0) % 1.0
          val barIndex = ((t * 0.5).toInt()) % 4
          val rootHz =
            when (barIndex) {
              0 -> 55.0 // A1
              1 -> 65.41 // C2
              2 -> 73.42 // D2
              else -> 49.0 // G1
            }

          // LFE warm pulsing sub
          val kickEnv = exp(-beatPhase * 8.5).toFloat()
          val lfe = (sin(twoPi * (rootHz + kickEnv * 52.0) * t) * kickEnv * 0.42).toFloat()
          bedPcm[3][i] = lfe
          bedLevels[3] += lfe * lfe

          // Warm stereo + surround harmonic bed
          val padEnv = (0.28 + 0.10 * sin(twoPi * 0.18 * t)).toFloat()
          val padL =
            ((sin(twoPi * rootHz * 2 * t) + 0.5 * sin(twoPi * rootHz * 3 * t)) * 0.14 * padEnv)
              .toFloat()
          val padR =
            ((sin(twoPi * rootHz * 2 * t + 0.25) + 0.5 * sin(twoPi * rootHz * 3 * t + 0.4)) *
                0.14 *
                padEnv)
              .toFloat()
          bedPcm[0][i] = padL // L
          bedPcm[1][i] = padR // R
          bedPcm[4][i] = padL * 0.55f // Ls
          bedPcm[5][i] = padR * 0.55f // Rs
          bedPcm[6][i] = padL * 0.35f // Lrs
          bedPcm[7][i] = padR * 0.35f // Rrs

          // Height shimmer bed
          val shimmer =
            (sin(twoPi * rootHz * 8 * t) * 0.055 * (0.5 + 0.5 * sin(twoPi * 0.25 * t))).toFloat()
          bedPcm[8][i] = shimmer
          bedPcm[9][i] = -shimmer * 0.8f
          bedPcm[10][i] = shimmer * 0.6f
          bedPcm[11][i] = shimmer * 0.6f

          // Dynamic Object 1: Orbiting Zenith Bell Arpeggio (full 360° + overhead elevation sweep)
          val arpStep = ((t * 4.0) % 1.0)
          val arpNote =
            when (((t * 4.0).toInt()) % 6) {
              0 -> rootHz * 8
              1 -> rootHz * 10
              2 -> rootHz * 12
              3 -> rootHz * 15
              4 -> rootHz * 12
              else -> rootHz * 10
            }
          val bellEnv = exp(-arpStep * 9.0).toFloat()
          val obj0 =
            ((sin(twoPi * arpNote * t) + 0.35 * sin(twoPi * arpNote * 2.0 * t)) * bellEnv * 0.42)
              .toFloat()
          objectPcm[0][i] = obj0
          objLevels[0] += obj0 * obj0

          // Dynamic Object 2: Counter-orbiting Crisp Percussion Transient (clear ITD/ILD cue!)
          val tickPhase = ((t * 3.0) % 1.0)
          val tickEnv = exp(-tickPhase * 42.0).toFloat()
          val obj1 = (nextNoise() * tickEnv * 0.55f) + (sin(twoPi * 2400.0 * t) * tickEnv * 0.22).toFloat()
          objectPcm[1][i] = obj1
          objLevels[1] += obj1 * obj1

          // Dynamic Object 3: Hovering Warm Lead Drone sweeping front -> overhead -> rear
          val leadEnv = (0.32 + 0.22 * sin(twoPi * 0.5 * t)).toFloat()
          val obj2 = (sin(twoPi * rootHz * 4 * t) * 0.22 * leadEnv + sin(twoPi * rootHz * 6 * t) * 0.1 * leadEnv).toFloat()
          objectPcm[2][i] = obj2
          objLevels[2] += obj2 * obj2

          // Dynamic Object 4: Crisp High Chime floating Left-Right above ear plane
          val chimePhase = ((t * 1.0 + 0.35) % 1.0)
          val chimeEnv = exp(-chimePhase * 5.0).toFloat()
          val obj3 = (sin(twoPi * rootHz * 16 * t) * chimeEnv * 0.24).toFloat()
          objectPcm[3][i] = obj3
          objLevels[3] += obj3 * obj3
        }

        // Compute dynamic OAMD object positions at frame midpoint
        val tm = tStart + (frameSamples * 0.5) / sr
        addBedMetadata(objects, SpeakerLayoutPreset.ATMOS_7_1_4, bedPcm, frameSamples)

        val az0 = (tm * 58.0) % 360.0
        val el0 = 28.0 + 36.0 * sin(tm * 0.72)
        val obj0Meta = createOrbitObject(0, "Zenith Arp", az0, el0, 0.08f, rmsOf(objLevels[0], frameSamples))

        val az1 = -(tm * 92.0 + 90.0) % 360.0
        val el1 = 8.0 + 22.0 * cos(tm * 1.1)
        val obj1Meta = createOrbitObject(1, "Pulse Click", az1, el1, 0.03f, rmsOf(objLevels[1], frameSamples))

        val el2 = 55.0 * sin(tm * 0.45)
        val az2 = 180.0 * sin(tm * 0.32)
        val obj2Meta = createOrbitObject(2, "Horizon Lead", az2, el2.coerceAtLeast(-15.0), 0.16f, rmsOf(objLevels[2], frameSamples))

        val az3 = 120.0 * sin(tm * 0.65)
        val el3 = 48.0 + 18.0 * cos(tm * 0.9)
        val obj3Meta = createOrbitObject(3, "Halo Chime", az3, el3, 0.10f, rmsOf(objLevels[3], frameSamples))

        objects.add(obj0Meta)
        objects.add(obj1Meta)
        objects.add(obj2Meta)
        objects.add(obj3Meta)
      }

      DemoProgramId.GLASS_CATHEDRAL -> {
        val objLevels = FloatArray(4)
        for (i in 0 until frameSamples) {
          val t = (sampleCursor + i) / sr
          // Filtered rain canopy in 4 height channels
          rainLpL += 0.22f * (nextNoise() - rainLpL)
          rainLpR += 0.21f * (nextNoise() - rainLpR)
          rainLpH1 += 0.34f * (nextNoise() - rainLpH1)
          rainLpH2 += 0.31f * (nextNoise() - rainLpH2)
          bedPcm[8][i] = rainLpH1 * 0.16f
          bedPcm[9][i] = rainLpH2 * 0.16f
          bedPcm[10][i] = -rainLpL * 0.14f
          bedPcm[11][i] = -rainLpR * 0.14f

          // Cathedral choir fifth chord centered and surrounded
          val c1 = (sin(twoPi * 130.81 * t) * 0.16 + sin(twoPi * 196.0 * t) * 0.11).toFloat()
          val c2 = (sin(twoPi * 261.63 * t + 0.3) * 0.08 + sin(twoPi * 392.0 * t) * 0.06).toFloat()
          bedPcm[2][i] = c1 * 0.6f // C
          bedPcm[0][i] = c1 * 0.45f + c2 * 0.5f // L
          bedPcm[1][i] = c1 * 0.45f + c2 * 0.5f // R
          bedPcm[4][i] = c2 * 0.7f
          bedPcm[5][i] = c2 * 0.7f
          bedPcm[6][i] = c1 * 0.28f
          bedPcm[7][i] = c1 * 0.28f
          bedPcm[3][i] = (sin(twoPi * 65.41 * t) * 0.22).toFloat()

          // Dynamic choir voices / glass drops
          val drop0 = exp(-((t * 0.8) % 1.0) * 6.0).toFloat()
          objectPcm[0][i] = (sin(twoPi * 523.25 * t) * drop0 * 0.32).toFloat()
          val drop1 = exp(-((t * 0.8 + 0.33) % 1.0) * 6.0).toFloat()
          objectPcm[1][i] = (sin(twoPi * 659.25 * t) * drop1 * 0.28).toFloat()
          val drop2 = exp(-((t * 0.8 + 0.66) % 1.0) * 6.0).toFloat()
          objectPcm[2][i] = (sin(twoPi * 783.99 * t) * drop2 * 0.28).toFloat()
          val swell = (0.35 + 0.25 * sin(twoPi * 0.14 * t)).toFloat()
          objectPcm[3][i] = (sin(twoPi * 329.63 * t) * swell * 0.20).toFloat()

          for (o in 0..3) objLevels[o] += objectPcm[o][i] * objectPcm[o][i]
        }

        val tm = tStart + (frameSamples * 0.5) / sr
        addBedMetadata(objects, SpeakerLayoutPreset.ATMOS_7_1_4, bedPcm, frameSamples)
        objects.add(createOrbitObject(0, "Glass Drop I", (tm * 24.0) % 360.0, 52.0, 0.12f, rmsOf(objLevels[0], frameSamples)))
        objects.add(createOrbitObject(1, "Glass Drop II", -(tm * 31.0 + 120.0) % 360.0, 26.0, 0.12f, rmsOf(objLevels[1], frameSamples)))
        objects.add(createOrbitObject(2, "Glass Drop III", (tm * 19.0 + 210.0) % 360.0, 68.0, 0.14f, rmsOf(objLevels[2], frameSamples)))
        objects.add(createOrbitObject(3, "Vault Voice", 95.0 * sin(tm * 0.28), 10.0 + 25.0 * cos(tm * 0.35), 0.22f, rmsOf(objLevels[3], frameSamples)))
      }

      DemoProgramId.AERO_IMPULSE_TEST -> {
        // Steps cleanly through 12 distinct azimuth/elevation locations every 1.25 seconds
        val testPoints = arrayOf(
          Triple("Front C (0°, 0°)", 0.0, 0.0),
          Triple("Front L (+30°, 0°)", 30.0, 0.0),
          Triple("Side L (+90°, 0°)", 90.0, 0.0),
          Triple("Rear L (+142°, 0°)", 142.0, 0.0),
          Triple("Rear C (180°, 0°)", 180.0, 0.0),
          Triple("Rear R (-142°, 0°)", -142.0, 0.0),
          Triple("Side R (-90°, 0°)", -90.0, 0.0),
          Triple("Front R (-30°, 0°)", -30.0, 0.0),
          Triple("Top FL (+45°, +45°)", 45.0, 45.0),
          Triple("Top FR (-45°, +45°)", -45.0, 45.0),
          Triple("Top RL (+135°, +45°)", 135.0, 45.0),
          Triple("Zenith (0°, +88°)", 0.0, 88.0),
        )
        val objLevels = FloatArray(4)
        for (i in 0 until frameSamples) {
          val t = (sampleCursor + i) / sr
          val subPhase = (t % 1.25) / 1.25
          // Double acoustic click + warm sine burst for unmistakable localization
          val env1 = exp(-subPhase * 18.0).toFloat()
          val burstPhase = ((t + 0.625) % 1.25) / 1.25
          val env2 = exp(-burstPhase * 22.0).toFloat()
          val pink = rainLpL * 0.7f + nextNoise() * 0.3f
          rainLpL = pink
          val tone = sin(twoPi * 880.0 * t).toFloat() * 0.28f
          objectPcm[0][i] = (pink * 0.62f + tone) * env1 + (pink * 0.55f) * env2
          objLevels[0] += objectPcm[0][i] * objectPcm[0][i]
          // Quiet anchor pulse at front center for reference
          bedPcm[2][i] = (sin(twoPi * 220.0 * t) * exp(-subPhase * 10.0) * 0.05).toFloat()
        }

        val stepIndex = (((tStart + (frameSamples * 0.5) / sr) / 1.25).toInt()) % testPoints.size
        val (label, az, el) = testPoints[stepIndex]
        addBedMetadata(objects, SpeakerLayoutPreset.ATMOS_7_1_4, bedPcm, frameSamples)
        objects.add(createOrbitObject(0, label, az, el, 0.0f, rmsOf(objLevels[0], frameSamples)))
      }
    }

    val emdf =
      EmdfPacketInfo(
        syncwordHex = "0x5838",
        frameIndex = frameCounter++,
        bsid = 16,
        sampleRateHz = sampleRateHz,
        bitrateKbps = 768,
        channelModeLabel = "7.1.4 Bed + JOC",
        numBlocksPerFrame = (frameSamples / 256).coerceAtLeast(1),
        emdfContainerCount = 2,
        jocPayloadPresent = true,
        oamdPayloadPresent = true,
        jocObjectCount = objects.count { !it.isBedChannel },
        dialnormDb = -31,
        frameSizeBytes = (768 * frameSamples) / (8 * sampleRateHz / 1000),
      )

    sampleCursor += frameSamples
    return DecodedJocFrame(
      sampleRateHz = sampleRateHz,
      frameSamples = frameSamples,
      bedPcm = bedPcm,
      objectPcm = objectPcm,
      oamd =
        OamdFrame(
          sampleOffset = 0,
          rampDurationSamples = 128,
          bedChannelCount = 12,
          dynamicObjectCount = objects.count { !it.isBedChannel },
          objects = objects,
        ),
      emdf = emdf,
    )
  }

  private fun addBedMetadata(
    out: MutableList<AudioObjectMeta>,
    layout: SpeakerLayoutPreset,
    bedPcm: Array<FloatArray>,
    frameSamples: Int,
  ) {
    layout.speakers.forEachIndexed { idx, sp ->
      var energy = 0f
      if (idx < bedPcm.size) {
        val ch = bedPcm[idx]
        for (s in 0 until frameSamples step 4) {
          energy += ch[s] * ch[s]
        }
      }
      val rms = sqrt(energy / (frameSamples / 4f).coerceAtLeast(1f)).coerceIn(0f, 1f)
      out.add(
        AudioObjectMeta.fromSpherical(
          id = 100 + idx,
          label = sp.label,
          azimuthDeg = sp.azimuthDeg,
          elevationDeg = sp.elevationDeg,
          isBedChannel = true,
          isLfe = sp.isLfe,
          activeRms = rms,
        )
      )
    }
  }

  private fun createOrbitObject(
    index: Int,
    label: String,
    azimuthDeg: Double,
    elevationDeg: Double,
    size: Float,
    rms: Float,
  ): AudioObjectMeta {
    val normAz = (((azimuthDeg + 180.0) % 360.0 + 360.0) % 360.0 - 180.0).toFloat()
    val el = elevationDeg.toFloat().coerceIn(-30f, 89f)
    val meta =
      AudioObjectMeta.fromSpherical(
        id = index,
        label = label,
        azimuthDeg = normAz,
        elevationDeg = el,
        isBedChannel = false,
        activeRms = rms,
      )
    val q = objectTrails[index]
    if (frameCounter % 2L == 0L) {
      q.addLast(meta.x to meta.y)
      while (q.size > 16) q.removeFirst()
    }
    return meta.copy(size = size, trail = q.toList())
  }

  private fun rmsOf(sumSquares: Float, count: Int): Float =
    sqrt(sumSquares / count.coerceAtLeast(1)).coerceIn(0f, 1f)

  companion object {
    fun builtInDemoTracks(): List<SpatialTrack> = listOf(
      SpatialTrack(
        id = "demo_orbital",
        title = "Orbital Horizon",
        artist = "OpenJOC Spatial Reference",
        formatBadge = "E-AC-3 JOC",
        channelBadge = "7.1.4 + 4 Obj",
        durationMs = 180_000L,
        sampleRateHz = 48000,
        bitrateKbps = 768,
        isDemo = true,
        demoProgram = DemoProgramId.ORBITAL_HORIZON,
        artworkResId = R.drawable.img_album_orbital_1798452621620,
        album = "SpatialJOC Reference",
        albumArtist = "OpenJOC Spatial Reference",
        genre = "Ambient / Spatial",
        year = 2026,
        trackNumber = 1,
        discNumber = 1,
        bitDepth = 24,
      ),
      SpatialTrack(
        id = "demo_cathedral",
        title = "Glass Cathedral",
        artist = "OpenJOC Spatial Reference",
        formatBadge = "E-AC-3 JOC",
        channelBadge = "7.1.4 + 4 Obj",
        durationMs = 210_000L,
        sampleRateHz = 48000,
        bitrateKbps = 768,
        isDemo = true,
        demoProgram = DemoProgramId.GLASS_CATHEDRAL,
        artworkResId = R.drawable.img_album_cathedral_1798452621574,
        album = "SpatialJOC Reference",
        albumArtist = "OpenJOC Spatial Reference",
        genre = "Choral / Acoustic",
        year = 2026,
        trackNumber = 2,
        discNumber = 1,
        bitDepth = 24,
      ),
      SpatialTrack(
        id = "demo_impulse",
        title = "Aero Impulse Sweep",
        artist = "ISO 360° Lab",
        formatBadge = "JOC TEST",
        channelBadge = "12-Point HRTF",
        durationMs = 90_000L,
        sampleRateHz = 48000,
        bitrateKbps = 768,
        isDemo = true,
        demoProgram = DemoProgramId.AERO_IMPULSE_TEST,
        artworkResId = R.drawable.img_album_impulse_1798452624414,
        album = "HRTF Calibration",
        albumArtist = "ISO 360° Lab",
        genre = "Test / Reference",
        year = 2026,
        trackNumber = 1,
        discNumber = 1,
        bitDepth = 24,
      ),
    )
  }
}
