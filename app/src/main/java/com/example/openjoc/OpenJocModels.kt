package com.example.openjoc

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Matches OpenJOC's decoding backend modes.
 * When `libopenjoc.so` (built from chyinan/OpenJOC with JNI exports) is present,
 * [NATIVE_JNI] is used automatically; otherwise the built-in pure-Kotlin clean-room
 * E-AC-3 JOC parser and spatial DSP engine handles decoding out of the box.
 */
enum class OpenJocBackendMode(val displayName: String, val badgeLabel: String) {
  NATIVE_JNI("OpenJOC Native Rust (JNI)", "NATIVE"),
  KOTLIN_CLEAN_ROOM("OpenJOC Pure-Kotlin DSP", "CLEAN-ROOM"),
}

/**
 * Output semantics matching OpenJOC's LAV Audio Decoder configuration.
 * Both modes output 2-channel PCM on Android headphones/speakers.
 */
enum class OpenJocOutputMode(val displayName: String) {
  BINAURAL_HEADPHONES("Binaural (Auriculares)"),
  STEREO_SPEAKERS("Stereo (Altavoces)"),
}

/**
 * Programme dialnorm handling matching OpenJOC's Program Level settings.
 * Standard Dolby E-AC-3 reference level is -31 dB.
 */
enum class DialnormMode(val displayName: String) {
  CALIBRATED("Calibrado (Recomendado)"),
  UNITY("Unity"),
}

/**
 * Embedded HRTF profiles aligned with OpenJOC's SADIE II built-in profiles
 * plus user-loaded SOFA profile support.
 */
enum class HrtfProfile(
  val displayName: String,
  val shortName: String,
  val subtitle: String,
  val headRadiusMeters: Float,
  val pinnaNotchCenterHz: Float,
  val pinnaQFactor: Float,
  val earShadowDb: Float,
) {
  SADIE_II_D1_KU100(
    displayName = "SADIE II D1 · KU100",
    shortName = "KU100",
    subtitle = "Neumann dummy head · Neutral mastering reference",
    headRadiusMeters = 0.0875f,
    pinnaNotchCenterHz = 7800f,
    pinnaQFactor = 2.6f,
    earShadowDb = 11.5f,
  ),
  SADIE_II_D2_KEMAR(
    displayName = "SADIE II D2 · KEMAR",
    shortName = "KEMAR",
    subtitle = "Knowles torso head · Enhanced height localization",
    headRadiusMeters = 0.0840f,
    pinnaNotchCenterHz = 8900f,
    pinnaQFactor = 3.1f,
    earShadowDb = 13.0f,
  ),
  CUSTOM_SOFA(
    displayName = "Custom SOFA Profile",
    shortName = "SOFA",
    subtitle = "User-imported HRTF dataset via Storage Access Framework",
    headRadiusMeters = 0.0860f,
    pinnaNotchCenterHz = 8200f,
    pinnaQFactor = 2.8f,
    earShadowDb = 12.2f,
  ),
}

/** Virtual speaker coordinate relative to the listener (azimuth 0° = front, +90° = left). */
data class SpeakerPosition(
  val label: String,
  val azimuthDeg: Float,
  val elevationDeg: Float,
  val isLfe: Boolean = false,
  val isHeight: Boolean = false,
)

/**
 * Standard speaker layouts supported by OpenJOC (2.0 through 22.2 presets).
 * Azimuth convention: 0° = Front Center, -30° = Front Right, +30° = Front Left (standard audio CCW+).
 * Elevation convention: 0° = ear level, +90° = directly overhead.
 */
enum class SpeakerLayoutPreset(
  val displayName: String,
  val shortName: String,
  val speakers: List<SpeakerPosition>,
) {
  STEREO_2_0(
    displayName = "2.0 Stereo",
    shortName = "2.0",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
    ),
  ),
  SURROUND_5_1(
    displayName = "5.1 Surround",
    shortName = "5.1",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
      SpeakerPosition("C", 0f, 0f),
      SpeakerPosition("LFE", 0f, -15f, isLfe = true),
      SpeakerPosition("Ls", 110f, 0f),
      SpeakerPosition("Rs", -110f, 0f),
    ),
  ),
  SURROUND_7_1(
    displayName = "7.1 Surround",
    shortName = "7.1",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
      SpeakerPosition("C", 0f, 0f),
      SpeakerPosition("LFE", 0f, -15f, isLfe = true),
      SpeakerPosition("Ls", 90f, 0f),
      SpeakerPosition("Rs", -90f, 0f),
      SpeakerPosition("Lrs", 142f, 0f),
      SpeakerPosition("Rrs", -142f, 0f),
    ),
  ),
  ATMOS_5_1_4(
    displayName = "5.1.4 Atmos",
    shortName = "5.1.4",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
      SpeakerPosition("C", 0f, 0f),
      SpeakerPosition("LFE", 0f, -15f, isLfe = true),
      SpeakerPosition("Ls", 110f, 0f),
      SpeakerPosition("Rs", -110f, 0f),
      SpeakerPosition("Ltf", 45f, 45f, isHeight = true),
      SpeakerPosition("Rtf", -45f, 45f, isHeight = true),
      SpeakerPosition("Ltr", 135f, 45f, isHeight = true),
      SpeakerPosition("Rtr", -135f, 45f, isHeight = true),
    ),
  ),
  ATMOS_7_1_4(
    displayName = "7.1.4 Atmos",
    shortName = "7.1.4",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
      SpeakerPosition("C", 0f, 0f),
      SpeakerPosition("LFE", 0f, -15f, isLfe = true),
      SpeakerPosition("Ls", 90f, 0f),
      SpeakerPosition("Rs", -90f, 0f),
      SpeakerPosition("Lrs", 142f, 0f),
      SpeakerPosition("Rrs", -142f, 0f),
      SpeakerPosition("Ltf", 45f, 45f, isHeight = true),
      SpeakerPosition("Rtf", -45f, 45f, isHeight = true),
      SpeakerPosition("Ltr", 135f, 45f, isHeight = true),
      SpeakerPosition("Rtr", -135f, 45f, isHeight = true),
    ),
  ),
  ATMOS_9_1_6(
    displayName = "9.1.6 Atmos",
    shortName = "9.1.6",
    speakers = listOf(
      SpeakerPosition("L", 30f, 0f),
      SpeakerPosition("R", -30f, 0f),
      SpeakerPosition("C", 0f, 0f),
      SpeakerPosition("LFE", 0f, -15f, isLfe = true),
      SpeakerPosition("Lw", 60f, 0f),
      SpeakerPosition("Rw", -60f, 0f),
      SpeakerPosition("Ls", 95f, 0f),
      SpeakerPosition("Rs", -95f, 0f),
      SpeakerPosition("Lrs", 145f, 0f),
      SpeakerPosition("Rrs", -145f, 0f),
      SpeakerPosition("Ltf", 40f, 45f, isHeight = true),
      SpeakerPosition("Rtf", -40f, 45f, isHeight = true),
      SpeakerPosition("Ltm", 90f, 50f, isHeight = true),
      SpeakerPosition("Rtm", -90f, 50f, isHeight = true),
      SpeakerPosition("Ltr", 140f, 45f, isHeight = true),
      SpeakerPosition("Rtr", -140f, 45f, isHeight = true),
    ),
  ),
  NHC_22_2(
    displayName = "22.2 NHK",
    shortName = "22.2",
    speakers = listOf(
      SpeakerPosition("FL", 45f, 0f),
      SpeakerPosition("FR", -45f, 0f),
      SpeakerPosition("FC", 0f, 0f),
      SpeakerPosition("FLc", 22.5f, 0f),
      SpeakerPosition("FRc", -22.5f, 0f),
      SpeakerPosition("SiL", 90f, 0f),
      SpeakerPosition("SiR", -90f, 0f),
      SpeakerPosition("BL", 135f, 0f),
      SpeakerPosition("BR", -135f, 0f),
      SpeakerPosition("BC", 180f, 0f),
      SpeakerPosition("TpFL", 45f, 45f, isHeight = true),
      SpeakerPosition("TpFR", -45f, 45f, isHeight = true),
      SpeakerPosition("TpFC", 0f, 45f, isHeight = true),
      SpeakerPosition("TpSiL", 90f, 45f, isHeight = true),
      SpeakerPosition("TpSiR", -90f, 45f, isHeight = true),
      SpeakerPosition("TpBL", 135f, 45f, isHeight = true),
      SpeakerPosition("TpBR", -135f, 45f, isHeight = true),
      SpeakerPosition("TpBC", 180f, 45f, isHeight = true),
      SpeakerPosition("TpC", 0f, 90f, isHeight = true),
      SpeakerPosition("BtFL", 45f, -30f),
      SpeakerPosition("BtFR", -45f, -30f),
      SpeakerPosition("BtFC", 0f, -30f),
      SpeakerPosition("LFE1", 30f, -20f, isLfe = true),
      SpeakerPosition("LFE2", -30f, -20f, isLfe = true),
    ),
  ),
}

enum class HeadPoseSource(val label: String) {
  MANUAL("Manual"),
  GYROSCOPE("3DoF Sensor"),
  LOCKED("Centered"),
}

data class HeadPose(
  val yawDeg: Float = 0f,
  val pitchDeg: Float = 0f,
  val rollDeg: Float = 0f,
  val source: HeadPoseSource = HeadPoseSource.LOCKED,
)

/**
 * Spatial metadata for a decoded bed channel or dynamic JOC object,
 * matching OpenJOC OAMD normalized room coordinates:
 * - x: 0.0 (left) .. 1.0 (right)
 * - y: 0.0 (front) .. 1.0 (back)
 * - z: 0.0 (floor) .. 1.0 (ceiling)
 */
data class AudioObjectMeta(
  val id: Int,
  val label: String,
  val isBedChannel: Boolean,
  val isLfe: Boolean = false,
  val x: Float,
  val y: Float,
  val z: Float,
  val azimuthDeg: Float,
  val elevationDeg: Float,
  val distance: Float = 1.0f,
  val size: Float = 0.0f,
  val gainDb: Float = 0.0f,
  val activeRms: Float = 0.0f,
  val trail: List<Pair<Float, Float>> = emptyList(),
) {
  companion object {
    /**
     * Converts OAMD room-cube coordinates (x, y, z in [0, 1]) to spherical listener coordinates
     * with azimuth 0° front, +90° left, -90° right, ±180° back.
     */
    fun fromOamdCube(
      id: Int,
      label: String,
      isBedChannel: Boolean,
      x: Float,
      y: Float,
      z: Float,
      size: Float = 0.08f,
      gainDb: Float = 0f,
      isLfe: Boolean = false,
      activeRms: Float = 0f,
      trail: List<Pair<Float, Float>> = emptyList(),
    ): AudioObjectMeta {
      val dx = (0.5f - x) * 2f // +1 left, -1 right
      val dy = (0.5f - y) * 2f // +1 front, -1 back
      val dz = (z - 0.3f) * 1.4f // ear plane near z=0.3
      val horiz = sqrt(dx * dx + dy * dy).coerceAtLeast(0.0001f)
      val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.15f)
      val az = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
      val el = Math.toDegrees(atan2(dz.toDouble(), horiz.toDouble())).toFloat().coerceIn(-60f, 89f)
      return AudioObjectMeta(
        id = id,
        label = label,
        isBedChannel = isBedChannel,
        isLfe = isLfe,
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f),
        z = z.coerceIn(0f, 1f),
        azimuthDeg = az,
        elevationDeg = el,
        distance = dist,
        size = size.coerceIn(0f, 1f),
        gainDb = gainDb,
        activeRms = activeRms,
        trail = trail,
      )
    }

    /** Converts spherical speaker azimuth/elevation into an OAMD cube coordinate. */
    fun fromSpherical(
      id: Int,
      label: String,
      azimuthDeg: Float,
      elevationDeg: Float,
      isBedChannel: Boolean = true,
      isLfe: Boolean = false,
      activeRms: Float = 0f,
    ): AudioObjectMeta {
      val azRad = Math.toRadians(azimuthDeg.toDouble())
      val elRad = Math.toRadians(elevationDeg.toDouble())
      val horiz = cos(elRad).toFloat()
      val dx = (sin(azRad) * horiz).toFloat() // + left
      val dy = (cos(azRad) * horiz).toFloat() // + front
      val dz = sin(elRad).toFloat()
      val x = (0.5f - dx * 0.48f).coerceIn(0f, 1f)
      val y = (0.5f - dy * 0.48f).coerceIn(0f, 1f)
      val z = (0.3f + dz * 0.65f).coerceIn(0f, 1f)
      return AudioObjectMeta(
        id = id,
        label = label,
        isBedChannel = isBedChannel,
        isLfe = isLfe,
        x = x,
        y = y,
        z = z,
        azimuthDeg = azimuthDeg,
        elevationDeg = elevationDeg,
        distance = 1.0f,
        size = 0f,
        gainDb = 0f,
        activeRms = activeRms,
      )
    }
  }
}

/** In-band EMDF packet telemetry extracted from an E-AC-3 JOC stream frame. */
data class EmdfPacketInfo(
  val syncwordHex: String = "0x5838",
  val frameIndex: Long = 0L,
  val bsid: Int = 16,
  val sampleRateHz: Int = 48000,
  val bitrateKbps: Int = 768,
  val channelModeLabel: String = "3/2 (5.1 Bed + JOC)",
  val numBlocksPerFrame: Int = 6,
  val emdfContainerCount: Int = 1,
  val jocPayloadPresent: Boolean = true,
  val oamdPayloadPresent: Boolean = true,
  val jocObjectCount: Int = 16,
  val dialnormDb: Int = -31,
  val frameSizeBytes: Int = 3072,
)

/** Decoded Object Audio Metadata (OAMD) frame produced by OpenJOC. */
data class OamdFrame(
  val sampleOffset: Int = 0,
  val rampDurationSamples: Int = 256,
  val bedChannelCount: Int = 8,
  val dynamicObjectCount: Int = 4,
  val objects: List<AudioObjectMeta> = emptyList(),
)

/** Output buffer returned by the OpenJOC decoder for one audio processing block. */
data class DecodedJocFrame(
  val sampleRateHz: Int,
  val frameSamples: Int,
  val bedPcm: Array<FloatArray>,
  val objectPcm: Array<FloatArray>,
  val oamd: OamdFrame,
  val emdf: EmdfPacketInfo,
)

/** Parsed summary returned when analyzing a real E-AC-3, MP4/M4A, or WAV/ADM BWF file. */
data class StreamAnalysisReport(
  val fileName: String,
  val containerFormat: String,
  val codecDetected: String,
  val isEac3JocDetected: Boolean,
  val isAtmosMetadataPresent: Boolean,
  val sampleRateHz: Int,
  val bitrateKbps: Int,
  val channelConfigLabel: String,
  val bsid: Int,
  val lfeOn: Boolean,
  val syncFramesScanned: Int,
  val emdfPacketsFound: Int,
  val jocPacketsFound: Int,
  val oamdPacketsFound: Int,
  val dialnormDb: Int,
  val durationMs: Long,
  val fileSizeBytes: Long,
  val diagnosticNotes: String,
)

enum class DemoProgramId {
  ORBITAL_HORIZON,
  GLASS_CATHEDRAL,
  AERO_IMPULSE_TEST,
}

data class SpatialTrack(
  val id: String,
  val title: String,
  val artist: String,
  val formatBadge: String,
  val channelBadge: String,
  val durationMs: Long,
  val sampleRateHz: Int,
  val bitrateKbps: Int,
  val isDemo: Boolean,
  val demoProgram: DemoProgramId? = null,
  val uriString: String? = null,
  val artworkResId: Int? = null,
  val artworkUriString: String? = null,
  val album: String = "",
  val albumArtist: String = "",
  val genre: String = "",
  val year: Int = 0,
  val trackNumber: Int = 0,
  val discNumber: Int = 0,
  val composer: String = "",
  val bitDepth: Int = 0,
  val fileSizeBytes: Long = 0L,
  val analysisReport: StreamAnalysisReport? = null,
)

data class UserPlaylist(
  val id: String,
  val name: String,
  val trackIds: List<String> = emptyList(),
  val createdAtMs: Long = System.currentTimeMillis(),
)
