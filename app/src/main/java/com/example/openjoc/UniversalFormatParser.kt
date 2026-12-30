package com.example.openjoc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * Clean-room binary container & header detector for universal audio formats:
 * - **FLAC** (`fLaC` + `STREAMINFO`: sample rate, channels, bit depth, duration, lossless bitrate)
 * - **Opus** (`OggS` + `OpusHead`: channels, input sample rate, pre-skip)
 * - **Ogg Vorbis** (`OggS` + `\x01vorbis`: channels, sample rate, nominal bitrate)
 * - **MP3** (optional ID3v2 skip + MPEG-1/2/2.5 Layer III frame header: bitrate, sample rate, mode)
 * - **AAC-LC / HE-AAC** (ADTS `0xFFF*` header & ISO-BMFF `mp4a`/`esds` AudioObjectType 2 / 5 / 29)
 * - **ALAC** (ISO-BMFF `alac` atom: sample rate, bit depth, channels)
 */
object UniversalFormatParser {

  private val MP3_SR_MPEG1 = intArrayOf(44100, 48000, 32000, 0)
  private val MP3_SR_MPEG2 = intArrayOf(22050, 24000, 16000, 0)
  private val MP3_SR_MPEG25 = intArrayOf(11025, 12000, 8000, 0)
  private val MP3_BR_V1_L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
  private val MP3_BR_V2_L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
  private val ADTS_SR = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

  /** Inspects raw bytes for FLAC, Opus, Ogg Vorbis, MP3, ADTS AAC, or ISO-BMFF ALAC/AAC-LC/HE-AAC. */
  fun analyzeOrNull(
    fileName: String,
    bytes: ByteArray,
    totalFileSizeBytes: Long,
  ): StreamAnalysisReport? {
    if (bytes.size < 16) return null

    // 1. FLAC native container
    if (bytes.asciiEquals(0, "fLaC")) {
      return parseFlac(fileName, bytes, totalFileSizeBytes)
    }

    // 2. Ogg container (Opus or Vorbis)
    if (bytes.asciiEquals(0, "OggS")) {
      if (bytes.containsAscii("OpusHead")) {
        return parseOggOpus(fileName, bytes, totalFileSizeBytes)
      }
      if (bytes.containsBytes(byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte()))) {
        return parseOggVorbis(fileName, bytes, totalFileSizeBytes)
      }
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "Ogg",
        codecDetected = "Ogg Audio",
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = 48000,
        bitrateKbps = 0,
        channelConfigLabel = "2.0",
        bsid = 0,
        lfeOn = false,
        syncFramesScanned = 0,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -18,
        durationMs = 0L,
        fileSizeBytes = totalFileSizeBytes,
        diagnosticNotes = "Contenedor Ogg detectado. Decodificado por FFmpeg/Media3 y espacializado por HRTF.",
      )
    }

    // 3. ISO-BMFF (MP4 / M4A) — ALAC, HE-AAC, AAC-LC
    if (bytes.size >= 12 && bytes.asciiEquals(4, "ftyp")) {
      return parseIsoBmffStandard(fileName, bytes, totalFileSizeBytes)
    }

    // 4. MP3 (skip ID3v2 header if present)
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val startOffset = skipId3v2Offset(bytes)
    if (ext == "mp3" || bytes.asciiEquals(0, "ID3")) {
      parseMp3(fileName, bytes, startOffset, totalFileSizeBytes)?.let { return it }
    }

    // 5. Raw AAC ADTS (.aac)
    if (ext == "aac" || ext == "adts") {
      parseAdtsAac(fileName, bytes, startOffset, totalFileSizeBytes)?.let { return it }
    }

    // 6. Sniff raw MP3 / ADTS syncwords for extensionless streams
    parseMp3(fileName, bytes, startOffset, totalFileSizeBytes)?.let { return it }
    parseAdtsAac(fileName, bytes, startOffset, totalFileSizeBytes)?.let { return it }

    return null
  }

  /** Extracts embedded cover art bytes from ID3v2 APIC (MP3), FLAC PICTURE, Ogg Vorbis/Opus, or MP4 covr. */
  fun extractEmbeddedArtworkBytes(bytes: ByteArray): ByteArray? {
    if (bytes.size < 32) return null
    return when {
      bytes.asciiEquals(0, "ID3") -> extractId3v2Apic(bytes)
      bytes.asciiEquals(0, "fLaC") -> extractFlacPicture(bytes)
      bytes.size >= 12 && bytes.asciiEquals(4, "ftyp") -> extractMp4Covr(bytes)
      else -> null
    }
  }

  /** Returns bit depth (16/24/32) when detectably present in FLAC, ALAC, or WAV headers. */
  fun detectBitDepth(bytes: ByteArray): Int {
    if (bytes.size < 42) return 0
    if (bytes.asciiEquals(0, "fLaC")) {
      val blockType = bytes[4].toInt() and 0x7F
      if (blockType == 0 && bytes.size >= 26) {
        val b12 = bytes[20].toInt() and 0xFF
        val b13 = bytes[21].toInt() and 0xFF
        return (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
      }
    }
    if (bytes.asciiEquals(0, "RIFF") && bytes.asciiEquals(8, "WAVE")) {
      val fmtIdx = bytes.indexOfAscii("fmt ")
      if (fmtIdx != -1 && fmtIdx + 24 <= bytes.size) {
        return ByteBuffer.wrap(bytes, fmtIdx + 22, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
      }
    }
    if (bytes.size >= 12 && bytes.asciiEquals(4, "ftyp")) {
      val alacIdx = bytes.indexOfAscii("alac")
      if (alacIdx != -1) {
        // Look for the 24-byte `alac` config payload (4 bytes version/flags + frameLength + compatibleVersion + bitDepth)
        val cfgIdx = bytes.indexOfAsciiFrom("alac", alacIdx + 4)
        if (cfgIdx != -1 && cfgIdx + 14 < bytes.size) {
          val depth = bytes[cfgIdx + 13].toInt() and 0xFF
          if (depth in intArrayOf(16, 20, 24, 32)) return depth
        }
      }
    }
    return 0
  }

  private fun parseFlac(fileName: String, bytes: ByteArray, totalSize: Long): StreamAnalysisReport {
    var sr = 44100
    var channels = 2
    var bitDepth = 16
    var totalSamples = 0L
    if (bytes.size >= 42 && (bytes[4].toInt() and 0x7F) == 0) {
      // STREAMINFO payload begins at byte 8 (34 bytes)
      val p = 8
      val b10 = bytes[p + 10].toLong() and 0xFF
      val b11 = bytes[p + 11].toLong() and 0xFF
      val b12 = bytes[p + 12].toLong() and 0xFF
      val b13 = bytes[p + 13].toLong() and 0xFF
      val b14 = bytes[p + 14].toLong() and 0xFF
      val b15 = bytes[p + 15].toLong() and 0xFF
      val b16 = bytes[p + 16].toLong() and 0xFF
      val b17 = bytes[p + 17].toLong() and 0xFF
      val parsedSr = ((b10 shl 12) or (b11 shl 4) or (b12 ushr 4)).toInt()
      if (parsedSr in 8000..384000) sr = parsedSr
      channels = (((b12 ushr 1) and 0x07).toInt() + 1).coerceIn(1, 8)
      bitDepth = ((((b12 and 0x01) shl 4) or (b13 ushr 4)).toInt() + 1).coerceIn(8, 32)
      totalSamples = ((b13 and 0x0F) shl 32) or (b14 shl 24) or (b15 shl 16) or (b16 shl 8) or b17
    }
    val durationMs = if (totalSamples > 0L && sr > 0) (totalSamples * 1000L) / sr else 0L
    val bitrateKbps =
      if (durationMs > 0L) ((totalSize * 8.0) / (durationMs / 1000.0) / 1000.0).roundToLong().toInt()
      else 0
    val chLabel = channelLabel(channels)
    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = "FLAC",
      codecDetected = "FLAC ($bitDepth-bit Lossless)",
      isEac3JocDetected = false,
      isAtmosMetadataPresent = false,
      sampleRateHz = sr,
      bitrateKbps = bitrateKbps,
      channelConfigLabel = chLabel,
      bsid = 0,
      lfeOn = channels >= 6,
      syncFramesScanned = 1,
      emdfPacketsFound = 0,
      jocPacketsFound = 0,
      oamdPacketsFound = 0,
      dialnormDb = -18,
      durationMs = durationMs,
      fileSizeBytes = totalSize,
      diagnosticNotes = "FLAC sin pérdida ($bitDepth-bit, $sr Hz, $chLabel). Decodificación nativa vía FFmpeg/Media3 y etapa HRTF binaural.",
    )
  }

  private fun parseOggOpus(fileName: String, bytes: ByteArray, totalSize: Long): StreamAnalysisReport {
    val idx = bytes.indexOfAscii("OpusHead")
    var channels = 2
    var inputSr = 48000
    if (idx != -1 && idx + 19 <= bytes.size) {
      channels = (bytes[idx + 9].toInt() and 0xFF).coerceIn(1, 8)
      val rawSr = ByteBuffer.wrap(bytes, idx + 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
      if (rawSr in 8000..192000) inputSr = rawSr
    }
    val chLabel = channelLabel(channels)
    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = "Ogg / Opus",
      codecDetected = "Opus",
      isEac3JocDetected = false,
      isAtmosMetadataPresent = false,
      sampleRateHz = 48000, // Opus internal clock is always 48 kHz
      bitrateKbps = 0,
      channelConfigLabel = chLabel,
      bsid = 0,
      lfeOn = channels >= 6,
      syncFramesScanned = 1,
      emdfPacketsFound = 0,
      jocPacketsFound = 0,
      oamdPacketsFound = 0,
      dialnormDb = -18,
      durationMs = 0L,
      fileSizeBytes = totalSize,
      diagnosticNotes = "Stream Opus detectado (reloj interno 48 kHz, fuente $inputSr Hz, $chLabel). Decodificación vía FFmpeg/Media3.",
    )
  }

  private fun parseOggVorbis(fileName: String, bytes: ByteArray, totalSize: Long): StreamAnalysisReport {
    val sig = byteArrayOf(0x01, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
    val idx = bytes.indexOfBytes(sig)
    var channels = 2
    var sr = 44100
    var bitrateKbps = 0
    if (idx != -1 && idx + 28 <= bytes.size) {
      channels = (bytes[idx + 11].toInt() and 0xFF).coerceIn(1, 8)
      val parsedSr = ByteBuffer.wrap(bytes, idx + 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
      if (parsedSr in 8000..192000) sr = parsedSr
      val nominalBps = ByteBuffer.wrap(bytes, idx + 20, 4).order(ByteOrder.LITTLE_ENDIAN).int
      if (nominalBps in 16_000..1_000_000) bitrateKbps = nominalBps / 1000
    }
    val chLabel = channelLabel(channels)
    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = "Ogg",
      codecDetected = "Ogg Vorbis",
      isEac3JocDetected = false,
      isAtmosMetadataPresent = false,
      sampleRateHz = sr,
      bitrateKbps = bitrateKbps,
      channelConfigLabel = chLabel,
      bsid = 0,
      lfeOn = channels >= 6,
      syncFramesScanned = 1,
      emdfPacketsFound = 0,
      jocPacketsFound = 0,
      oamdPacketsFound = 0,
      dialnormDb = -18,
      durationMs = 0L,
      fileSizeBytes = totalSize,
      diagnosticNotes = "Ogg Vorbis detectado ($sr Hz, $chLabel). Reproducido con motor FFmpeg/Media3 y HRTF binaural.",
    )
  }

  private fun parseIsoBmffStandard(fileName: String, bytes: ByteArray, totalSize: Long): StreamAnalysisReport? {
    // Let Eac3JocBitstreamParser handle Dolby E-AC-3 / AC-3 MP4 files first
    if (bytes.containsAscii("ec-3") || bytes.containsAscii("dec3") || bytes.containsAscii("ac-3") || bytes.containsAscii("dac3")) {
      return null
    }
    if (bytes.containsAscii("alac")) {
      var bitDepth = detectBitDepth(bytes)
      if (bitDepth == 0) bitDepth = 16
      var sr = 44100
      var channels = 2
      val alacIdx = bytes.indexOfAscii("alac")
      val cfgIdx = if (alacIdx != -1) bytes.indexOfAsciiFrom("alac", alacIdx + 4) else -1
      if (cfgIdx != -1 && cfgIdx + 32 <= bytes.size) {
        val ch = bytes[cfgIdx + 17].toInt() and 0xFF
        if (ch in 1..8) channels = ch
        val rate = ByteBuffer.wrap(bytes, cfgIdx + 28, 4).order(ByteOrder.BIG_ENDIAN).int
        if (rate in 8000..384000) sr = rate
      }
      val chLabel = channelLabel(channels)
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "ISO-BMFF (M4A)",
        codecDetected = "ALAC ($bitDepth-bit Lossless)",
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = sr,
        bitrateKbps = 0,
        channelConfigLabel = chLabel,
        bsid = 0,
        lfeOn = channels >= 6,
        syncFramesScanned = 1,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -18,
        durationMs = 0L,
        fileSizeBytes = totalSize,
        diagnosticNotes = "Apple Lossless (ALAC, $bitDepth-bit, $sr Hz, $chLabel). Decodificado por FFmpeg/Media3.",
      )
    }

    if (bytes.containsAscii("Opus") || bytes.containsAscii("dOps")) {
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "ISO-BMFF (MP4/M4A)",
        codecDetected = "Opus",
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = 48000,
        bitrateKbps = 0,
        channelConfigLabel = "2.0",
        bsid = 0,
        lfeOn = false,
        syncFramesScanned = 1,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -18,
        durationMs = 0L,
        fileSizeBytes = totalSize,
        diagnosticNotes = "Pista Opus en contenedor MP4/M4A. Decodificada por FFmpeg/Media3.",
      )
    }

    if (bytes.containsAscii("fLaC") || bytes.containsAscii("dfLa")) {
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "ISO-BMFF (MP4/M4A)",
        codecDetected = "FLAC (MP4 Lossless)",
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = 48000,
        bitrateKbps = 0,
        channelConfigLabel = "2.0",
        bsid = 0,
        lfeOn = false,
        syncFramesScanned = 1,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -18,
        durationMs = 0L,
        fileSizeBytes = totalSize,
        diagnosticNotes = "FLAC encapsulado en MP4/M4A. Decodificado por FFmpeg/Media3.",
      )
    }

    if (bytes.containsAscii("mp4a") || bytes.containsAscii("esds")) {
      val (codecLabel, sr, channels) = parseMp4aEsds(bytes)
      val chLabel = channelLabel(channels)
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "ISO-BMFF (M4A)",
        codecDetected = codecLabel,
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = sr,
        bitrateKbps = 0,
        channelConfigLabel = chLabel,
        bsid = 0,
        lfeOn = channels >= 6,
        syncFramesScanned = 1,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -18,
        durationMs = 0L,
        fileSizeBytes = totalSize,
        diagnosticNotes = "$codecLabel detectado ($sr Hz, $chLabel). Decodificado por FFmpeg/Media3 y etapa binaural HRTF.",
      )
    }

    return null
  }

  /** Reads `esds` AudioSpecificConfig to distinguish AAC-LC (AOT=2), HE-AAC/SBR (AOT=5), and HE-AACv2/PS (AOT=29). */
  private fun parseMp4aEsds(bytes: ByteArray): Triple<String, Int, Int> {
    var codec = "AAC-LC"
    var sr = 44100
    var channels = 2
    val esdsIdx = bytes.indexOfAscii("esds")
    if (esdsIdx != -1) {
      val end = (esdsIdx + 96).coerceAtMost(bytes.size - 2)
      var p = esdsIdx + 8
      while (p < end) {
        if ((bytes[p].toInt() and 0xFF) == 0x05) { // DecoderSpecificInfoTag
          var q = p + 1
          // Skip expandable descriptor length bytes (0x80..0xFE)
          while (q < end && (bytes[q].toInt() and 0x80) != 0) q++
          q++ // consume last length byte
          if (q + 2 <= bytes.size) {
            val b0 = bytes[q].toInt() and 0xFF
            val b1 = bytes[q + 1].toInt() and 0xFF
            val aot = b0 ushr 3
            val freqIdx = ((b0 and 0x07) shl 1) or (b1 ushr 7)
            val chCfg = (b1 ushr 3) and 0x0F
            if (freqIdx in ADTS_SR.indices) sr = ADTS_SR[freqIdx]
            if (chCfg in 1..7) channels = if (chCfg == 7) 8 else chCfg
            codec =
              when (aot) {
                5 -> "HE-AAC (SBR)"
                29 -> "HE-AACv2 (PS)"
                2 -> "AAC-LC"
                else -> "AAC (AOT $aot)"
              }
            break
          }
        }
        p++
      }
    }
    return Triple(codec, sr, channels)
  }

  private fun parseMp3(fileName: String, bytes: ByteArray, startOffset: Int, totalSize: Long): StreamAnalysisReport? {
    var pos = startOffset.coerceAtLeast(0)
    val limit = (pos + 16384).coerceAtMost(bytes.size - 4)
    while (pos <= limit) {
      val b0 = bytes[pos].toInt() and 0xFF
      val b1 = bytes[pos + 1].toInt() and 0xFF
      if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
        val verBits = (b1 ushr 3) and 0x03 // 3=MPEG1, 2=MPEG2, 0=MPEG2.5
        val layerBits = (b1 ushr 1) and 0x03 // 1=Layer III
        val b2 = bytes[pos + 2].toInt() and 0xFF
        val brIdx = (b2 ushr 4) and 0x0F
        val srIdx = (b2 ushr 2) and 0x03
        val b3 = bytes[pos + 3].toInt() and 0xFF
        val mode = (b3 ushr 6) and 0x03
        if (verBits != 1 && layerBits == 1 && brIdx in 1..14 && srIdx in 0..2) {
          val sr =
            when (verBits) {
              3 -> MP3_SR_MPEG1[srIdx]
              2 -> MP3_SR_MPEG2[srIdx]
              else -> MP3_SR_MPEG25[srIdx]
            }
          val br = if (verBits == 3) MP3_BR_V1_L3[brIdx] else MP3_BR_V2_L3[brIdx]
          val ch = if (mode == 3) 1 else 2
          val chMode =
            when (mode) {
              0 -> "2.0 Stereo"
              1 -> "2.0 Joint Stereo"
              2 -> "1+1 Dual"
              else -> "1.0 Mono"
            }
          val durationMs = if (br > 0) ((totalSize - startOffset).coerceAtLeast(0L) * 8L) / br else 0L
          return StreamAnalysisReport(
            fileName = fileName,
            containerFormat = "MP3",
            codecDetected = "MP3 (MPEG Layer III)",
            isEac3JocDetected = false,
            isAtmosMetadataPresent = false,
            sampleRateHz = sr,
            bitrateKbps = br,
            channelConfigLabel = if (ch == 1) "1.0 Mono" else "2.0 Stereo",
            bsid = 0,
            lfeOn = false,
            syncFramesScanned = 1,
            emdfPacketsFound = 0,
            jocPacketsFound = 0,
            oamdPacketsFound = 0,
            dialnormDb = -18,
            durationMs = durationMs,
            fileSizeBytes = totalSize,
            diagnosticNotes = "MP3 detectado ($br kbps, $sr Hz, $chMode). Decodificado por FFmpeg/Media3.",
          )
        }
      }
      pos++
    }
    return null
  }

  private fun parseAdtsAac(fileName: String, bytes: ByteArray, startOffset: Int, totalSize: Long): StreamAnalysisReport? {
    var pos = startOffset.coerceAtLeast(0)
    val limit = (pos + 4096).coerceAtMost(bytes.size - 7)
    while (pos <= limit) {
      val b0 = bytes[pos].toInt() and 0xFF
      val b1 = bytes[pos + 1].toInt() and 0xFF
      val layer = (b1 ushr 1) and 0x03
      if (b0 == 0xFF && (b1 and 0xF0) == 0xF0 && layer == 0) {
        val b2 = bytes[pos + 2].toInt() and 0xFF
        val b3 = bytes[pos + 3].toInt() and 0xFF
        val profile = (b2 ushr 6) and 0x03 // 1 = AAC-LC
        val freqIdx = (b2 ushr 2) and 0x0F
        val chCfg = ((b2 and 0x01) shl 2) or (b3 ushr 6)
        if (freqIdx in ADTS_SR.indices && chCfg in 1..7) {
          val sr = ADTS_SR[freqIdx]
          val chLabel = channelLabel(if (chCfg == 7) 8 else chCfg)
          val codec = if (profile == 1) "AAC-LC (ADTS)" else "AAC (ADTS)"
          return StreamAnalysisReport(
            fileName = fileName,
            containerFormat = "ADTS",
            codecDetected = codec,
            isEac3JocDetected = false,
            isAtmosMetadataPresent = false,
            sampleRateHz = sr,
            bitrateKbps = 0,
            channelConfigLabel = chLabel,
            bsid = 0,
            lfeOn = chCfg >= 6,
            syncFramesScanned = 1,
            emdfPacketsFound = 0,
            jocPacketsFound = 0,
            oamdPacketsFound = 0,
            dialnormDb = -18,
            durationMs = 0L,
            fileSizeBytes = totalSize,
            diagnosticNotes = "$codec detectado ($sr Hz, $chLabel). Decodificado por FFmpeg/Media3.",
          )
        }
      }
      pos++
    }
    return null
  }

  private fun skipId3v2Offset(bytes: ByteArray): Int {
    if (bytes.size >= 10 && bytes.asciiEquals(0, "ID3")) {
      val sz =
        ((bytes[6].toInt() and 0x7F) shl 21) or
          ((bytes[7].toInt() and 0x7F) shl 14) or
          ((bytes[8].toInt() and 0x7F) shl 7) or
          (bytes[9].toInt() and 0x7F)
      return (10 + sz).coerceIn(0, bytes.size)
    }
    return 0
  }

  private fun extractId3v2Apic(bytes: ByteArray): ByteArray? {
    val end = skipId3v2Offset(bytes).coerceAtMost(bytes.size)
    if (end <= 10) return null
    val ver = bytes[3].toInt() and 0xFF
    var pos = 10
    while (pos + 10 < end) {
      val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
      if (id[0] == '\u0000') break
      val frameSize =
        if (ver == 4) {
          ((bytes[pos + 4].toInt() and 0x7F) shl 21) or
            ((bytes[pos + 5].toInt() and 0x7F) shl 14) or
            ((bytes[pos + 6].toInt() and 0x7F) shl 7) or
            (bytes[pos + 7].toInt() and 0x7F)
        } else {
          ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).int
        }
      if (frameSize <= 0 || pos + 10 + frameSize > end) break
      if (id == "APIC") {
        val bodyStart = pos + 10
        val bodyEnd = bodyStart + frameSize
        var p = bodyStart + 1 // skip text encoding
        while (p < bodyEnd && bytes[p] != 0.toByte()) p++ // skip mime
        p += 2 // skip null + picture type
        // skip description (null terminated; UTF-16 has double zero)
        val enc = bytes[bodyStart].toInt() and 0xFF
        if (enc == 1 || enc == 2) {
          while (p + 1 < bodyEnd && !(bytes[p] == 0.toByte() && bytes[p + 1] == 0.toByte())) p += 2
          p += 2
        } else {
          while (p < bodyEnd && bytes[p] != 0.toByte()) p++
          p++
        }
        if (p < bodyEnd) return bytes.copyOfRange(p, bodyEnd)
      }
      pos += 10 + frameSize
    }
    return null
  }

  private fun extractFlacPicture(bytes: ByteArray): ByteArray? {
    var pos = 4
    while (pos + 4 <= bytes.size) {
      val header = bytes[pos].toInt() and 0xFF
      val isLast = (header and 0x80) != 0
      val type = header and 0x7F
      val len =
        ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
          ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
          (bytes[pos + 3].toInt() and 0xFF)
      val bodyStart = pos + 4
      val bodyEnd = bodyStart + len
      if (len <= 0 || bodyEnd > bytes.size) break
      if (type == 6 && len > 32) { // METADATA_BLOCK_PICTURE
        val bb = ByteBuffer.wrap(bytes, bodyStart, len).order(ByteOrder.BIG_ENDIAN)
        bb.int // picture type
        val mimeLen = bb.int
        if (mimeLen in 0..256 && bb.remaining() >= mimeLen + 4) {
          bb.position(bb.position() + mimeLen)
          val descLen = bb.int
          if (descLen in 0..1024 && bb.remaining() >= descLen + 20) {
            bb.position(bb.position() + descLen + 16) // skip w, h, depth, colors
            val imgLen = bb.int
            if (imgLen > 0 && imgLen <= bb.remaining()) {
              return bytes.copyOfRange(bb.position(), bb.position() + imgLen)
            }
          }
        }
      }
      if (isLast) break
      pos = bodyEnd
    }
    return null
  }

  private fun extractMp4Covr(bytes: ByteArray): ByteArray? {
    val covrIdx = bytes.indexOfAscii("covr")
    if (covrIdx == -1 || covrIdx + 24 > bytes.size) return null
    val dataIdx = bytes.indexOfAsciiFrom("data", covrIdx + 4)
    if (dataIdx == -1 || dataIdx < 4 || dataIdx + 12 > bytes.size) return null
    val boxSize = ByteBuffer.wrap(bytes, dataIdx - 4, 4).order(ByteOrder.BIG_ENDIAN).int
    val imgStart = dataIdx + 12 // type(4) + ver/flags(4) + locale(4)
    val imgEnd = dataIdx - 4 + boxSize
    if (boxSize > 16 && imgStart < imgEnd && imgEnd <= bytes.size) {
      return bytes.copyOfRange(imgStart, imgEnd)
    }
    return null
  }

  private fun channelLabel(channels: Int): String =
    when (channels) {
      1 -> "1.0 Mono"
      2 -> "2.0 Stereo"
      6 -> "5.1 Surround"
      8 -> "7.1 Surround"
      else -> "${channels}ch"
    }

  private fun ByteArray.asciiEquals(offset: Int, text: String): Boolean {
    if (offset < 0 || offset + text.length > size) return false
    for (i in text.indices) {
      if ((this[offset + i].toInt() and 0xFF) != text[i].code) return false
    }
    return true
  }

  private fun ByteArray.indexOfAscii(text: String): Int = indexOfAsciiFrom(text, 0)

  private fun ByteArray.indexOfAsciiFrom(text: String, startIndex: Int): Int {
    val max = size - text.length
    outer@ for (i in startIndex.coerceAtLeast(0)..max) {
      for (j in text.indices) {
        if ((this[i + j].toInt() and 0xFF) != text[j].code) continue@outer
      }
      return i
    }
    return -1
  }

  private fun ByteArray.containsAscii(text: String): Boolean = indexOfAscii(text) != -1

  private fun ByteArray.indexOfBytes(pattern: ByteArray): Int {
    val max = size - pattern.size
    outer@ for (i in 0..max) {
      for (j in pattern.indices) {
        if (this[i + j] != pattern[j]) continue@outer
      }
      return i
    }
    return -1
  }

  private fun ByteArray.containsBytes(pattern: ByteArray): Boolean = indexOfBytes(pattern) != -1
}
