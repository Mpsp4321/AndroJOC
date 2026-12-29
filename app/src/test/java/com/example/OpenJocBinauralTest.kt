package com.example

import com.example.binaural.BinauralRenderConfig
import com.example.binaural.BinauralRenderer
import com.example.binaural.HrtfDatabase
import com.example.binaural.JocObjectReconstructor
import com.example.binaural.SofaHrtfParser
import com.example.openjoc.AudioObjectMeta
import com.example.openjoc.DecodedJocFrame
import com.example.openjoc.DemoAtmosStreamGenerator
import com.example.openjoc.DemoProgramId
import com.example.openjoc.Eac3JocBitstreamParser
import com.example.openjoc.EmdfOamdParser
import com.example.openjoc.EmdfPacketInfo
import com.example.openjoc.HeadPose
import com.example.openjoc.HrtfProfile
import com.example.openjoc.OamdFrame
import com.example.openjoc.TimedOamdFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class OpenJocBinauralTest {

  @Test
  fun bitstreamSelfTest_detectsEac3JocAndEmdfPackets() {
    val report = Eac3JocBitstreamParser.runBitstreamSelfTest()
    assertTrue("Expected E-AC-3 JOC detection", report.isEac3JocDetected)
    assertTrue("Expected Atmos metadata", report.isAtmosMetadataPresent)
    assertEquals(16, report.bsid)
    assertEquals(48000, report.sampleRateHz)
    assertEquals(4, report.syncFramesScanned)
    assertEquals(8, report.emdfPacketsFound)
    assertEquals(4, report.oamdPacketsFound)
    assertEquals(4, report.jocPacketsFound)
  }

  @Test
  fun hrtfDatabase_woodworthItdFollowsEarGeometry() {
    val db = HrtfDatabase(sampleRateHz = 48000, filterLength = 32)
    val left = db.evaluate(HrtfProfile.SADIE_II_D1_KU100, 90f, 0f)
    val right = db.evaluate(HrtfProfile.SADIE_II_D1_KU100, -90f, 0f)
    val front = db.evaluate(HrtfProfile.SADIE_II_D1_KU100, 0f, 0f)
    val top = db.evaluate(HrtfProfile.SADIE_II_D1_KU100, 90f, 88f)

    assertTrue("Left source must delay right ear (positive ITD)", left.itdMicros > 550f && left.itdMicros < 750f)
    assertTrue("Right source must delay left ear (negative ITD)", right.itdMicros < -550f && right.itdMicros > -750f)
    assertEquals(0f, front.itdMicros, 1f)
    assertTrue("Overhead source collapses ITD near zero", abs(top.itdMicros) < 60f)
    assertTrue("Left source must produce positive broadband ILD (L louder)", left.ildDb > 4f)
  }

  @Test
  fun binauralRenderer_pansHardLeftObjectLouderInLeftEar() {
    val renderer = BinauralRenderer(sampleRateHz = 48000)
    val n = 512
    val objSignal = FloatArray(n) { i -> (sin(2.0 * Math.PI * 1800.0 * i / 48000.0) * 0.5).toFloat() }
    val frame =
      DecodedJocFrame(
        sampleRateHz = 48000,
        frameSamples = n,
        bedPcm = Array(12) { FloatArray(n) },
        objectPcm = arrayOf(objSignal),
        oamd =
          OamdFrame(
            bedChannelCount = 0,
            dynamicObjectCount = 1,
            objects = listOf(AudioObjectMeta.fromSpherical(0, "Test L", 90f, 0f, isBedChannel = false)),
          ),
        emdf = EmdfPacketInfo(),
      )
    val out = FloatArray(n * 2)
    val tel = renderer.renderFrame(frame, BinauralRenderConfig(roomAmbience = 0f, crossfeedAmount = 0f), out)
    assertTrue("Left ear must be significantly louder than right ear for +90° source", tel.leftRmsDb > tel.rightRmsDb + 4f)
    assertTrue("Output peak must stay under clipping ceiling", tel.leftPeak <= 1.0f && tel.rightPeak <= 1.0f)
  }

  @Test
  fun binauralRenderer_inverseHeadRotationMovesFrontSourceRightWhenTurningLeft() {
    val renderer = BinauralRenderer(sampleRateHz = 48000)
    val (rotAz, _) = renderer.applyInverseHeadPose(0f, 0f, HeadPose(yawDeg = 90f))
    // Turning head left (+90°) moves front (0°) object to listener's right (-90°)
    assertEquals(-90f, rotAz, 0.5f)
  }

  @Test
  fun demoStreamGenerator_rendersFiniteAudioWithoutClipping() {
    val gen = DemoAtmosStreamGenerator(48000)
    val renderer = BinauralRenderer(48000)
    val out = FloatArray(512 * 2)
    repeat(8) {
      val frame = gen.nextFrame(DemoProgramId.ORBITAL_HORIZON, 512)
      val tel = renderer.renderFrame(frame, BinauralRenderConfig(), out)
      assertTrue(tel.leftPeak.isFinite() && tel.rightPeak.isFinite())
      assertTrue(tel.leftPeak <= 1.0f && tel.rightPeak <= 1.0f)
    }
  }

  @Test
  fun sofaParser_parsesCsvHrirAndRejectsInvalidData() {
    val taps = (0 until 32).joinToString(",") { "0.01" }
    val csv = "0,$taps\n90,$taps\n".toByteArray()
    val ok = SofaHrtfParser.parse("test_hrir.csv", csv)
    assertTrue(ok.isSuccess)
    assertEquals(2, ok.getOrThrow().measurementCount)

    val bad = SofaHrtfParser.parse("bad.bin", "not a sofa file at all 1234567890".toByteArray())
    assertFalse(bad.isSuccess)
  }

  @Test
  fun lowPowerRender_skipsRichTelemetryAllocations() {
    val gen = DemoAtmosStreamGenerator(48000)
    val renderer = BinauralRenderer(48000)
    val out = FloatArray(1024 * 2)
    val frame = gen.nextFrame(DemoProgramId.ORBITAL_HORIZON, 1024)
    val tel = renderer.renderFrame(frame, BinauralRenderConfig(), out, computeRichTelemetry = false)
    assertTrue("Expected empty object list in low-power mode", tel.activeObjects.isEmpty())
    assertTrue("Audio output must still be rendered", out.any { abs(it) > 0.001f })
  }

  @Test
  fun emdfOamdParser_extractsDynamicObjectsAndJocHeader() {
    val coords =
      listOf(
        Triple(0.15f, 0.25f, 0.85f),
        Triple(0.85f, 0.25f, 0.80f),
        Triple(0.50f, 0.75f, 0.55f),
      )
    val frame = EmdfOamdParser.buildSyntheticJocFrameForTest(coords)
    val parsed = EmdfOamdParser.parseEac3Frame(frame, frame.size, ptsUs = 32_000L, frameIndex = 7L)

    assertTrue("Expected at least 2 EMDF containers", parsed.emdfCount >= 2)
    assertTrue("Expected OAMD payload", parsed.hasOamdPayload)
    assertTrue("Expected JOC payload", parsed.hasJocPayload)
    assertEquals(3, parsed.dynamicObjects.size)
    assertEquals(3, parsed.jocObjectCount)
    assertEquals(128, parsed.rampDurationSamples)
    parsed.dynamicObjects.forEach { obj ->
      assertTrue(obj.azimuthDeg.isFinite() && obj.elevationDeg.isFinite())
    }
  }

  @Test
  fun jocReconstructor_extractsHeightBedAndOamdObjects() {
    val reconstructor = JocObjectReconstructor(sampleRateHz = 48000)
    val n = 1024
    val core = Array(6) { FloatArray(n) }
    for (i in 0 until n) {
      val s1 = (sin(2.0 * Math.PI * 2400.0 * i / 48000.0) * 0.45).toFloat()
      val s2 = (sin(2.0 * Math.PI * 3100.0 * i / 48000.0) * 0.35).toFloat()
      core[0][i] = s1 // L
      core[1][i] = -s2 // R
      core[2][i] = (s1 + s2) * 0.2f // C
      core[3][i] = (sin(2.0 * Math.PI * 60.0 * i / 48000.0) * 0.25).toFloat() // LFE
      core[4][i] = s2 * 0.7f // Ls
      core[5][i] = -s1 * 0.7f // Rs
    }
    val oamdFrame =
      TimedOamdFrame(
        ptsUs = 0L,
        frameIndex = 0L,
        emdfCount = 2,
        hasOamdPayload = true,
        hasJocPayload = true,
        jocObjectCount = 2,
        jocNumDmxChannels = 5,
        bedChannelCount = 6,
        dynamicObjects =
          listOf(
            AudioObjectMeta.fromSpherical(0, "Obj 1", 60f, 40f, isBedChannel = false),
            AudioObjectMeta.fromSpherical(1, "Obj 2", -60f, 35f, isBedChannel = false),
          ),
      )

    // Warm up delay rings past 1013 samples so all 4 height taps emit audio
    reconstructor.reconstructFrame(core, 6, n, 48000, oamdFrame, true, true, 0L)
    val decoded = reconstructor.reconstructFrame(core, 6, n, 48000, oamdFrame, true, true, 1L)

    assertEquals(2, decoded.objectPcm.size)
    assertEquals(12, decoded.oamd.bedChannelCount)
    assertTrue("Height channels Ltf..Rtr must carry finite non-zero energy", (8..11).all { ch ->
      decoded.bedPcm[ch].all { it.isFinite() } && decoded.bedPcm[ch].any { abs(it) > 0.01f }
    })
    assertTrue("Reconstructed OAMD objects must carry finite non-zero energy", decoded.objectPcm.all { buf ->
      buf.all { it.isFinite() } && buf.any { abs(it) > 0.01f }
    })

    // When disabled, should pass through 5.1 core without dynamic objects or height extraction
    val bypassed = reconstructor.reconstructFrame(core, 6, n, 48000, oamdFrame, false, true, 2L)
    assertEquals(0, bypassed.objectPcm.size)
    assertTrue("Height bed must remain silent when disabled", (8..11).all { ch -> bypassed.bedPcm[ch].all { it == 0f } })
  }
}
