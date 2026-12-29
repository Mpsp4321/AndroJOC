package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.example.binaural.BinauralRenderConfig
import com.example.binaural.BinauralRenderer
import com.example.binaural.BinauralTelemetry
import com.example.openjoc.DemoAtmosStreamGenerator
import com.example.openjoc.Eac3JocObjectExtractor
import com.example.openjoc.JocExtractionSummary
import com.example.openjoc.SpatialTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Dual-backend low-resource binaural audio player:
 * 1. Local files (`.m4a`, `.mp4`, `.ec3`, `.eac3`, `.ac3`, `.flac`, `.wav`, `.mp3`):
 *    - **FFmpeg software decoder (`libffmpegJNI.so`)** decodes the 5.1/7.1 E-AC-3 backward-compatible core.
 *    - **Companion [Eac3JocObjectExtractor]** reads raw E-AC-3 access units in parallel to extract
 *      in-band **EMDF (`0x5838`) / OAMD (`payload_id=11`) / JOC (`payload_id=14`)** object metadata.
 *    - **[BinauralAudioProcessor] + [com.example.binaural.JocObjectReconstructor]** combine the decoded
 *      core PCM with time-aligned object coordinates to reconstruct the 7.1.4 height bed + steered
 *      dynamic objects and binauralize them through [BinauralRenderer].
 * 2. Built-in 7.1.4 + dynamic JOC demo streams: synthesized directly at 48 kHz.
 */
@OptIn(UnstableApi::class)
class BinauralAudioPlayer(
  private val context: Context,
  val renderer: BinauralRenderer = BinauralRenderer(sampleRateHz = SAMPLE_RATE),
  private val onTelemetry: (BinauralTelemetry) -> Unit,
  private val onJocSummaryChanged: (JocExtractionSummary) -> Unit,
  private val onPositionChanged: (positionMs: Long, durationMs: Long) -> Unit,
  private val onPlaybackFinished: () -> Unit,
  private val onError: (String) -> Unit,
) {
  companion object {
    const val SAMPLE_RATE = 48000
    const val FRAME_SAMPLES = 1024
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private val dspScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val demoGenerator = DemoAtmosStreamGenerator(sampleRateHz = SAMPLE_RATE)

  private val objectExtractor =
    Eac3JocObjectExtractor(
      context = context,
      scope = dspScope,
      onSummaryUpdated = onJocSummaryChanged,
    )

  private val binauralProcessor = BinauralAudioProcessor(onTelemetry = onTelemetry)

  @Volatile
  private var config: BinauralRenderConfig = BinauralRenderConfig()

  @Volatile
  private var telemetryEnabled: Boolean = false

  @Volatile
  private var currentTrack: SpatialTrack? = null

  @Volatile
  private var isDemoPlaying: Boolean = false

  @Volatile
  private var pendingSeekMs: Long = -1L

  @Volatile
  private var lastKnownPtsUs: Long = 0L

  private var demoJob: Job? = null
  private var positionPollJob: Job? = null
  private var audioTrack: AudioTrack? = null
  private var exoPlayer: ExoPlayer? = null

  private fun ensureExoPlayer(): ExoPlayer {
    exoPlayer?.let { return it }

    binauralProcessor.attachMetadataExtractor(
      extractor = objectExtractor,
      ptsUsProvider = { lastKnownPtsUs },
    )

    val renderersFactory =
      object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
          context: Context,
          enableFloatOutput: Boolean,
          enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink {
          return DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(binauralProcessor))
            .build()
        }
      }.apply {
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
      }

    val player =
      ExoPlayer.Builder(context, renderersFactory)
        .setAudioAttributes(
          Media3AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build(),
          true,
        )
        .build()

    player.addListener(
      object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState == Player.STATE_READY) {
            val dur =
              player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                ?: currentTrack?.durationMs ?: 1L
            lastKnownPtsUs = player.currentPosition.coerceAtLeast(0L) * 1000L
            onPositionChanged(player.currentPosition.coerceAtLeast(0L), dur)
          } else if (playbackState == Player.STATE_ENDED) {
            onPlaybackFinished()
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          val detail = error.cause?.message ?: error.message ?: "Unable to decode audio stream."
          onError("Playback error: $detail")
        }
      }
    )

    exoPlayer = player
    return player
  }

  fun updateConfig(newConfig: BinauralRenderConfig) {
    config = newConfig
    binauralProcessor.updateConfig(newConfig)
  }

  fun setTelemetryEnabled(enabled: Boolean) {
    telemetryEnabled = enabled
    binauralProcessor.setTelemetryEnabled(enabled)
  }

  fun playTrack(track: SpatialTrack, startPositionMs: Long = 0L) {
    stop()
    currentTrack = track
    lastKnownPtsUs = startPositionMs.coerceAtLeast(0L) * 1000L
    binauralProcessor.updateConfig(config)
    binauralProcessor.setTelemetryEnabled(telemetryEnabled)

    if (track.isDemo && track.demoProgram != null) {
      onJocSummaryChanged(
        JocExtractionSummary(
          isEac3Stream = true,
          activeDynamicObjectCount = 4,
          jocDeclaredObjects = 4,
          modeLabel = "7.1.4 + 4 Dyn Obj",
        )
      )
      startDemoPlayback(track, startPositionMs)
    } else if (track.uriString != null) {
      startExoPlayback(track, startPositionMs)
    } else {
      onError("No playable audio source attached to this track.")
    }
  }

  fun pause() {
    val track = currentTrack ?: return
    if (track.isDemo) {
      isDemoPlaying = false
      audioTrack?.pause()
    } else {
      mainHandler.post { exoPlayer?.pause() }
      positionPollJob?.cancel()
      positionPollJob = null
    }
  }

  fun seekTo(positionMs: Long) {
    val clamped = positionMs.coerceAtLeast(0L)
    lastKnownPtsUs = clamped * 1000L
    if (currentTrack?.isDemo == true) {
      pendingSeekMs = clamped
      demoGenerator.seekToMs(clamped)
    } else {
      objectExtractor.onSeek(clamped)
      mainHandler.post { exoPlayer?.seekTo(clamped) }
    }
  }

  fun stop() {
    isDemoPlaying = false
    demoJob?.cancel()
    demoJob = null
    objectExtractor.stop()
    releaseAudioTrack()
    positionPollJob?.cancel()
    positionPollJob = null
    mainHandler.post {
      exoPlayer?.stop()
      exoPlayer?.clearMediaItems()
    }
  }

  fun release() {
    stop()
    mainHandler.post {
      exoPlayer?.release()
      exoPlayer = null
    }
    dspScope.cancel()
    mainScope.cancel()
  }

  private fun startExoPlayback(track: SpatialTrack, startPositionMs: Long) {
    val uri = Uri.parse(track.uriString ?: return)
    // Start companion raw E-AC-3 JOC EMDF/OAMD metadata reader
    objectExtractor.start(uri)
    if (startPositionMs > 0L) objectExtractor.onSeek(startPositionMs)

    mainHandler.post {
      try {
        val player = ensureExoPlayer()
        binauralProcessor.resetRenderer()
        player.setMediaItem(MediaItem.fromUri(uri))
        if (startPositionMs > 0L) {
          player.seekTo(startPositionMs)
        }
        player.prepare()
        player.playWhenReady = true
        startPositionPolling()
      } catch (t: Throwable) {
        onError(t.message ?: "Failed to start software E-AC-3 decoder.")
      }
    }
  }

  private fun startPositionPolling() {
    positionPollJob?.cancel()
    positionPollJob =
      mainScope.launch {
        while (isActive) {
          val player = exoPlayer
          if (player != null && player.isPlaying) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            lastKnownPtsUs = pos * 1000L
            val dur =
              player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                ?: currentTrack?.durationMs ?: 1L
            onPositionChanged(pos, dur)
          }
          delay(if (telemetryEnabled) 120L else 280L)
        }
      }
  }

  private fun startDemoPlayback(track: SpatialTrack, startPositionMs: Long) {
    isDemoPlaying = true
    pendingSeekMs = startPositionMs.coerceAtLeast(0L)
    renderer.resetState()

    demoJob =
      dspScope.launch {
        try {
          val outTrack = createAudioTrack()
          val stereoOut = FloatArray(FRAME_SAMPLES * 2)
          demoGenerator.reset()
          if (pendingSeekMs > 0L) {
            demoGenerator.seekToMs(pendingSeekMs)
            pendingSeekMs = -1L
          }

          var telemetryTick = 0
          val program = track.demoProgram ?: return@launch

          while (dspScope.isActive && demoJob?.isActive == true) {
            if (!isDemoPlaying) {
              Thread.sleep(24)
              continue
            }
            if (pendingSeekMs >= 0L) {
              demoGenerator.seekToMs(pendingSeekMs)
              pendingSeekMs = -1L
            }

            val rich = telemetryEnabled
            val frame = demoGenerator.nextFrame(program, FRAME_SAMPLES)
            val telemetry = renderer.renderFrame(frame, config, stereoOut, computeRichTelemetry = rich)

            val written = outTrack.write(stereoOut, 0, stereoOut.size, AudioTrack.WRITE_BLOCKING)
            if (written < 0) {
              onError("AudioTrack write error ($written)")
              break
            }

            telemetryTick++
            if (rich && telemetryTick % 2 == 0) {
              onTelemetry(telemetry)
            }
            if (telemetryTick % (if (rich) 2 else 12) == 0) {
              val pos = demoGenerator.currentPositionMs()
              onPositionChanged(pos, track.durationMs)
              if (pos >= track.durationMs) {
                demoGenerator.reset()
                onPlaybackFinished()
              }
            }
          }
        } catch (t: Throwable) {
          if (isActive) {
            isDemoPlaying = false
            onError(t.message ?: "Audio playback failed.")
          }
        } finally {
          releaseAudioTrack()
        }
      }
  }

  private fun createAudioTrack(): AudioTrack {
    val minBytes =
      AudioTrack.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_FLOAT,
      ).coerceAtLeast(FRAME_SAMPLES * 2 * 4 * 4)

    val track =
      AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        )
        .setBufferSizeInBytes(minBytes)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
        .build()

    track.play()
    audioTrack = track
    return track
  }

  private fun releaseAudioTrack() {
    try {
      audioTrack?.stop()
    } catch (_: IllegalStateException) {
    }
    try {
      audioTrack?.release()
    } catch (_: Exception) {
    }
    audioTrack = null
  }
}
