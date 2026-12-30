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
import com.example.binaural.JocObjectReconstructor
import com.example.openjoc.Eac3JocObjectExtractor
import com.example.openjoc.SpeakerLayoutPreset
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 [AudioProcessor] that intercepts FFmpeg-decoded multichannel PCM (1ch–12ch,
 * including 5.1 E-AC-3 / E-AC-3 JOC beds), combines it with time-synced in-band
 * EMDF / OAMD / JOC metadata from [Eac3JocObjectExtractor] via [JocObjectReconstructor],
 * and renders the resulting 7.1.4 bed + dynamic objects through [BinauralRenderer].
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
  private var lowPowerMode: Boolean = false

  @Volatile
  private var trackDialnormDb: Int = -31

  @Volatile
  private var objectExtractor: Eac3JocObjectExtractor? = null

  @Volatile
  private var playbackPtsUsProvider: () -> Long = { 0L }

  @Volatile
  private var activeRenderer: BinauralRenderer = BinauralRenderer(sampleRateHz = 48000)

  @Volatile
  private var reconstructor: JocObjectReconstructor = JocObjectReconstructor(sampleRateHz = 48000)

  private var inputChannels: Int = 2
  private var inputEncoding: Int = C.ENCODING_PCM_16BIT
  private var inputSampleRate: Int = 48000

  private val blockSamples = 1024
  private val bedBuffers = Array(12) { FloatArray(blockSamples) }
  private val stereoFloatOut = FloatArray(blockSamples * 2)
  private var fillIndex = 0
  private var frameCounter = 0L
  private var lastObservedPtsUs = -1L
  private var blockPtsOffsetUs = 0L

  fun updateConfig(newConfig: BinauralRenderConfig) {
    config = newConfig
  }

  fun setTelemetryEnabled(enabled: Boolean) {
    telemetryEnabled = enabled
  }

  fun setLowPowerMode(enabled: Boolean) {
    lowPowerMode = enabled
  }

  fun setTrackDialnormDb(dialnormDb: Int) {
    trackDialnormDb = if (dialnormDb in -31..-1) dialnormDb else -31
  }

  fun attachMetadataExtractor(
    extractor: Eac3JocObjectExtractor?,
    ptsUsProvider: () -> Long,
  ) {
    objectExtractor = extractor
    playbackPtsUsProvider = ptsUsProvider
  }

  fun resetRenderer() {
    activeRenderer.resetState()
    reconstructor.reset()
    fillIndex = 0
    lastObservedPtsUs = -1L
    blockPtsOffsetUs = 0L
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
      reconstructor = JocObjectReconstructor(sampleRateHz = inputSampleRate)
    } else {
      activeRenderer.resetState()
      reconstructor.reset()
    }
    fillIndex = 0
    frameCounter = 0L
    for (b in bedBuffers) b.fill(0f)

    // Output standard 2-channel 16-bit PCM stereo for universal Android AudioTrack support
    return AudioFormat(inputSampleRate, 2, C.ENCODING_PCM_16BIT)
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    if (!inputBuffer.hasRemaining()) return
    inputBuffer.order(ByteOrder.nativeOrder())

    val bytesPerSample = if (inputEncoding == C.ENCODING_PCM_FLOAT) 4 else 2
    val bytesPerInputFrame = bytesPerSample * inputChannels
    val totalFrames = inputBuffer.remaining() / bytesPerInputFrame
    if (totalFrames <= 0) return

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
    lastObservedPtsUs = -1L
    blockPtsOffsetUs = 0L
    for (b in bedBuffers) b.fill(0f)
    activeRenderer.resetState()
    reconstructor.reset()
  }

  override fun onReset() {
    onFlush()
    inputChannels = 2
    inputEncoding = C.ENCODING_PCM_16BIT
    inputSampleRate = 48000
  }

  private fun renderAndEmitBlock(outBuf: ByteBuffer, sampleCount: Int) {
    val activeConfig = config
    val lp = lowPowerMode
    val rich = telemetryEnabled && !lp
    val basePtsUs = playbackPtsUsProvider()
    if (basePtsUs != lastObservedPtsUs) {
      lastObservedPtsUs = basePtsUs
      blockPtsOffsetUs = 0L
    }
    val currentPtsUs = basePtsUs + blockPtsOffsetUs
    blockPtsOffsetUs += (sampleCount.toLong() * 1_000_000L) / inputSampleRate.coerceAtLeast(1)
    val timedOamd = objectExtractor?.lookupFrameForPts(currentPtsUs)

    // Reconstruct 7.1.4 height bed + steered dynamic objects when enabled & multichannel core present
    val shouldReconstruct = activeConfig.enableJocObjects && inputChannels >= 4 && !activeConfig.bypassToStereo
    val decodedFrame =
      reconstructor.reconstructFrame(
        corePcm = bedBuffers,
        coreChannels = inputChannels,
        sampleCount = sampleCount,
        sampleRateHz = inputSampleRate,
        oamdFrame = timedOamd,
        enableObjectReconstruction = shouldReconstruct,
        computeRichMetadata = rich,
        frameCounter = frameCounter++,
      )

    // Match renderer layout to reconstructed 7.1.4 bed when JOC reconstruction is active
    val effectiveLayout =
      when {
        shouldReconstruct && activeConfig.speakerLayout.speakers.size < 12 -> SpeakerLayoutPreset.ATMOS_7_1_4
        !shouldReconstruct && inputChannels <= 2 -> SpeakerLayoutPreset.STEREO_2_0
        !shouldReconstruct && inputChannels <= 6 -> SpeakerLayoutPreset.SURROUND_5_1
        !shouldReconstruct && inputChannels <= 8 -> SpeakerLayoutPreset.SURROUND_7_1
        else -> activeConfig.speakerLayout
      }
    val effectiveCfg =
      if (effectiveLayout != activeConfig.speakerLayout) activeConfig.copy(speakerLayout = effectiveLayout)
      else activeConfig

    val activeDialnorm = trackDialnormDb
    val frameForRender =
      if (activeDialnorm in -30..-1 && decodedFrame.emdf.dialnormDb != activeDialnorm) {
        decodedFrame.copy(emdf = decodedFrame.emdf.copy(dialnormDb = activeDialnorm))
      } else {
        decodedFrame
      }

    val tel =
      activeRenderer.renderFrame(
        frame = frameForRender,
        config = effectiveCfg,
        outInterleavedStereo = stereoFloatOut,
        computeRichTelemetry = rich,
        lowPowerMode = lp,
      )

    val sampleOutCount = sampleCount * 2
    for (i in 0 until sampleOutCount) {
      val pcm16 = (stereoFloatOut[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
      outBuf.putShort(pcm16)
    }

    if (rich && frameCounter % 2L == 0L) {
      onTelemetry(tel)
    }
  }
}
