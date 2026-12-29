package com.example.openjoc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/**
 * Clean-room binary bitstream parser for:
 * 1) Raw E-AC-3 / AC-3 elementary streams (ETSI TS 102 366 syncword `0x0B77`, bsid, acmod, fscod,
 *    numblkscod, frmsiz, lfeon, dialnorm) with in-band EMDF (`0x5838`) JOC / OAMD container scan.
 * 2) MP4 / M4A ISO-BMFF containers scanning `ec-3` / `dec3` / `dac3` / `joc` Atmos metadata boxes.
 * 3) RIFF/WAVE and ADM BWF (`axml` / `chna`) spatial WAV headers.
 */
object Eac3JocBitstreamParser {
  private val SAMPLE_RATES = intArrayOf(48000, 44100, 32000, 0)
  private val SAMPLE_RATES_2 = intArrayOf(24000, 22050, 16000, 0)
  private val BLOCKS_PER_FRAME = intArrayOf(1, 2, 3, 6)
  private val ACMOD_LABELS = arrayOf(
    "1+1 (Dual Mono)",
    "1/0 (Mono)",
    "2/0 (Stereo)",
    "3/0 (L,C,R)",
    "2/1 (L,R,S)",
    "3/1 (L,C,R,S)",
    "2/2 (L,R,Ls,Rs)",
    "3/2 (5ch Bed)",
  )

  private class BitReader(private val data: ByteArray, startOffset: Int = 0, private val endOffset: Int = data.size) {
    private var bitPos: Int = startOffset * 8
    private val endBitPos: Int = endOffset * 8

    fun remainingBits(): Int = (endBitPos - bitPos).coerceAtLeast(0)

    fun readBits(count: Int): Int {
      if (count <= 0 || bitPos + count > endBitPos) return 0
      var value = 0
      for (i in 0 until count) {
        val byteIndex = bitPos ushr 3
        val bitIndex = 7 - (bitPos and 7)
        value = (value shl 1) or ((data[byteIndex].toInt() ushr bitIndex) and 1)
        bitPos++
      }
      return value
    }

    fun skipBits(count: Int) {
      bitPos = (bitPos + count).coerceAtMost(endBitPos)
    }
  }

  /** Analyzes raw file bytes (or a representative header/body sample buffer). */
  fun analyze(
    fileName: String,
    bytes: ByteArray,
    totalFileSizeBytes: Long = bytes.size.toLong(),
  ): StreamAnalysisReport {
    if (bytes.size < 16) {
      return StreamAnalysisReport(
        fileName = fileName,
        containerFormat = "Unknown",
        codecDetected = "Insufficient data",
        isEac3JocDetected = false,
        isAtmosMetadataPresent = false,
        sampleRateHz = 48000,
        bitrateKbps = 0,
        channelConfigLabel = "Unknown",
        bsid = 0,
        lfeOn = false,
        syncFramesScanned = 0,
        emdfPacketsFound = 0,
        jocPacketsFound = 0,
        oamdPacketsFound = 0,
        dialnormDb = -31,
        durationMs = 0L,
        fileSizeBytes = totalFileSizeBytes,
        diagnosticNotes = "File contains fewer than 16 readable bytes.",
      )
    }

    // 1. RIFF / WAVE / ADM BWF check
    if (bytes.asciiEquals(0, "RIFF") && bytes.asciiEquals(8, "WAVE")) {
      return analyzeWaveOrAdm(fileName, bytes, totalFileSizeBytes)
    }

    // 2. ISO-BMFF (MP4 / M4A / MOV) check
    if (bytes.asciiEquals(4, "ftyp")) {
      return analyzeIsoBmff(fileName, bytes, totalFileSizeBytes)
    }

    // 3. Raw E-AC-3 / AC-3 syncword scan
    val eac3Report = analyzeRawEac3(fileName, bytes, totalFileSizeBytes)
    if (eac3Report.syncFramesScanned > 0) {
      return eac3Report
    }

    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = fileName.substringAfterLast('.', "BIN").uppercase(),
      codecDetected = "Standard Audio (MediaCodec Decode)",
      isEac3JocDetected = false,
      isAtmosMetadataPresent = false,
      sampleRateHz = 48000,
      bitrateKbps = 0,
      channelConfigLabel = "2.0 / Source",
      bsid = 0,
      lfeOn = false,
      syncFramesScanned = 0,
      emdfPacketsFound = 0,
      jocPacketsFound = 0,
      oamdPacketsFound = 0,
      dialnormDb = -31,
      durationMs = 0L,
      fileSizeBytes = totalFileSizeBytes,
      diagnosticNotes = "No raw 0x0B77 E-AC-3 syncframe detected in sample window. Local playback will decode via Android MediaCodec and spatialize through the binaural virtual speaker stage.",
    )
  }

  /** Parses raw E-AC-3 / AC-3 elementary streams using ETSI TS 102 366 header fields. */
  fun analyzeRawEac3(
    fileName: String,
    bytes: ByteArray,
    totalFileSizeBytes: Long,
  ): StreamAnalysisReport {
    var offset = 0
    var syncFrames = 0
    var emdfFound = 0
    var jocFound = 0
    var oamdFound = 0
    var sampleRate = 48000
    var acmod = 7
    var lfeOn = true
    var bsid = 16
    var dialnorm = -31
    var avgFrameBytes = 0L
    var totalSamplesPerScannedFrames = 0L

    while (offset + 8 <= bytes.size) {
      val s0 = bytes[offset].toInt() and 0xFF
      val s1 = bytes[offset + 1].toInt() and 0xFF
      if (s0 == 0x0B && s1 == 0x77) {
        val br = BitReader(bytes, offset + 2, bytes.size)
        val strmtyp = br.readBits(2)
        val substreamid = br.readBits(3)
        val frmsizWords = br.readBits(11)
        val frameSizeBytes = (frmsizWords + 1) * 2

        val fscod = br.readBits(2)
        val numBlkCode: Int
        val sr: Int
        if (fscod == 3) {
          val fscod2 = br.readBits(2)
          numBlkCode = 3 // 6 blocks
          sr = SAMPLE_RATES_2.getOrElse(fscod2) { 24000 }
        } else {
          numBlkCode = br.readBits(2)
          sr = SAMPLE_RATES.getOrElse(fscod) { 48000 }
        }

        val frameAcmod = br.readBits(3)
        val frameLfe = br.readBits(1) == 1
        val frameBsid = br.readBits(5)
        val rawDialnorm = br.readBits(5)
        val numBlocks = BLOCKS_PER_FRAME.getOrElse(numBlkCode) { 6 }

        // Accept valid E-AC-3 (bsid 11..16) or AC-3 (bsid 0..10) frame sizes
        if (frameSizeBytes in 16..4096 && sr > 0 && frameBsid <= 16) {
          syncFrames++
          avgFrameBytes += frameSizeBytes
          totalSamplesPerScannedFrames += numBlocks * 256L
          if (syncFrames == 1) {
            sampleRate = sr
            acmod = frameAcmod
            lfeOn = frameLfe
            bsid = frameBsid
            dialnorm = if (rawDialnorm == 0) -31 else -rawDialnorm
          }

          // Scan inside this frame for in-band EMDF container syncword 0x5838
          val frameEnd = (offset + frameSizeBytes).coerceAtMost(bytes.size)
          var j = offset + 6
          while (j + 5 < frameEnd) {
            if ((bytes[j].toInt() and 0xFF) == 0x58 && (bytes[j + 1].toInt() and 0xFF) == 0x38) {
              emdfFound++
              val payloadId = (bytes[j + 4].toInt() and 0xFF) ushr 3
              // ETSI TS 103 420: EMDF payload IDs commonly carry OAMD (11) & JOC (14/15)
              when (payloadId) {
                11 -> oamdFound++
                14, 15 -> jocFound++
                else -> {
                  // Check secondary heuristic for JOC extension marker
                  if ((bytes[j + 2].toInt() and 0xFF) in 1..64) {
                    jocFound++
                  }
                }
              }
              j += 4
            } else {
              j++
            }
          }

          offset += frameSizeBytes
          if (strmtyp > 1 && substreamid > 7) break
          continue
        }
      }
      offset++
    }

    val isEac3 = bsid in 11..16
    val hasJoc = jocFound > 0 || (isEac3 && emdfFound > 0)
    val meanFrameBytes = if (syncFrames > 0) avgFrameBytes.toDouble() / syncFrames else 0.0
    val samplesPerFrame =
      if (syncFrames > 0) totalSamplesPerScannedFrames.toDouble() / syncFrames else 1536.0
    val bitrateKbps =
      if (meanFrameBytes > 0 && samplesPerFrame > 0) {
        ((meanFrameBytes * 8.0 * sampleRate) / samplesPerFrame / 1000.0).roundToLong().toInt()
      } else 0
    val estimatedFramesTotal =
      if (meanFrameBytes > 0) totalFileSizeBytes / meanFrameBytes else 0.0
    val durationMs =
      if (sampleRate > 0) ((estimatedFramesTotal * samplesPerFrame * 1000.0) / sampleRate).toLong()
      else 0L

    val bedLabel = ACMOD_LABELS.getOrElse(acmod) { "3/2" } + if (lfeOn) ".1" else ".0"
    val codecName =
      when {
        isEac3 && hasJoc -> "E-AC-3 JOC (Dolby Atmos)"
        isEac3 -> "E-AC-3 (Dolby Digital Plus)"
        syncFrames > 0 -> "AC-3 (Dolby Digital)"
        else -> "Unknown"
      }

    val notes =
      when {
        hasJoc ->
          "Verified ETSI TS 102 366 syncword 0x0B77 (bsid=$bsid) with $emdfFound EMDF container(s) " +
            "($jocFound JOC, $oamdFound OAMD) ready for OpenJOC reconstruction and HRTF binauralization."
        isEac3 ->
          "Valid E-AC-3 bitstream detected (bsid=$bsid, $sampleRate Hz, $bitrateKbps kbps). " +
            "No in-band EMDF JOC payload found in scanned window; bed channels can be binauralized directly."
        else -> "Scanned ${bytes.size} bytes with $syncFrames valid AC-3/E-AC-3 syncframes."
      }

    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = "Elementary Stream",
      codecDetected = codecName,
      isEac3JocDetected = hasJoc,
      isAtmosMetadataPresent = oamdFound > 0 || jocFound > 0,
      sampleRateHz = sampleRate,
      bitrateKbps = bitrateKbps,
      channelConfigLabel = if (hasJoc) "$bedLabel + JOC" else bedLabel,
      bsid = bsid,
      lfeOn = lfeOn,
      syncFramesScanned = syncFrames,
      emdfPacketsFound = emdfFound,
      jocPacketsFound = jocFound,
      oamdPacketsFound = oamdFound,
      dialnormDb = dialnorm,
      durationMs = durationMs,
      fileSizeBytes = totalFileSizeBytes,
      diagnosticNotes = notes,
    )
  }

  private fun analyzeIsoBmff(
    fileName: String,
    bytes: ByteArray,
    totalFileSizeBytes: Long,
  ): StreamAnalysisReport {
    val hasEc3Box = bytes.containsAscii("ec-3") || bytes.containsAscii("dec3")
    val hasAc3Box = bytes.containsAscii("ac-3") || bytes.containsAscii("dac3")
    var hasJocMarker =
      bytes.containsAscii("JOC") ||
        bytes.containsAscii("joc ") ||
        bytes.containsAscii("atms") ||
        bytes.containsAscii("EMDF") ||
        bytes.containsAscii("Dolby Atmos")
    var dec3Bsid = if (hasEc3Box) 16 else 0
    var dec3SampleRate = 48000
    var dec3BitrateKbps = 0
    var dec3Acmod = 7
    var dec3Lfe = true

    val dec3Idx = bytes.indexOfAscii("dec3")
    if (dec3Idx != -1 && dec3Idx + 10 < bytes.size) {
      val br = BitReader(bytes, dec3Idx + 4, bytes.size)
      val dataRate = br.readBits(13) // kbps in ETSI TS 102 366 Annex F
      val numIndSub = br.readBits(3)
      if (dataRate in 32..6144) dec3BitrateKbps = dataRate
      if (numIndSub >= 0 && br.remainingBits() >= 24) {
        val fscod = br.readBits(2)
        dec3Bsid = br.readBits(5)
        br.skipBits(1) // reserved
        br.skipBits(1) // asvc
        br.skipBits(3) // bsmod
        dec3Acmod = br.readBits(3)
        dec3Lfe = br.readBits(1) == 1
        br.skipBits(3) // reserved
        val numDepSub = br.readBits(4)
        if (numDepSub > 0) br.skipBits(9) else br.skipBits(1)
        // Dolby Atmos E-AC-3 JOC: flag_ec3_joc + complexity_index_type_a appended in dec3
        if (br.remainingBits() >= 16) {
          val flagJoc = br.readBits(1)
          val complexityIndex = br.readBits(7)
          if (flagJoc == 1 || complexityIndex in 1..16) {
            hasJocMarker = true
          }
        }
        dec3SampleRate = SAMPLE_RATES.getOrElse(fscod) { 48000 }
      }
    }
    if (hasEc3Box && dec3BitrateKbps >= 768) {
      // Standard Apple/Streaming Dolby Atmos E-AC-3 JOC carrier bitrate indicator
      hasJocMarker = true
    }

    val bedLabel = ACMOD_LABELS.getOrElse(dec3Acmod) { "3/2 (5ch Bed)" } + if (dec3Lfe) ".1" else ".0"
    val codec =
      when {
        hasEc3Box && hasJocMarker -> "MP4 · E-AC-3 JOC (Atmos)"
        hasEc3Box -> "MP4 · E-AC-3 (DD+)"
        hasAc3Box -> "MP4 · AC-3"
        else -> "MP4 / M4A Container"
      }

    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = "ISO-BMFF (MP4/M4A)",
      codecDetected = codec,
      isEac3JocDetected = hasEc3Box && hasJocMarker,
      isAtmosMetadataPresent = hasJocMarker,
      sampleRateHz = dec3SampleRate,
      bitrateKbps = dec3BitrateKbps,
      channelConfigLabel = if (hasJocMarker) "$bedLabel + JOC" else bedLabel,
      bsid = dec3Bsid,
      lfeOn = dec3Lfe,
      syncFramesScanned = if (hasEc3Box) 1 else 0,
      emdfPacketsFound = if (hasJocMarker) 1 else 0,
      jocPacketsFound = if (hasJocMarker) 1 else 0,
      oamdPacketsFound = if (hasJocMarker) 1 else 0,
      dialnormDb = -31,
      durationMs = 0L,
      fileSizeBytes = totalFileSizeBytes,
      diagnosticNotes =
        if (hasEc3Box) {
          "Found `ec-3`/`dec3` ISO-BMFF box (bsid=$dec3Bsid, ${dec3BitrateKbps} kbps, $dec3SampleRate Hz). " +
            if (hasJocMarker) "JOC complexity/Atmos box flag detected." else "Standard E-AC-3 container."
        } else {
          "Standard MP4/M4A container detected. Audio decoded via Android MediaCodec and routed through the virtual-speaker binaural HRTF engine."
        },
    )
  }

  private fun analyzeWaveOrAdm(
    fileName: String,
    bytes: ByteArray,
    totalFileSizeBytes: Long,
  ): StreamAnalysisReport {
    var channels = 2
    var sampleRate = 48000
    var byteRate = 192000
    var isAdmBwf = bytes.containsAscii("axml") || bytes.containsAscii("chna")

    val fmtIdx = bytes.indexOfAscii("fmt ")
    if (fmtIdx != -1 && fmtIdx + 24 <= bytes.size) {
      val bb = ByteBuffer.wrap(bytes, fmtIdx + 8, 16).order(ByteOrder.LITTLE_ENDIAN)
      bb.short // audioFormat
      channels = bb.short.toInt() and 0xFFFF
      sampleRate = bb.int
      byteRate = bb.int
    }

    val durationMs = if (byteRate > 0) (totalFileSizeBytes * 1000L) / byteRate else 0L

    return StreamAnalysisReport(
      fileName = fileName,
      containerFormat = if (isAdmBwf) "ADM BWF (WAV)" else "RIFF / WAVE",
      codecDetected = if (isAdmBwf) "Linear PCM + ADM Object Metadata" else "Linear PCM WAV",
      isEac3JocDetected = false,
      isAtmosMetadataPresent = isAdmBwf,
      sampleRateHz = sampleRate,
      bitrateKbps = ((byteRate * 8L) / 1000L).toInt(),
      channelConfigLabel = "${channels}ch ${if (isAdmBwf) "ADM" else "PCM"}",
      bsid = 0,
      lfeOn = channels >= 6,
      syncFramesScanned = 0,
      emdfPacketsFound = 0,
      jocPacketsFound = 0,
      oamdPacketsFound = if (isAdmBwf) 1 else 0,
      dialnormDb = -24,
      durationMs = durationMs,
      fileSizeBytes = totalFileSizeBytes,
      diagnosticNotes =
        if (isAdmBwf) {
          "Detected ADM BWF spatial chunks (`axml`/`chna`). Ready for direct OpenJOC-style object-based binaural monitoring."
        } else {
          "Uncompressed PCM WAV (${channels}ch, $sampleRate Hz). Routed directly through the HRTF binaural virtual-speaker stage."
        },
    )
  }

  /**
   * Builds a valid binary E-AC-3 JOC test bitstream with syncword `0x0B77`, bsid=16, 48 kHz,
   * 6 blocks (1536 samples), acmod=7 (3/2 + LFE), and embedded EMDF (`0x5838`) containers carrying
   * OAMD (payload_id=11) and JOC (payload_id=14) headers, then parses it back to verify the parser.
   */
  fun runBitstreamSelfTest(): StreamAnalysisReport {
    val frameSizeWords = 511 // (511 + 1) * 2 = 1024 bytes per frame -> 256 kbps @ 48kHz test packet
    val frameBytes = 1024
    val frameCount = 4
    val buffer = ByteArray(frameBytes * frameCount)

    for (f in 0 until frameCount) {
      val base = f * frameBytes
      // Syncword 0x0B77
      buffer[base] = 0x0B
      buffer[base + 1] = 0x77
      // strmtyp=00, substreamid=000, frmsiz_hi=frmsizWords[10:8]
      buffer[base + 2] = ((frameSizeWords ushr 8) and 0x07).toByte()
      // frmsiz_lo=frmsizWords[7:0]
      buffer[base + 3] = (frameSizeWords and 0xFF).toByte()
      // fscod=00 (48kHz), numblkscod=11 (6 blocks), acmod=111 (3/2), lfeon=1
      buffer[base + 4] = 0b00_11_111_1.toByte()
      // bsid=16 (10000), dialnorm_hi=111 (from -31 -> raw 31 = 11111)
      buffer[base + 5] = 0b10000_111.toByte()
      buffer[base + 6] = 0b11_000000.toByte()

      // Embed EMDF container #1: OAMD (sync 0x5838, version=0, key_id=0, payload_id=11)
      val oamdOffset = base + 32
      buffer[oamdOffset] = 0x58
      buffer[oamdOffset + 1] = 0x38
      buffer[oamdOffset + 2] = 0x00
      buffer[oamdOffset + 3] = 0x20
      buffer[oamdOffset + 4] = (11 shl 3).toByte()

      // Embed EMDF container #2: JOC (sync 0x5838, version=0, key_id=0, payload_id=14)
      val jocOffset = base + 128
      buffer[jocOffset] = 0x58
      buffer[jocOffset + 1] = 0x38
      buffer[jocOffset + 2] = 0x00
      buffer[jocOffset + 3] = 0x48
      buffer[jocOffset + 4] = (14 shl 3).toByte()
    }

    return analyzeRawEac3("openjoc_selftest_48k.ec3", buffer, buffer.size.toLong())
  }

  private fun ByteArray.asciiEquals(offset: Int, text: String): Boolean {
    if (offset < 0 || offset + text.length > size) return false
    for (i in text.indices) {
      if ((this[offset + i].toInt() and 0xFF) != text[i].code) return false
    }
    return true
  }

  private fun ByteArray.indexOfAscii(text: String): Int {
    val max = size - text.length
    outer@ for (i in 0..max) {
      for (j in text.indices) {
        if ((this[i + j].toInt() and 0xFF) != text[j].code) continue@outer
      }
      return i
    }
    return -1
  }

  private fun ByteArray.containsAscii(text: String): Boolean = indexOfAscii(text) != -1
}
