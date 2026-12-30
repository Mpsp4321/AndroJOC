package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import kotlin.math.abs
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
  private var appInBackground: Boolean = false

  @Volatile
  private var currentTrack: SpatialTrack? = null

  @Volatile
  private var isDemoPlaying: Boolean = false

  @Volatile
  private var pendingSeekMs: Long = -1L

  @Volatile
  private var pendingSeekTargetMs: Long = -1L

  @Volatile
  private var pendingSeekDeadlineMs: Long = 0L

  @Volatile
  private var hasLoadedExoTrack: Boolean = false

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

    val bufferSizeProvider =
      DefaultAudioTrackBufferSizeProvider.Builder()
        .setMinPcmBufferDurationUs(400_000) // 400 ms cushion for low-end CPUs (Moto e7 Plus)
        .setMaxPcmBufferDurationUs(1_000_000) // 1 s max cushion in background/doze
        .setPcmBufferMultiplicationFactor(4)
        .build()

    val renderersFactory =
      object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
          context: Context,
          enableFloatOutput: Boolean,
          enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink {
          return DefaultAudioSink.Builder(context)
            .setAudioTrackBufferSizeProvider(bufferSizeProvider)
            .setAudioProcessors(arrayOf(binauralProcessor))
            .build()
        }
      }.apply {
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
      }

    val extractorsFactory =
      DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true)
        .setConstantBitrateSeekingAlwaysEnabled(true)

    val mediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)

    val player =
      ExoPlayer.Builder(context, renderersFactory)
        .setMediaSourceFactory(mediaSourceFactory)
        .setWakeMode(C.WAKE_MODE_LOCAL) // Keeps CPU awake during background playback
        .setAudioAttributes(
          Media3AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build(),
          true,
        )
        .build()
    player.setSeekParameters(SeekParameters.EXACT)

    player.addListener(
      object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState == Player.STATE_READY) {
            val dur =
              player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                ?: currentTrack?.durationMs ?: 1L
            val rawPos = player.currentPosition.coerceAtLeast(0L)
            val reportedPos = applyPendingSeekGuard(rawPos)
            lastKnownPtsUs = reportedPos * 1000L
            onPositionChanged(reportedPos, dur)
          } else if (playbackState == Player.STATE_ENDED) {
            pendingSeekTargetMs = -1L
            onPlaybackFinished()
          }
        }

        override fun onPositionDiscontinuity(
          oldPosition: Player.PositionInfo,
          newPosition: Player.PositionInfo,
          reason: Int,
        ) {
          if (
            reason == Player.DISCONTINUITY_REASON_SEEK ||
              reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
          ) {
            val newPosMs = newPosition.positionMs.coerceAtLeast(0L)
            pendingSeekTargetMs = -1L
            pendingSeekDeadlineMs = 0L
            lastKnownPtsUs = newPosMs * 1000L
            val dur =
              player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                ?: currentTrack?.durationMs ?: 1L
            onPositionChanged(newPosMs, dur)
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          pendingSeekTargetMs = -1L
          val detail = error.cause?.message ?: error.message ?: "Unable to decode audio stream."
          onError("Playback error: $detail")
        }
      }
    )

    exoPlayer = player
    return player
  }

  private fun applyPendingSeekGuard(playerPosMs: Long): Long {
    val target = pendingSeekTargetMs
    if (target < 0L) return playerPosMs
    val now = SystemClock.elapsedRealtime()
    if (now > pendingSeekDeadlineMs || abs(playerPosMs - target) <= 2000L) {
      pendingSeekTargetMs = -1L
      pendingSeekDeadlineMs = 0L
      return playerPosMs
    }
    // Keep UI anchored to requested seek position during flush/decoder preroll
    return target
  }

  fun updateConfig(newConfig: BinauralRenderConfig) {
    config = newConfig
    binauralProcessor.updateConfig(newConfig)
  }

  fun setTelemetryEnabled(enabled: Boolean) {
    telemetryEnabled = enabled
    binauralProcessor.setTelemetryEnabled(enabled && !appInBackground)
  }

  /**
   * Adapts buffering, telemetry, and UI polling when the app moves to/from background so
   * low-resource devices (e.g., Snapdragon 460 / Moto e7 Plus) play without dropouts or lag.
   */
  fun setAppInBackground(inBackground: Boolean) {
    appInBackground = inBackground
    binauralProcessor.setLowPowerMode(inBackground)
    binauralProcessor.setTelemetryEnabled(telemetryEnabled && !inBackground)
    if (inBackground) {
      positionPollJob?.cancel()
      positionPollJob = null
    } else if (currentTrack?.isDemo == false) {
      mainHandler.post {
        val player = exoPlayer
        if (player != null && player.isPlaying) {
          val pos = applyPendingSeekGuard(player.currentPosition.coerceAtLeast(0L))
          val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: currentTrack?.durationMs ?: 1L
          lastKnownPtsUs = pos * 1000L
          onPositionChanged(pos, dur)
          startPositionPolling()
        }
      }
    }
  }

  fun playTrack(track: SpatialTrack, startPositionMs: Long = 0L) {
    stop()
    currentTrack = track
    lastKnownPtsUs = startPositionMs.coerceAtLeast(0L) * 1000L
    binauralProcessor.updateConfig(config)
    binauralProcessor.setTelemetryEnabled(telemetryEnabled && !appInBackground)
    binauralProcessor.setTrackDialnormDb(track.analysisReport?.dialnormDb ?: -31)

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

  /**
   * Resumes playback on the already-loaded track without tearing down the decoder or
   * resetting the seek position. Returns false if no active track is loaded yet.
   */
  fun resume(): Boolean {
    val track = currentTrack ?: return false
    return if (track.isDemo) {
      if (demoJob?.isActive == true && audioTrack != null) {
        isDemoPlaying = true
        try {
          audioTrack?.play()
        } catch (_: IllegalStateException) {
        }
        true
      } else {
        false
      }
    } else {
      val player = exoPlayer
      if (hasLoadedExoTrack && player != null) {
        mainHandler.post {
          player.playWhenReady = true
          player.play()
          startPositionPolling()
        }
        true
      } else {
        false
      }
    }
  }

  fun seekTo(positionMs: Long) {
    val dur = currentTrack?.durationMs?.takeIf { it > 0L }
    val clamped = if (dur != null) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
    lastKnownPtsUs = clamped * 1000L
    if (currentTrack?.isDemo == true) {
      pendingSeekMs = clamped
      demoGenerator.seekToMs(clamped)
      onPositionChanged(clamped, dur ?: 1L)
    } else {
      pendingSeekTargetMs = clamped
      pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + 1400L
      objectExtractor.onSeek(clamped)
      mainHandler.post {
        val player = exoPlayer ?: return@post
        binauralProcessor.resetRenderer()
        player.seekTo(clamped)
      }
    }
  }

  fun stop() {
    isDemoPlaying = false
    pendingSeekTargetMs = -1L
    pendingSeekDeadlineMs = 0L
    hasLoadedExoTrack = false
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
        val startMs = startPositionMs.coerceAtLeast(0L)
        if (startMs > 0L) {
          pendingSeekTargetMs = startMs
          pendingSeekDeadlineMs = SystemClock.elapsedRealtime() + 1400L
        } else {
          pendingSeekTargetMs = -1L
          pendingSeekDeadlineMs = 0L
        }
        player.setMediaItem(MediaItem.fromUri(uri), startMs)
        hasLoadedExoTrack = true
        player.prepare()
        player.playWhenReady = true
        startPositionPolling()
      } catch (t: Throwable) {
        hasLoadedExoTrack = false
        onError(t.message ?: "Failed to start software E-AC-3 decoder.")
      }
    }
  }

  private fun startPositionPolling() {
    if (appInBackground) return
    positionPollJob?.cancel()
    positionPollJob =
      mainScope.launch {
        while (isActive && !appInBackground) {
          val player = exoPlayer
          if (player != null && player.isPlaying) {
            val rawPos = player.currentPosition.coerceAtLeast(0L)
            val pos = applyPendingSeekGuard(rawPos)
            lastKnownPtsUs = pos * 1000L
            val dur =
              player.duration.takeIf { it > 0 && it != C.TIME_UNSET }
                ?: currentTrack?.durationMs ?: 1L
            onPositionChanged(pos, dur)
          }
          delay(if (telemetryEnabled) 140L else 320L)
        }
      }
  }

  private fun startDemoPlayback(track: SpatialTrack, startPositionMs: Long) {
    isDemoPlaying = true
    pendingSeekMs = startPositionMs.coerceAtLeast(0L)
    renderer.resetState()

    demoJob =
      dspScope.launch {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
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

            val lp = appInBackground
            val rich = telemetryEnabled && !lp
            val frame = demoGenerator.nextFrame(program, FRAME_SAMPLES)
            val telemetry =
              renderer.renderFrame(
                frame = frame,
                config = config,
                outInterleavedStereo = stereoOut,
                computeRichTelemetry = rich,
                lowPowerMode = lp,
              )

            val written = outTrack.write(stereoOut, 0, stereoOut.size, AudioTrack.WRITE_BLOCKING)
            if (written < 0) {
              onError("AudioTrack write error ($written)")
              break
            }

            telemetryTick++
            if (rich && telemetryTick % 2 == 0) {
              onTelemetry(telemetry)
            }
            if (!lp && telemetryTick % (if (rich) 2 else 12) == 0) {
              val pos = demoGenerator.currentPositionMs()
              onPositionChanged(pos, track.durationMs)
              if (pos >= track.durationMs) {
                demoGenerator.reset()
                onPlaybackFinished()
              }
            } else if (lp && telemetryTick % 24 == 0) {
              val pos = demoGenerator.currentPositionMs()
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
    val targetCushionBytes = (SAMPLE_RATE * 2 * 4 * 400L / 1000L).toInt() // ~400 ms float PCM cushion
    val minBytes =
      AudioTrack.getMinBufferSize(
        SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_FLOAT,
      ).coerceAtLeast(targetCushionBytes)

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
