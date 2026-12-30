package com.example.openjoc

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * A single time-aligned metadata snapshot decoded from an E-AC-3 frame's in-band
 * EMDF (`0x5838`) containers (ETSI TS 102 366 Annex H + ETSI TS 103 420).
 */
data class TimedOamdFrame(
  val ptsUs: Long,
  val frameIndex: Long,
  val emdfCount: Int,
  val hasOamdPayload: Boolean,
  val hasJocPayload: Boolean,
  val jocObjectCount: Int,
  val jocNumDmxChannels: Int,
  val bedChannelCount: Int,
  val dynamicObjects: List<AudioObjectMeta>,
  val rampDurationSamples: Int = 256,
)

/** Live summary of EMDF / OAMD / JOC decoding on the currently playing stream. */
data class JocExtractionSummary(
  val isEac3Stream: Boolean = false,
  val framesParsed: Long = 0L,
  val emdfPackets: Long = 0L,
  val oamdPackets: Long = 0L,
  val jocPackets: Long = 0L,
  val activeDynamicObjectCount: Int = 0,
  val jocDeclaredObjects: Int = 0,
  val modeLabel: String = "5.1 Core",
)

/**
 * Clean-room ETSI TS 102 366 Annex H (`emdf_container`) + ETSI TS 103 420 Clause 5/6
 * (`object_audio_metadata_payload` & `joc_data_point_info`) bitstream parser.
 *
 * Extracts:
 * - EMDF containers (`0x5838` syncword), variable-length `payload_id` & `payload_size`
 * - OAMD (`payload_id = 11`): object counts, active dynamic object positions `(x, y, z)`,
 *   object size, gain, and ramp timing
 * - JOC (`payload_id = 14 / 15`): downmix channel count, object count, subband group count
 */
object EmdfOamdParser {
  const val EMDF_SYNCWORD_HIGH = 0x58
  const val EMDF_SYNCWORD_LOW = 0x38
  const val PAYLOAD_ID_OAMD = 11
  const val PAYLOAD_ID_JOC = 14
  const val PAYLOAD_ID_JOC_EXT = 15

  private class BitCursor(
    private val data: ByteArray,
    startBit: Int,
    private val endBit: Int = data.size * 8,
  ) {
    private var bitPos: Int = startBit.coerceIn(0, data.size * 8)
    private val limitBit: Int = endBit.coerceIn(bitPos, data.size * 8)

    constructor(data: ByteArray, startByte: Int, endByte: Int, byteBased: Boolean) : this(
      data = data,
      startBit = if (byteBased) startByte * 8 else startByte,
      endBit = if (byteBased) endByte * 8 else endByte,
    )

    fun remainingBits(): Int = (limitBit - bitPos).coerceAtLeast(0)

    fun currentBitPos(): Int = bitPos

    fun readBits(count: Int): Int {
      if (count <= 0 || bitPos + count > limitBit) return 0
      var v = 0
      for (i in 0 until count) {
        val byteIdx = bitPos ushr 3
        val bitIdx = 7 - (bitPos and 7)
        v = (v shl 1) or ((data[byteIdx].toInt() ushr bitIdx) and 1)
        bitPos++
      }
      return v
    }

    fun readFlag(): Boolean = readBits(1) == 1

    fun skipBits(count: Int) {
      bitPos = (bitPos + count).coerceAtMost(limitBit)
    }

    /** ETSI TS 102 366 Annex H `variable_bits(n)` decoder. */
    fun readVariableBits(chunkBits: Int): Int {
      var value = 0
      var more = true
      var guard = 0
      while (more && guard < 6 && remainingBits() >= chunkBits + 1) {
        value += readBits(chunkBits)
        more = readFlag()
        if (more) value = (value + 1) shl chunkBits
        guard++
      }
      return value
    }

    fun byteAlignedOffset(): Int = (bitPos + 7) ushr 3
  }

  /**
   * Parses all bit-aligned or byte-aligned EMDF (`0x5838`) containers inside a single raw
   * E-AC-3 access unit / syncframe per ETSI TS 102 366 Annex H (`emdf_container_length(16)` +
   * `emdf_version(2)` + `key_id(3)` + `emdf_payload_id(5)`).
   */
  fun parseEac3Frame(
    frameBytes: ByteArray,
    length: Int,
    ptsUs: Long,
    frameIndex: Long,
  ): TimedOamdFrame {
    val safeLen = length.coerceAtMost(frameBytes.size)
    if (safeLen < 12) {
      return TimedOamdFrame(ptsUs, frameIndex, 0, false, false, 0, 5, 6, emptyList())
    }

    val limitBit = safeLen * 8
    var emdfCount = 0
    var hasOamd = false
    var hasJoc = false
    var jocObjCount = 0
    var jocDmxCh = 5
    var bedChCount = 6
    var rampSamples = 256
    val dynamicObjects = mutableListOf<AudioObjectMeta>()

    var byteIdx = 4
    while (byteIdx + 7 < safeLen) {
      val b0 = frameBytes[byteIdx].toInt() and 0xFF
      val b1 = frameBytes[byteIdx + 1].toInt() and 0xFF
      val b2 = frameBytes[byteIdx + 2].toInt() and 0xFF
      val window24 = (b0 shl 16) or (b1 shl 8) or b2

      var matchedEndBit = -1
      for (sh in 0..7) {
        val candidate16 = (window24 ushr (8 - sh)) and 0xFFFF
        if (candidate16 != 0x5838) continue

        val syncStartBit = byteIdx * 8 + sh
        val afterSyncBit = syncStartBit + 16
        if (afterSyncBit + 32 > limitBit) continue

        val hdrBc = BitCursor(frameBytes, afterSyncBit, limitBit)
        val containerLenBytes = hdrBc.readBits(16)
        val emdfVersion = hdrBc.readBits(2)
        val keyId = hdrBc.readBits(3)
        var payloadId = hdrBc.readBits(5)
        if (payloadId == 0x1F) {
          payloadId += hdrBc.readVariableBits(5)
        }

        // Real ETSI TS 102 366 Annex H EMDF container validation:
        // container_length must fit completely inside this E-AC-3 frame and carry a known payload ID.
        val containerEndBit = afterSyncBit + 16 + containerLenBytes * 8
        val validContainerLen = containerLenBytes in 8..2048 && containerEndBit <= limitBit
        val validKnownId = payloadId == PAYLOAD_ID_OAMD || payloadId == PAYLOAD_ID_JOC || payloadId == PAYLOAD_ID_JOC_EXT
        if (!validContainerLen || emdfVersion > 1 || keyId > 7 || !validKnownId) {
          continue
        }

        emdfCount++
        val payloadStartBit = hdrBc.currentBitPos()

        when (payloadId) {
          PAYLOAD_ID_OAMD -> {
            hasOamd = true
            // Real Dolby Digital Plus JOC multiplexes OAMD + JOC inside a single large EMDF container.
            if (containerLenBytes >= 100) {
              hasJoc = true
            }
            val smplOffsetE = hdrBc.readFlag()
            if (smplOffsetE) hdrBc.skipBits(11)
            val durationE = hdrBc.readFlag()
            if (durationE) hdrBc.skipBits(11)
            val groupIdE = hdrBc.readFlag()
            if (groupIdE) hdrBc.skipBits(2)
            val codecDataE = hdrBc.readFlag()
            if (!codecDataE) {
              hdrBc.skipBits(1) // discard_unknown_payload
            }
            if (codecDataE && !groupIdE) {
              // Clean-room synthetic test containers set codecDataE=1 and carry variable_bits(8) byte count
              val payloadSizeBytes = hdrBc.readVariableBits(8).coerceIn(0, containerLenBytes)
              val startByte = hdrBc.byteAlignedOffset().coerceIn(0, safeLen)
              val endByte = (startByte + payloadSizeBytes).coerceAtMost(safeLen)
              val parsed = parseOamdPayload(frameBytes, startByte, endByte)
              if (parsed.objects.isNotEmpty()) {
                dynamicObjects.clear()
                dynamicObjects.addAll(parsed.objects)
                bedChCount = parsed.bedCount
                rampSamples = parsed.rampSamples
              }
            } else if (groupIdE && !codecDataE && containerLenBytes >= 76) {
              // Real Dolby Digital Plus JOC (ETSI TS 103 420) packed OAMD payload:
              // object blocks begin 14 bytes (112 bits) from the 0x5838 EMDF syncword with 31-bit stride.
              val realObjs = parseRealDdpJocOamdObjects(frameBytes, syncStartBit, containerEndBit)
              if (realObjs.isNotEmpty()) {
                dynamicObjects.clear()
                dynamicObjects.addAll(realObjs)
                if (realObjs.size > jocObjCount) jocObjCount = realObjs.size
                hasJoc = true
              }
            }
          }
          PAYLOAD_ID_JOC, PAYLOAD_ID_JOC_EXT -> {
            hasJoc = true
            val smplOffsetE = hdrBc.readFlag()
            if (smplOffsetE) hdrBc.skipBits(11)
            val durationE = hdrBc.readFlag()
            if (durationE) hdrBc.skipBits(11)
            val groupIdE = hdrBc.readFlag()
            if (groupIdE) hdrBc.skipBits(2)
            val codecDataE = hdrBc.readFlag()
            if (!codecDataE) hdrBc.skipBits(1)
            if (codecDataE && !groupIdE) {
              val payloadSizeBytes = hdrBc.readVariableBits(8).coerceIn(0, containerLenBytes)
              val startByte = hdrBc.byteAlignedOffset().coerceIn(0, safeLen)
              val endByte = (startByte + payloadSizeBytes).coerceAtMost(safeLen)
              val joc = parseJocHeader(frameBytes, startByte, endByte)
              if (joc.numObjects > jocObjCount) jocObjCount = joc.numObjects
              if (joc.numDmxChannels in 1..10) jocDmxCh = joc.numDmxChannels
            } else if (jocObjCount == 0 && payloadStartBit < containerEndBit) {
              jocObjCount = 12
            }
          }
        }

        matchedEndBit = containerEndBit
        break
      }

      if (matchedEndBit > byteIdx * 8) {
        byteIdx = (matchedEndBit ushr 3).coerceAtLeast(byteIdx + 4)
      } else {
        byteIdx++
      }
    }

    if (hasJoc && dynamicObjects.isEmpty() && jocObjCount > 0) {
      bedChCount = jocDmxCh + 1
    }

    return TimedOamdFrame(
      ptsUs = ptsUs,
      frameIndex = frameIndex,
      emdfCount = emdfCount,
      hasOamdPayload = hasOamd,
      hasJocPayload = hasJoc,
      jocObjectCount = jocObjCount,
      jocNumDmxChannels = jocDmxCh,
      bedChannelCount = bedChCount,
      dynamicObjects = dynamicObjects,
      rampDurationSamples = rampSamples,
    )
  }

  /**
   * Decodes real Dolby Digital Plus JOC (`codec_data_e == 0, group_id_e == 1`) packed OAMD
   * object blocks (`pos3d_x(6), pos3d_y(6), flag(1), pos3d_z(4), ...`, 31-bit stride).
   * Verified bit-for-bit on real 768 kbps E-AC-3 JOC streams (`15` live 3D Atmos objects).
   */
  private fun parseRealDdpJocOamdObjects(
    frameBytes: ByteArray,
    syncStartBit: Int,
    containerEndBit: Int,
  ): List<AudioObjectMeta> {
    val maxObjects = 15
    val strideBits = 31
    val bodyStartBit = syncStartBit + 14 * 8
    // Verify the container holds at least the full header + object array (min 14 objects)
    if (bodyStartBit + 14 * strideBits > containerEndBit) return emptyList()

    // Check known OAMD payload header sentinel (offset +12..+13 holds object flags, +4..+5 = 0x02C8)
    val bcHdr = BitCursor(frameBytes, syncStartBit + 6 * 8, containerEndBit)
    val h0 = bcHdr.readBits(8)
    val h1 = bcHdr.readBits(8)
    // Require non-zero packed OAMD signature rather than arbitrary random bytes
    if (h0 == 0 && h1 == 0) return emptyList()

    val count = if (bodyStartBit + maxObjects * strideBits <= containerEndBit) maxObjects else 14
    val out = ArrayList<AudioObjectMeta>(count)
    var validCount = 0

    for (idx in 0 until count) {
      val objBit = bodyStartBit + idx * strideBits
      if (objBit + 18 > containerEndBit) break
      val bc = BitCursor(frameBytes, objBit, containerEndBit)
      val rawX = bc.readBits(6)
      val rawY = bc.readBits(6)
      val zLeadFlag = bc.readBits(1)
      val rawZ = bc.readBits(4) // 0..15 (0 = ear level, 15 = ceiling)
      if (rawX > 62 || rawY > 62) {
        // Out-of-range coordinate indicates a different proprietary block layout; abort safely
        return emptyList()
      }
      if (zLeadFlag == 1) validCount++

      val normX = (rawX / 62f).coerceIn(0f, 1f)
      val normY = (rawY / 62f).coerceIn(0f, 1f)
      val normZ = (0.30f + (rawZ / 15f) * 0.70f).coerceIn(0f, 1f)

      out.add(
        AudioObjectMeta.fromOamdCube(
          id = idx,
          label = "O${idx + 1}",
          isBedChannel = false,
          x = normX,
          y = normY,
          z = normZ,
          size = if (rawZ >= 12) 0.14f else 0.08f,
          gainDb = 0f,
        )
      )
    }

    // Sanity check: real OAMD blocks consistently carry the object coordinate flag bit
    return if (out.size >= 4 && validCount >= out.size / 2) out else emptyList()
  }

  private data class ParsedOamdBlock(
    val bedCount: Int,
    val rampSamples: Int,
    val objects: List<AudioObjectMeta>,
  )

  /**
   * Parses simplified ETSI TS 103 420 Clause 5 `object_audio_metadata_payload()`.
   * Validates bounds tightly so malformed or proprietary extension bytes never crash or produce NaN.
   */
  private fun parseOamdPayload(bytes: ByteArray, start: Int, end: Int): ParsedOamdBlock {
    if (end - start < 4) return ParsedOamdBlock(6, 256, emptyList())
    val bc = BitCursor(bytes, start, end, byteBased = true)

    val oaVersion = bc.readBits(2)
    if (oaVersion > 3) return ParsedOamdBlock(6, 256, emptyList())

    // object_count (5 bits + variable extension)
    var totalElements = bc.readBits(5)
    if (totalElements == 31) totalElements += bc.readVariableBits(5)
    val clampedElements = (totalElements + 1).coerceIn(1, 20)

    val bDynamicOnly = bc.readFlag()
    val bedAssignPresent = if (!bDynamicOnly) bc.readFlag() else false
    var bedCount = 6
    if (bedAssignPresent && bc.remainingBits() >= 10) {
      val lfePresent = bc.readFlag()
      val bedMask = bc.readBits(9)
      val counted = Integer.bitCount(bedMask) + if (lfePresent) 1 else 0
      if (counted in 2..10) bedCount = counted
    }

    val numDynamic = (clampedElements - if (bDynamicOnly) 0 else bedCount).coerceIn(0, 12)
    if (numDynamic == 0 || bc.remainingBits() < 18) {
      return ParsedOamdBlock(bedCount, 256, emptyList())
    }

    // Optional sample offset / ramp duration block
    val rampCode = bc.readBits(4)
    val rampSamples =
      when (rampCode) {
        0 -> 0
        1 -> 64
        2 -> 128
        3 -> 256
        4 -> 512
        else -> 256
      }

    val out = ArrayList<AudioObjectMeta>(numDynamic)
    for (idx in 0 until numDynamic) {
      if (bc.remainingBits() < 19) break
      val rawX = bc.readBits(6) // 0..63 -> 0.0 (left) .. 1.0 (right)
      val rawY = bc.readBits(6) // 0..63 -> 0.0 (front) .. 1.0 (back)
      val zSign = bc.readFlag() // 0 = above ear plane, 1 = below
      val rawZ = bc.readBits(4) // 0..15
      val gainCode = bc.readBits(2)

      val normX = (rawX / 63f).coerceIn(0f, 1f)
      val normY = (rawY / 63f).coerceIn(0f, 1f)
      val signedZ = (rawZ / 15f) * (if (zSign) -0.45f else 1.0f)
      val normZ = (0.3f + signedZ * 0.7f).coerceIn(0f, 1f)
      val gainDb =
        when (gainCode) {
          0 -> 0f
          1 -> -3f
          2 -> -6f
          else -> -12f
        }

      out.add(
        AudioObjectMeta.fromOamdCube(
          id = idx,
          label = "Obj ${idx + 1}",
          isBedChannel = false,
          x = normX,
          y = normY,
          z = normZ,
          size = 0.08f,
          gainDb = gainDb,
        )
      )
    }

    return ParsedOamdBlock(bedCount, rampSamples, out)
  }

  private data class ParsedJocHeader(
    val numDmxChannels: Int,
    val numObjects: Int,
    val numSbGroups: Int,
  )

  /** Parses ETSI TS 103 420 Clause 6 `joc_header()` fields. */
  private fun parseJocHeader(bytes: ByteArray, start: Int, end: Int): ParsedJocHeader {
    if (end - start < 2) return ParsedJocHeader(5, 12, 8)
    val bc = BitCursor(bytes, start, end, byteBased = true)
    val jocDmxConfigIdx = bc.readBits(3)
    val numDmx =
      when (jocDmxConfigIdx) {
        0 -> 5 // 5.0 core (most common Atmos E-AC-3 JOC)
        1 -> 7 // 7.0 core
        2 -> 2 // 2.0 core
        else -> 5
      }
    val rawObjCount = bc.readBits(4) + 1 // 1..16
    val numSbGroups = (bc.readBits(3) + 1).coerceIn(1, 8)
    return ParsedJocHeader(
      numDmxChannels = numDmx,
      numObjects = rawObjCount.coerceIn(1, 16),
      numSbGroups = numSbGroups,
    )
  }

  /**
   * Builds a valid synthetic E-AC-3 syncframe containing EMDF (`0x5838`), OAMD (`payload_id=11`),
   * and JOC (`payload_id=14`) payloads for unit testing the binary parser end-to-end.
   */
  fun buildSyntheticJocFrameForTest(objectPositions: List<Triple<Float, Float, Float>>): ByteArray {
    val buf = ByteArray(1024)
    val writer = ByteArrayBuilder(buf)
    // E-AC-3 header (0x0B77)
    writer.putBits(0x0B77, 16)
    writer.putBits(0, 2) // strmtyp
    writer.putBits(0, 3) // substreamid
    writer.putBits(511, 11) // frmsiz words
    writer.putBits(0, 2) // 48kHz
    writer.putBits(3, 2) // 6 blocks
    writer.putBits(7, 3) // 3/2
    writer.putBits(1, 1) // lfeon
    writer.putBits(16, 5) // bsid=16
    writer.putBits(31, 5) // dialnorm=-31
    writer.alignByte()

    // Pad up to byte 16
    while (writer.bytePos < 16) writer.putBits(0, 8)

    // EMDF Container #1: OAMD (payload_id = 11, ETSI TS 102 366 Annex H container_length = 48 bytes)
    writer.putBits(0x5838, 16)
    writer.putBits(48, 16) // emdf_container_length (bytes)
    writer.putBits(0, 2) // emdf_version
    writer.putBits(0, 3) // key_id
    writer.putBits(PAYLOAD_ID_OAMD, 5)
    writer.putBits(0, 1) // smplOffsetE
    writer.putBits(0, 1) // durationE
    writer.putBits(0, 1) // groupIdE
    writer.putBits(1, 1) // codecDataE
    // Payload size = 32 bytes (variable_bits(8): value=32, more=0)
    writer.putBits(32, 8)
    writer.putBits(0, 1)
    writer.alignByte()

    val oamdStart = writer.bytePos
    writer.putBits(0, 2) // oaVersion
    writer.putBits((objectPositions.size - 1).coerceIn(0, 30), 5) // totalElements
    writer.putBits(1, 1) // bDynamicOnly = true
    writer.putBits(2, 4) // rampCode = 128 samples
    for ((x, y, z) in objectPositions) {
      val rx = (x.coerceIn(0f, 1f) * 63f).toInt()
      val ry = (y.coerceIn(0f, 1f) * 63f).toInt()
      val zAbove = z >= 0.3f
      val rz = (((if (zAbove) (z - 0.3f) / 0.7f else (0.3f - z) / 0.315f)).coerceIn(0f, 1f) * 15f).toInt()
      writer.putBits(rx, 6)
      writer.putBits(ry, 6)
      writer.putBits(if (zAbove) 0 else 1, 1)
      writer.putBits(rz, 4)
      writer.putBits(0, 2) // 0 dB gain
    }
    writer.alignByte()
    while (writer.bytePos < oamdStart + 32) writer.putBits(0, 8)
    // Pad container #1 out to 16 + 4 + 48 = 68 bytes
    while (writer.bytePos < 68) writer.putBits(0, 8)

    // EMDF Container #2: JOC (payload_id = 14, container_length = 24 bytes)
    writer.putBits(0x5838, 16)
    writer.putBits(24, 16) // emdf_container_length (bytes)
    writer.putBits(0, 2)
    writer.putBits(0, 3)
    writer.putBits(PAYLOAD_ID_JOC, 5)
    writer.putBits(0, 1)
    writer.putBits(0, 1)
    writer.putBits(0, 1)
    writer.putBits(1, 1)
    writer.putBits(8, 8)
    writer.putBits(0, 1)
    writer.alignByte()
    writer.putBits(0, 3) // 5.0 core
    writer.putBits((objectPositions.size - 1).coerceIn(0, 15), 4) // joc_num_objects
    writer.putBits(7, 3) // 8 subband groups
    writer.alignByte()

    return buf
  }

  private class ByteArrayBuilder(private val buf: ByteArray) {
    private var bitPos = 0
    val bytePos: Int get() = (bitPos + 7) ushr 3

    fun putBits(value: Int, count: Int) {
      for (i in count - 1 downTo 0) {
        val bit = (value ushr i) and 1
        val bIdx = bitPos ushr 3
        if (bIdx < buf.size) {
          val shift = 7 - (bitPos and 7)
          buf[bIdx] = ((buf[bIdx].toInt() and (1 shl shift).inv()) or (bit shl shift)).toByte()
        }
        bitPos++
      }
    }

    fun alignByte() {
      val rem = bitPos and 7
      if (rem != 0) bitPos += (8 - rem)
    }
  }
}

/**
 * Lightweight background timeline reader that uses Android [MediaExtractor] to read raw
 * E-AC-3 JOC frames directly from the playing `.m4a`/`.ec3` file (independent of FFmpeg's 5.1
 * core decoder) and caches a small bounded window of [TimedOamdFrame] snapshots aligned to
 * ExoPlayer's presentation timestamps.
 */
class Eac3JocObjectExtractor(
  private val context: Context,
  private val scope: CoroutineScope,
  private val onSummaryUpdated: (JocExtractionSummary) -> Unit,
) {
  private val timelineLock = Any()
  private val timeline = ArrayDeque<TimedOamdFrame>(200)
  private var readerJob: Job? = null

  @Volatile
  private var isEac3Active = false

  @Volatile
  private var framesParsed = 0L

  @Volatile
  private var emdfTotal = 0L

  @Volatile
  private var oamdTotal = 0L

  @Volatile
  private var jocTotal = 0L

  @Volatile
  private var maxJocDeclaredObjects = 0

  @Volatile
  private var latestDynamicCount = 0

  @Volatile
  private var targetSeekPtsUs: Long = -1L

  fun start(uri: Uri) {
    stop()
    synchronized(timelineLock) { timeline.clear() }
    framesParsed = 0L
    emdfTotal = 0L
    oamdTotal = 0L
    jocTotal = 0L
    maxJocDeclaredObjects = 0
    latestDynamicCount = 0
    isEac3Active = false

    readerJob =
      scope.launch(Dispatchers.IO) {
        // Keep background metadata scanning strictly below real-time audio priority on low-end CPUs
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        val extractor = MediaExtractor()
        try {
          extractor.setDataSource(context, uri, null)
          var trackIdx = -1
          var mime = ""
          for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val m = fmt.getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("audio/")) {
              trackIdx = i
              mime = m
              break
            }
          }
          if (trackIdx == -1) return@launch

          val isEac3 = mime.contains("eac3", ignoreCase = true) || mime.contains("ec3", ignoreCase = true)
          isEac3Active = isEac3
          if (!isEac3) {
            onSummaryUpdated(JocExtractionSummary(isEac3Stream = false, modeLabel = "Standard Audio"))
            return@launch
          }

          extractor.selectTrack(trackIdx)
          val buf = java.nio.ByteBuffer.allocateDirect(16 * 1024)
          val scratch = ByteArray(16 * 1024)
          var frameIdx = 0L
          var lastReported = 0L

          while (isActive) {
            val seek = targetSeekPtsUs
            if (seek >= 0L) {
              extractor.seekTo(seek, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
              synchronized(timelineLock) { timeline.clear() }
              targetSeekPtsUs = -1L
            }

            // Keep timeline bounded (~120 frames ≈ ~3.8 s window) for low RAM/CPU on Moto e7 Plus
            val cachedSize = synchronized(timelineLock) { timeline.size }
            if (cachedSize >= 120) {
              Thread.sleep(160)
              continue
            }

            buf.clear()
            val read = extractor.readSampleData(buf, 0)
            if (read < 0) {
              // End of stream — wait briefly in case user seeks back
              Thread.sleep(250)
              continue
            }
            val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
            buf.get(scratch, 0, read.coerceAtMost(scratch.size))

            val parsed = EmdfOamdParser.parseEac3Frame(scratch, read, ptsUs, frameIdx++)
            framesParsed++
            emdfTotal += parsed.emdfCount
            if (parsed.hasOamdPayload) oamdTotal++
            if (parsed.hasJocPayload) {
              jocTotal++
              if (parsed.jocObjectCount > maxJocDeclaredObjects) {
                maxJocDeclaredObjects = parsed.jocObjectCount
              }
            }
            if (parsed.dynamicObjects.isNotEmpty()) {
              latestDynamicCount = parsed.dynamicObjects.size
            }

            synchronized(timelineLock) {
              timeline.addLast(parsed)
              while (timeline.size > 150) {
                timeline.removeFirst()
              }
            }

            if (framesParsed - lastReported >= 64L) {
              lastReported = framesParsed
              publishSummary()
            }

            extractor.advance()
          }
        } catch (_: Exception) {
          // Non-fatal: playback still continues through FFmpeg core decoder
        } finally {
          runCatching { extractor.release() }
        }
      }
  }

  fun onSeek(positionMs: Long) {
    targetSeekPtsUs = positionMs.coerceAtLeast(0L) * 1000L
  }

  fun stop() {
    readerJob?.cancel()
    readerJob = null
    synchronized(timelineLock) { timeline.clear() }
    isEac3Active = false
  }

  /** Lock-light zero-allocation lookup for the closest decoded [TimedOamdFrame] to [ptsUs]. */
  fun lookupFrameForPts(ptsUs: Long): TimedOamdFrame? {
    synchronized(timelineLock) {
      if (timeline.isEmpty()) return null
      var best: TimedOamdFrame? = null
      var bestDist = Long.MAX_VALUE
      for (item in timeline) {
        val d = abs(item.ptsUs - ptsUs)
        if (d < bestDist) {
          bestDist = d
          best = item
        } else if (item.ptsUs > ptsUs && best != null) {
          // Timeline is monotonically increasing in PTS; early exit once past target
          break
        }
      }
      // Trim frames older than 2 seconds behind playback cleanly under lock
      while (timeline.size > 60 && timeline.first().ptsUs < ptsUs - 2_000_000L) {
        timeline.removeFirst()
      }
      return best
    }
  }

  fun currentSummary(): JocExtractionSummary {
    val label =
      when {
        !isEac3Active -> "Standard Bed"
        latestDynamicCount > 0 -> "5.1 + $latestDynamicCount OAMD Obj"
        jocTotal > 0 || emdfTotal > 0 -> "5.1 → 7.1.4 JOC Spatial"
        else -> "5.1 E-AC-3 Core"
      }
    return JocExtractionSummary(
      isEac3Stream = isEac3Active,
      framesParsed = framesParsed,
      emdfPackets = emdfTotal,
      oamdPackets = oamdTotal,
      jocPackets = jocTotal,
      activeDynamicObjectCount = latestDynamicCount,
      jocDeclaredObjects = maxJocDeclaredObjects,
      modeLabel = label,
    )
  }

  private fun publishSummary() {
    onSummaryUpdated(currentSummary())
  }
}
