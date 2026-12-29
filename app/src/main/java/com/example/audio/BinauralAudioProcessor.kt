package com.example.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.binaural.BinauralRenderConfig
import com.example.binaural.BinauralRenderer
import com.example.binaural.BinauralTelemetry
import com.example.openjoc.AudioObjectMeta
import com.example.openjoc.DecodedJocFrame
import com.example.openjoc.EmdfPacketInfo
import com.example.openjoc.OamdFrame
import com.example.openjoc.SpeakerLayoutPreset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Media3 [AudioProcessor] that intercepts decoded multichannel PCM (1ch–12ch, including
 * 5.1/7.1 E-AC-3 / E-AC-3 JOC output from Jellyfin's FFmpeg software decoder) and renders
 * it in real time through our OpenJOC-compatible HRTF [BinauralRenderer] for headphones.
 *
 * Always outputs standard 2-channel `ENCODING_PCM_16BIT` stereo for maximum hardware
 * compatibility across all Android devices.
 */
@OptIn(UnstableApi::class)
class BinauralAudioProcessor(
  private val onTelemetry: (BinauralTelemetry) -> Unit,
) : BaseAudioProcessor() {

  @Volatile
  private var config: BinauralRenderConfig = BinauralRenderConfig()

  @Volatile
  private var telemetryEnabled: Boolean = false

  @Volatile
  private var activeRenderer: BinauralRenderer = BinauralRenderer(sampleRateHz = 48000)

  private var inputChannels: Int = 2
  private var inputEncoding: Int = C.ENCODING_PCM_16BIT
  private var inputSampleRate: Int = 48000

  private val blockSamples = 512
  private val bedBuffers = Array(12) { FloatArray(blockSamples) }
  private val emptyObjs = emptyArray<FloatArray>()
  private val stereoFloatOut = FloatArray(blockSamples * 2)
  private var fillIndex = 0
  private var frameCounter = 0L

  // Standard SMPTE / FFmpeg / AC-3 channel ordering for speaker layouts
  private val fiveOnePositions = SpeakerLayoutPreset.SURROUND_5_1.speakers
  private val sevenOnePositions = SpeakerLayoutPreset.SURROUND_7_1.speakers
  private val stereoPositions = SpeakerLayoutPreset.STEREO_2_0.speakers

  fun updateConfig(newConfig: BinauralRenderConfig) {
    config = newConfig
  }

  fun setTelemetryEnabled(enabled: Boolean) {
    telemetryEnabled = enabled
  }

  fun resetRenderer() {
    activeRenderer.resetState()
    fillIndex = 0
    for (b in bedBuffers) b.fill(0f)
  }

  override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
    val enc = inputAudioFormat.encoding
    if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
      throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
    }
    inputEncoding = enc
    inputChannels = inputAudioFormat.channelCount.coerceIn(1, 12)
    inputSampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)

    if (activeRenderer.sampleRateHz != inputSampleRate) {
      activeRenderer = BinauralRenderer(sampleRateHz = inputSampleRate)
    } else {
      activeRenderer.resetState()
    }
    fillIndex = 0
    frameCounter = 0L
    for (b in bedBuffers) b.fill(0f)

    // Output 2-channel 16-bit PCM stereo (universally supported by Android AudioTrack)
    return AudioFormat(inputSampleRate, 2, C.ENCODING_PCM_16BIT)
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    if (!inputBuffer.hasRemaining()) return
    inputBuffer.order(ByteOrder.nativeOrder())

    val bytesPerSample = if (inputEncoding == C.ENCODING_PCM_FLOAT) 4 else 2
    val bytesPerInputFrame = bytesPerSample * inputChannels
    val totalFrames = inputBuffer.remaining() / bytesPerInputFrame
    if (totalFrames <= 0) return

    // Estimate max stereo output frames we may emit from this call (plus any buffered block)
    val maxBlocks = ((fillIndex + totalFrames) / blockSamples) + 1
    val outBuf = replaceOutputBuffer(maxBlocks * blockSamples * 2 * 2)
    outBuf.order(ByteOrder.nativeOrder())

    for (f in 0 until totalFrames) {
      if (inputEncoding == C.ENCODING_PCM_FLOAT) {
        for (c in 0 until inputChannels) {
          val s = inputBuffer.float.coerceIn(-1f, 1f)
          if (c < bedBuffers.size) bedBuffers[c][fillIndex] = s
        }
      } else {
        for (c in 0 until inputChannels) {
          val s = inputBuffer.short / 32768f
          if (c < bedBuffers.size) bedBuffers[c][fillIndex] = s
        }
      }

      if (inputChannels == 1) {
        bedBuffers[1][fillIndex] = bedBuffers[0][fillIndex]
      }

      fillIndex++
      if (fillIndex == blockSamples) {
        renderAndEmitBlock(outBuf, blockSamples)
        fillIndex = 0
      }
    }

    // Consume any leftover trailing sub-frame bytes safely
    inputBuffer.position(inputBuffer.limit())
    outBuf.flip()
  }

  override fun onQueueEndOfStream() {
    if (fillIndex > 0) {
      for (c in 0 until bedBuffers.size) {
        bedBuffers[c].fill(0f, fillIndex, blockSamples)
      }
      val outBuf = replaceOutputBuffer(fillIndex * 2 * 2)
      outBuf.order(ByteOrder.nativeOrder())
      renderAndEmitBlock(outBuf, fillIndex)
      outBuf.flip()
      fillIndex = 0
    }
  }

  override fun onFlush() {
    fillIndex = 0
    for (b in bedBuffers) b.fill(0f)
    activeRenderer.resetState()
  }

  override fun onReset() {
    onFlush()
    inputChannels = 2
    inputEncoding = C.ENCODING_PCM_16BIT
    inputSampleRate = 48000
  }

  private fun renderAndEmitBlock(outBuf: ByteBuffer, sampleCount: Int) {
    val activeConfig = config
    val effectiveLayout = layoutForChannelCount(inputChannels, activeConfig.speakerLayout)
    val effectiveCfg =
      if (effectiveLayout != activeConfig.speakerLayout && inputChannels <= 8) {
        activeConfig.copy(speakerLayout = effectiveLayout)
      } else {
        activeConfig
      }

    val rich = telemetryEnabled
    val metaList =
      if (rich) buildChannelMeta(effectiveLayout, sampleCount)
      else emptyList()

    val frame =
      DecodedJocFrame(
        sampleRateHz = inputSampleRate,
        frameSamples = sampleCount,
        bedPcm = bedBuffers,
        objectPcm = emptyObjs,
        oamd =
          OamdFrame(
            bedChannelCount = inputChannels,
            dynamicObjectCount = 0,
            objects = metaList,
          ),
        emdf =
          EmdfPacketInfo(
            frameIndex = frameCounter++,
            sampleRateHz = inputSampleRate,
            channelModeLabel = "${inputChannels}ch → Binaural",
            jocPayloadPresent = inputChannels >= 6,
            oamdPayloadPresent = inputChannels >= 6,
            jocObjectCount = 0,
          ),
      )

    val tel =
      activeRenderer.renderFrame(
        frame = frame,
        config = effectiveCfg,
        outInterleavedStereo = stereoFloatOut,
        computeRichTelemetry = rich,
      )

    val sampleOutCount = sampleCount * 2
    for (i in 0 until sampleOutCount) {
      val pcm16 = (stereoFloatOut[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
      outBuf.putShort(pcm16)
    }

    if (rich && frameCounter % 3L == 0L) {
      onTelemetry(tel)
    }
  }

  private fun layoutForChannelCount(channels: Int, requested: SpeakerLayoutPreset): SpeakerLayoutPreset {
    return when {
      channels <= 2 -> SpeakerLayoutPreset.STEREO_2_0
      channels <= 6 -> SpeakerLayoutPreset.SURROUND_5_1
      channels <= 8 -> SpeakerLayoutPreset.SURROUND_7_1
      else -> requested
    }
  }

  private fun buildChannelMeta(layout: SpeakerLayoutPreset, sampleCount: Int): List<AudioObjectMeta> {
    val speakers =
      when (inputChannels) {
        1, 2 -> stereoPositions
        6 -> fiveOnePositions
        8 -> sevenOnePositions
        else -> layout.speakers
      }
    val count = minOf(inputChannels, speakers.size, bedBuffers.size)
    return List(count) { idx ->
      val sp = speakers[idx]
      var sum = 0f
      val arr = bedBuffers[idx]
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
