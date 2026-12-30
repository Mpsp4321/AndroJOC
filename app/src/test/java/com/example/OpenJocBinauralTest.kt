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
  fun programLevel_appliesCalibratedDialnormAndOutputGain() {
    val renderer = BinauralRenderer(sampleRateHz = 48000)
    val n = 512
    val tone = FloatArray(n) { i -> (sin(2.0 * Math.PI * 1000.0 * i / 48000.0) * 0.4).toFloat() }
    val frame =
      DecodedJocFrame(
        sampleRateHz = 48000,
        frameSamples = n,
        bedPcm = Array(12) { ch -> if (ch == 0 || ch == 1) tone else FloatArray(n) },
        objectPcm = emptyArray(),
        oamd = OamdFrame(bedChannelCount = 2, dynamicObjectCount = 0, objects = emptyList()),
        emdf = EmdfPacketInfo(dialnormDb = -17), // 14 dB hotter than -31 dB reference
      )
    val out = FloatArray(n * 2)

    renderer.resetState()
    val unityTel =
      renderer.renderFrame(
        frame,
        BinauralRenderConfig(
          roomAmbience = 0f,
          crossfeedAmount = 0f,
          dialnormMode = com.example.openjoc.DialnormMode.UNITY,
          outputGainDb = 0f,
        ),
        out,
      )

    renderer.resetState()
    val calibratedTel =
      renderer.renderFrame(
        frame,
        BinauralRenderConfig(
          roomAmbience = 0f,
          crossfeedAmount = 0f,
          dialnormMode = com.example.openjoc.DialnormMode.CALIBRATED,
          outputGainDb = 0f,
        ),
        out,
      )
    assertTrue(
      "Calibrated dialnorm (-17 dB) must attenuate ~14 dB relative to Unity (unity=${unityTel.leftRmsDb}, cal=${calibratedTel.leftRmsDb})",
      unityTel.leftRmsDb - calibratedTel.leftRmsDb > 12f && unityTel.leftRmsDb - calibratedTel.leftRmsDb < 16f,
    )

    renderer.resetState()
    val boostedTel =
      renderer.renderFrame(
        frame,
        BinauralRenderConfig(
          roomAmbience = 0f,
          crossfeedAmount = 0f,
          dialnormMode = com.example.openjoc.DialnormMode.CALIBRATED,
          outputGainDb = 6f,
        ),
        out,
      )
    assertTrue(
      "Output gain +6 dB must boost calibrated level by ~6 dB (cal=${calibratedTel.leftRmsDb}, boost=${boostedTel.leftRmsDb})",
      boostedTel.leftRmsDb - calibratedTel.leftRmsDb > 5f && boostedTel.leftRmsDb - calibratedTel.leftRmsDb < 7f,
    )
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

  @Test
  fun sampleTrack_dec3AndBitAlignedEmdfVerified() {
    val candidates =
      listOf(
        java.io.File("public/assets/aistudio/01_Gracias__Mix_2026__08fbaeab.m4a"),
        java.io.File("../public/assets/aistudio/01_Gracias__Mix_2026__08fbaeab.m4a"),
      )
    val sampleFile = candidates.firstOrNull { it.exists() } ?: return

    // 1. Test header sample analysis (same 256 KB window used by SpatialPlayerViewModel)
    val header = ByteArray(256 * 1024)
    sampleFile.inputStream().use { ins ->
      var total = 0
      while (total < header.size) {
        val r = ins.read(header, total, header.size - total)
        if (r <= 0) break
        total += r
      }
    }
    val m4aReport = Eac3JocBitstreamParser.analyze(sampleFile.name, header, sampleFile.length())
    assertTrue("Expected E-AC-3 JOC detection from dec3 box", m4aReport.isEac3JocDetected)
    assertTrue("Expected Atmos metadata flag", m4aReport.isAtmosMetadataPresent)
    assertEquals(48000, m4aReport.sampleRateHz)
    assertEquals(768, m4aReport.bitrateKbps)
    assertEquals(16, m4aReport.bsid)
    assertTrue("Expected complexity_index=16 in label/notes: ${m4aReport.channelConfigLabel} / ${m4aReport.diagnosticNotes}",
      m4aReport.channelConfigLabel.contains("16") && m4aReport.diagnosticNotes.contains("complexity_index=16"))

    // 2. Test raw E-AC-3 frames inside mdat (starts at offset 2169565, 3072 bytes/frame)
    val rawChunk = ByteArray(3072 * 40)
    java.io.RandomAccessFile(sampleFile, "r").use { raf ->
      raf.seek(2169565L)
      raf.readFully(rawChunk)
    }
    val rawReport = Eac3JocBitstreamParser.analyzeRawEac3("gracias_mdat_slice.ec3", rawChunk, rawChunk.size.toLong())
    assertEquals(40, rawReport.syncFramesScanned)
    assertEquals(16, rawReport.bsid)
    assertEquals(48000, rawReport.sampleRateHz)
    assertEquals(-17, rawReport.dialnormDb)
    assertTrue("Expected EMDF containers on all 40 real frames, got ${rawReport.emdfPacketsFound}", rawReport.emdfPacketsFound >= 40)
    assertTrue("Expected OAMD packets on all 40 real frames, got ${rawReport.oamdPacketsFound}", rawReport.oamdPacketsFound >= 40)
    assertTrue("Expected JOC payload detection on real frames, got ${rawReport.jocPacketsFound}", rawReport.jocPacketsFound >= 40)

    // 3. Test EmdfOamdParser on every individual frame (both byte-aligned and bit-shifted)
    var framesWithOamd = 0
    var framesWithJoc = 0
    val singleFrame = ByteArray(3072)
    for (i in 0 until 40) {
      System.arraycopy(rawChunk, i * 3072, singleFrame, 0, 3072)
      val parsed = EmdfOamdParser.parseEac3Frame(singleFrame, 3072, ptsUs = i * 32_000L, frameIndex = i.toLong())
      if (parsed.hasOamdPayload) framesWithOamd++
      if (parsed.hasJocPayload) framesWithJoc++
      // Real ETSI TS 103 420 bytes must never cause bogus crash or NaN angles
      parsed.dynamicObjects.forEach { assertTrue(it.azimuthDeg.isFinite() && it.elevationDeg.isFinite()) }
    }
    assertEquals("All 40 real frames must expose OAMD via bit-aligned scan", 40, framesWithOamd)
    assertEquals("All 40 real frames must flag JOC via container length", 40, framesWithJoc)

    // 4. Verify real dynamic Atmos object positions (15 objects) later in the track (frames 500, 1000, 2000)
    val checkFrames = listOf(500, 1000, 2000)
    val posSnapshots = mutableListOf<List<Pair<Float, Float>>>()
    java.io.RandomAccessFile(sampleFile, "r").use { raf ->
      for (idx in checkFrames) {
        raf.seek(2169565L + idx.toLong() * 3072L)
        val buf = ByteArray(3072)
        raf.readFully(buf)
        val parsed = EmdfOamdParser.parseEac3Frame(buf, 3072, ptsUs = idx * 32_000L, frameIndex = idx.toLong())
        assertTrue("Frame $idx must expose OAMD", parsed.hasOamdPayload)
        assertEquals("Frame $idx must decode 15 real OAMD dynamic objects", 15, parsed.dynamicObjects.size)
        parsed.dynamicObjects.forEach { obj ->
          assertTrue(obj.azimuthDeg.isFinite() && obj.elevationDeg.isFinite())
        }
        val overheadCount = parsed.dynamicObjects.count { it.elevationDeg >= 35f }
        assertTrue("Frame $idx must include elevated/ceiling objects, got $overheadCount", overheadCount >= 2)
        posSnapshots += parsed.dynamicObjects.map { it.azimuthDeg to it.elevationDeg }
      }
    }
    val hasMotion =
      posSnapshots[0].indices.any { i ->
        abs(posSnapshots[0][i].first - posSnapshots[1][i].first) > 1f ||
          abs(posSnapshots[0][i].second - posSnapshots[1][i].second) > 1f ||
          abs(posSnapshots[1][i].first - posSnapshots[2][i].first) > 1f ||
          abs(posSnapshots[1][i].second - posSnapshots[2][i].second) > 1f
      }
    assertTrue("Expected dynamic Atmos objects to move across frames 500/1000/2000", hasMotion)
  }

  @Test
  fun jocReconstructor_supports15ObjectsAnd4ObjectFallback() {
    val reconstructor = JocObjectReconstructor(sampleRateHz = 48000)
    val n = 512
    val core = Array(6) { FloatArray(n) }
    for (i in 0 until n) {
      val s = (sin(2.0 * Math.PI * 1200.0 * i / 48000.0) * 0.35).toFloat()
      core[0][i] = s
      core[1][i] = -s * 0.8f
      core[2][i] = s * 0.4f
      core[4][i] = s * 0.6f
      core[5][i] = -s * 0.6f
    }
    val fifteenObjs =
      List(15) { i ->
        val az = -150f + i * 21f
        val el = if (i % 3 == 0) 55f else 0f
        AudioObjectMeta.fromSpherical(i, "O${i + 1}", az, el, isBedChannel = false)
      }
    val oamd15 =
      TimedOamdFrame(
        ptsUs = 0L,
        frameIndex = 0L,
        emdfCount = 1,
        hasOamdPayload = true,
        hasJocPayload = true,
        jocObjectCount = 15,
        jocNumDmxChannels = 5,
        bedChannelCount = 6,
        dynamicObjects = fifteenObjs,
      )
    val decoded15 = reconstructor.reconstructFrame(core, 6, n, 48000, oamd15, true, true, 0L)
    assertEquals("Reconstructor must retain all 15 dynamic objects", 15, decoded15.objectPcm.size)
    assertEquals(15, decoded15.oamd.dynamicObjectCount)
    assertEquals(15, decoded15.oamd.objects.count { !it.isBedChannel })

    // Without OAMD metadata, fallback must expose 4 elevated/surround spatial objects (not 2)
    val decodedFallback = reconstructor.reconstructFrame(core, 6, n, 48000, null, true, true, 1L)
    assertEquals("Fallback mode must synthesize 4 virtual spatial objects", 4, decodedFallback.objectPcm.size)
    assertEquals(4, decodedFallback.oamd.dynamicObjectCount)
    assertEquals(4, decodedFallback.oamd.objects.count { !it.isBedChannel })
  }

  @Test
  fun universalFormatParser_detectsFlacOpusVorbisMp3AacAlacAndArtwork() {
    // 1. FLAC fLaC + STREAMINFO (96 kHz, 2ch, 24-bit, 960000 samples = 10s)
    val flac = ByteArray(64)
    "fLaC".toByteArray().copyInto(flac, 0)
    flac[4] = 0x80.toByte() // isLast=1, type=0 (STREAMINFO)
    flac[7] = 34
    val p = 8
    // SR=96000 (0x17700), ch=2 (1), bps=24 (23 = 0x17)
    flac[p + 10] = 0x17
    flac[p + 11] = 0x70
    flac[p + 12] = 0x03 // (0 << 4) | (1 << 1) | 1
    flac[p + 13] = 0x70 // (7 << 4) | 0
    flac[p + 14] = 0x00
    flac[p + 15] = 0x0E.toByte()
    flac[p + 16] = 0xA6.toByte()
    flac[p + 17] = 0x00 // 960000
    val flacRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("master.flac", flac, 12_000_000L)!!
    assertEquals("FLAC", flacRep.containerFormat)
    assertEquals(96000, flacRep.sampleRateHz)
    assertEquals("2.0 Stereo", flacRep.channelConfigLabel)
    assertEquals(10_000L, flacRep.durationMs)
    assertEquals(24, com.example.openjoc.UniversalFormatParser.detectBitDepth(flac))

    // 2. Ogg Opus
    val opus = ByteArray(64)
    "OggS".toByteArray().copyInto(opus, 0)
    "OpusHead".toByteArray().copyInto(opus, 28)
    opus[28 + 9] = 2 // stereo
    java.nio.ByteBuffer.wrap(opus, 28 + 12, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(48000)
    val opusRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("track.opus", opus, 100_000L)!!
    assertEquals("Opus", opusRep.codecDetected)
    assertEquals(48000, opusRep.sampleRateHz)
    assertEquals("2.0 Stereo", opusRep.channelConfigLabel)

    // 3. Ogg Vorbis
    val vorbis = ByteArray(72)
    "OggS".toByteArray().copyInto(vorbis, 0)
    val vSig = byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    vSig.copyInto(vorbis, 28)
    vorbis[28 + 11] = 2
    java.nio.ByteBuffer.wrap(vorbis, 28 + 12, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(44100)
    java.nio.ByteBuffer.wrap(vorbis, 28 + 20, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(192_000)
    val vorbisRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("track.ogg", vorbis, 100_000L)!!
    assertEquals("Ogg Vorbis", vorbisRep.codecDetected)
    assertEquals(44100, vorbisRep.sampleRateHz)
    assertEquals(192, vorbisRep.bitrateKbps)

    // 4. MP3 with ID3v2 header + APIC JPEG cover + MPEG1 Layer III 320 kbps 44.1 kHz
    val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
    val apicBody = byteArrayOf(0x00) + "image/jpeg".toByteArray() + byteArrayOf(0x00, 0x03, 0x00) + fakeJpeg
    val apicFrame = ByteArray(10 + apicBody.size)
    "APIC".toByteArray().copyInto(apicFrame, 0)
    java.nio.ByteBuffer.wrap(apicFrame, 4, 4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(apicBody.size)
    apicBody.copyInto(apicFrame, 10)
    val mp3 = ByteArray(10 + apicFrame.size + 16)
    "ID3".toByteArray().copyInto(mp3, 0)
    mp3[3] = 3 // ID3v2.3
    mp3[9] = apicFrame.size.toByte()
    apicFrame.copyInto(mp3, 10)
    val audioOff = 10 + apicFrame.size
    mp3[audioOff] = 0xFF.toByte()
    mp3[audioOff + 1] = 0xFB.toByte() // MPEG1 Layer III
    mp3[audioOff + 2] = 0xE0.toByte() // 320 kbps, 44.1 kHz
    mp3[audioOff + 3] = 0x00 // Stereo
    val mp3Rep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("song.mp3", mp3, 8_000_000L)!!
    assertEquals("MP3", mp3Rep.containerFormat)
    assertEquals(44100, mp3Rep.sampleRateHz)
    assertEquals(320, mp3Rep.bitrateKbps)
    val extractedApic = com.example.openjoc.UniversalFormatParser.extractEmbeddedArtworkBytes(mp3)
    assertTrue("Expected extracted ID3v2 APIC JPEG bytes", extractedApic != null && extractedApic.contentEquals(fakeJpeg))

    // 5. Raw ADTS AAC-LC 48 kHz stereo
    val adts = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x80.toByte(), 0x20, 0x1F, 0xFC.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)
    val aacRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("stream.aac", adts, 500_000L)!!
    assertEquals("AAC-LC (ADTS)", aacRep.codecDetected)
    assertEquals(48000, aacRep.sampleRateHz)
    assertEquals("2.0 Stereo", aacRep.channelConfigLabel)

    // 6. MP4 / M4A with esds HE-AAC (AOT=5, 48 kHz, stereo)
    val heAac = ByteArray(64)
    "ftyp".toByteArray().copyInto(heAac, 4)
    "M4A ".toByteArray().copyInto(heAac, 8)
    "mp4a".toByteArray().copyInto(heAac, 16)
    "esds".toByteArray().copyInto(heAac, 24)
    heAac[34] = 0x05 // DecoderSpecificInfoTag
    heAac[35] = 0x02 // length=2
    // AOT=5 (00101), freqIdx=3 (0011 -> 48kHz), chCfg=2 (0010 -> stereo)
    heAac[36] = 0x29 // (5 << 3) | (3 ushr 1) = 40 | 1 = 41
    heAac[37] = 0x90.toByte() // ((3 and 1) << 7) | (2 << 3) = 128 | 16 = 144
    val heRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("he.m4a", heAac, 2_000_000L)!!
    assertEquals("HE-AAC (SBR)", heRep.codecDetected)
    assertEquals(48000, heRep.sampleRateHz)
    assertEquals("2.0 Stereo", heRep.channelConfigLabel)

    // 7. MP4 / M4A ALAC (24-bit, 48 kHz, stereo)
    val alac = ByteArray(80)
    "ftyp".toByteArray().copyInto(alac, 4)
    "M4A ".toByteArray().copyInto(alac, 8)
    "alac".toByteArray().copyInto(alac, 16)
    "alac".toByteArray().copyInto(alac, 28)
    alac[28 + 13] = 24 // bitDepth
    alac[28 + 17] = 2 // channels
    java.nio.ByteBuffer.wrap(alac, 28 + 28, 4).order(java.nio.ByteOrder.BIG_ENDIAN).putInt(48000)
    val alacRep = com.example.openjoc.UniversalFormatParser.analyzeOrNull("lossless.m4a", alac, 20_000_000L)!!
    assertTrue("Expected ALAC codec, got ${alacRep.codecDetected}", alacRep.codecDetected.startsWith("ALAC"))
    assertEquals(48000, alacRep.sampleRateHz)
    assertEquals(24, com.example.openjoc.UniversalFormatParser.detectBitDepth(alac))
  }
}

