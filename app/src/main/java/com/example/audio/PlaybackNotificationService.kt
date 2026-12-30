package com.example.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.openjoc.SpatialTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Lightweight bridge linking Android's system MediaSession / Notification actions
 * (Android 10+ Quick Settings media player, lockscreen, Bluetooth/headset buttons)
 * back to [com.example.ui.SpatialPlayerViewModel] without holding Activity references.
 */
object PlaybackControlBridge {
  interface Listener {
    fun onRemotePlay()
    fun onRemotePause()
    fun onRemoteTogglePlayPause()
    fun onRemoteNext()
    fun onRemotePrevious()
    fun onRemoteSeekTo(positionMs: Long)
    fun onRemoteStop()
  }

  @Volatile
  var listener: Listener? = null

  @Volatile
  var latestTrack: SpatialTrack? = null

  @Volatile
  var latestIsPlaying: Boolean = false

  @Volatile
  var latestPositionMs: Long = 0L

  @Volatile
  var latestDurationMs: Long = 1L
}

/**
 * Foreground `mediaPlayback` service providing native Android 10+ Quick Settings /
 * notification shade media controls with album artwork, track metadata, interactive seekbar,
 * and Prev / Play-Pause / Next buttons for both local files and built-in spatial demos.
 */
class PlaybackNotificationService : Service() {

  companion object {
    const val CHANNEL_ID = "spatialjoc_playback"
    const val NOTIFICATION_ID = 4102

    private const val ACTION_SYNC = "com.example.audio.action.SYNC"
    private const val ACTION_PLAY_PAUSE = "com.example.audio.action.PLAY_PAUSE"
    private const val ACTION_PREV = "com.example.audio.action.PREV"
    private const val ACTION_NEXT = "com.example.audio.action.NEXT"
    private const val ACTION_STOP = "com.example.audio.action.STOP"

    private const val SUPPORTED_ACTIONS =
      PlaybackState.ACTION_PLAY or
        PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_PLAY_PAUSE or
        PlaybackState.ACTION_SKIP_TO_NEXT or
        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
        PlaybackState.ACTION_SEEK_TO or
        PlaybackState.ACTION_STOP

    fun sync(
      context: Context,
      track: SpatialTrack,
      isPlaying: Boolean,
      positionMs: Long,
      durationMs: Long,
    ) {
      PlaybackControlBridge.latestTrack = track
      PlaybackControlBridge.latestIsPlaying = isPlaying
      PlaybackControlBridge.latestPositionMs = positionMs.coerceAtLeast(0L)
      PlaybackControlBridge.latestDurationMs = durationMs.coerceAtLeast(1L)

      val intent = Intent(context, PlaybackNotificationService::class.java).setAction(ACTION_SYNC)
      try {
        if (isPlaying) {
          ContextCompat.startForegroundService(context, intent)
        } else {
          context.startService(intent)
        }
      } catch (_: Throwable) {
        // Ignore background-start restrictions when the app isn't foregrounded yet
      }
    }

    fun stopService(context: Context) {
      try {
        context.stopService(Intent(context, PlaybackNotificationService::class.java))
      } catch (_: Throwable) {
      }
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private lateinit var mediaSession: MediaSession
  private lateinit var notificationManager: NotificationManager

  private var cachedArtworkKey: String? = null
  private var cachedArtworkBitmap: Bitmap? = null
  private var lastPublishedTrackId: String? = null
  private var lastPublishedIsPlaying: Boolean? = null
  private var lastPublishedArtLoaded: Boolean = false
  private var isForeground = false

  override fun onCreate() {
    super.onCreate()
    notificationManager = getSystemService(NotificationManager::class.java)
    ensureChannel()

    mediaSession =
      MediaSession(this, "SpatialJOC").apply {
        setCallback(
          object : MediaSession.Callback() {
            override fun onPlay() {
              PlaybackControlBridge.listener?.onRemotePlay()
            }

            override fun onPause() {
              PlaybackControlBridge.listener?.onRemotePause()
            }

            override fun onSkipToNext() {
              PlaybackControlBridge.listener?.onRemoteNext()
            }

            override fun onSkipToPrevious() {
              PlaybackControlBridge.listener?.onRemotePrevious()
            }

            override fun onSeekTo(pos: Long) {
              PlaybackControlBridge.listener?.onRemoteSeekTo(pos.coerceAtLeast(0L))
            }

            override fun onStop() {
              PlaybackControlBridge.listener?.onRemoteStop()
              stopForegroundSafe(removeNotification = true)
              stopSelf()
            }
          }
        )
        isActive = true
      }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_PLAY_PAUSE -> PlaybackControlBridge.listener?.onRemoteTogglePlayPause()
      ACTION_PREV -> PlaybackControlBridge.listener?.onRemotePrevious()
      ACTION_NEXT -> PlaybackControlBridge.listener?.onRemoteNext()
      ACTION_STOP -> {
        PlaybackControlBridge.listener?.onRemoteStop()
        stopForegroundSafe(removeNotification = true)
        stopSelf()
        return START_NOT_STICKY
      }
      else -> publishCurrentState()
    }
    return START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onDestroy() {
    stopForegroundSafe(removeNotification = true)
    runCatching {
      mediaSession.isActive = false
      mediaSession.release()
    }
    scope.cancel()
    super.onDestroy()
  }

  private fun publishCurrentState() {
    val track = PlaybackControlBridge.latestTrack ?: return
    val isPlaying = PlaybackControlBridge.latestIsPlaying
    val positionMs = PlaybackControlBridge.latestPositionMs
    val durationMs = PlaybackControlBridge.latestDurationMs

    val artKey = "${track.artworkUriString.orEmpty()}|${track.artworkResId ?: 0}"
    if (artKey != cachedArtworkKey) {
      cachedArtworkKey = artKey
      cachedArtworkBitmap = null
      scope.launch {
        val loaded = loadArtworkBitmap(track)
        if (cachedArtworkKey == artKey) {
          cachedArtworkBitmap = loaded
          updateSessionAndNotification(track, isPlaying, positionMs, durationMs, loaded)
        }
      }
    }

    updateSessionAndNotification(track, isPlaying, positionMs, durationMs, cachedArtworkBitmap)
  }

  private fun updateSessionAndNotification(
    track: SpatialTrack,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    artwork: Bitmap?,
  ) {
    val trackChanged = track.id != lastPublishedTrackId
    val artLoadedNow = artwork != null
    val playStateChanged = isPlaying != lastPublishedIsPlaying
    val needsMetadata = trackChanged || (artLoadedNow && !lastPublishedArtLoaded)

    if (needsMetadata) {
      val metadataBuilder =
        MediaMetadata.Builder()
          .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
          .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist.ifBlank { "Artista desconocido" })
          .putString(MediaMetadata.METADATA_KEY_ALBUM, track.album.ifBlank { track.formatBadge })
          .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(1L))
      if (artwork != null) {
        metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
        metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artwork)
      }
      mediaSession.setMetadata(metadataBuilder.build())
    }

    val playbackState =
      PlaybackState.Builder()
        .setActions(SUPPORTED_ACTIONS)
        .setState(
          if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
          positionMs.coerceAtLeast(0L),
          if (isPlaying) 1.0f else 0.0f,
        )
        .build()
    mediaSession.setPlaybackState(playbackState)

    // Skip rebuilding & posting the heavy Notification IPC object on pure position updates!
    val needsNotificationUpdate = needsMetadata || playStateChanged || (isPlaying && !isForeground)
    if (!needsNotificationUpdate) return

    lastPublishedTrackId = track.id
    lastPublishedIsPlaying = isPlaying
    lastPublishedArtLoaded = artLoadedNow

    val notification = buildNotification(track, isPlaying, artwork)
    try {
      if (isPlaying) {
        if (!isForeground) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
              NOTIFICATION_ID,
              notification,
              ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
          } else {
            startForeground(NOTIFICATION_ID, notification)
          }
          isForeground = true
        } else {
          notificationManager.notify(NOTIFICATION_ID, notification)
        }
      } else {
        if (isForeground) {
          stopForegroundSafe(removeNotification = false)
        }
        notificationManager.notify(NOTIFICATION_ID, notification)
      }
    } catch (_: Throwable) {
      // Guard against Android 13+ missing POST_NOTIFICATIONS or background FGS limits
    }
  }

  private fun buildNotification(
    track: SpatialTrack,
    isPlaying: Boolean,
    artwork: Bitmap?,
  ): Notification {
    val openAppIntent =
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val contentPi =
      PendingIntent.getActivity(
        this,
        0,
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val prevAction =
      Notification.Action.Builder(
        android.R.drawable.ic_media_previous,
        "Anterior",
        servicePendingIntent(ACTION_PREV, 1),
      ).build()

    val playPauseAction =
      Notification.Action.Builder(
        if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        if (isPlaying) "Pausar" else "Reproducir",
        servicePendingIntent(ACTION_PLAY_PAUSE, 2),
      ).build()

    val nextAction =
      Notification.Action.Builder(
        android.R.drawable.ic_media_next,
        "Siguiente",
        servicePendingIntent(ACTION_NEXT, 3),
      ).build()

    val stopPi = servicePendingIntent(ACTION_STOP, 4)

    val builder =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(this, CHANNEL_ID)
      } else {
        @Suppress("DEPRECATION")
        Notification.Builder(this)
      }

    builder
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(track.title)
      .setContentText(
        buildString {
          append(track.artist.ifBlank { "Artista desconocido" })
          if (track.formatBadge.isNotBlank()) {
            append(" · ")
            append(track.formatBadge)
          }
        }
      )
      .setSubText(track.album.takeIf { it.isNotBlank() })
      .setContentIntent(contentPi)
      .setDeleteIntent(stopPi)
      .setVisibility(Notification.VISIBILITY_PUBLIC)
      .setOngoing(isPlaying)
      .setOnlyAlertOnce(true)
      .addAction(prevAction)
      .addAction(playPauseAction)
      .addAction(nextAction)
      .setStyle(
        Notification.MediaStyle()
          .setMediaSession(mediaSession.sessionToken)
          .setShowActionsInCompactView(0, 1, 2)
      )

    if (artwork != null) {
      builder.setLargeIcon(artwork)
    }

    return builder.build()
  }

  private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
    val intent = Intent(this, PlaybackNotificationService::class.java).setAction(action)
    return PendingIntent.getService(
      this,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          "Controles de reproducción",
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = "Controles rápidos y notificación del reproductor SpatialJOC"
          setShowBadge(false)
          lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
      notificationManager.createNotificationChannel(channel)
    }
  }

  private fun stopForegroundSafe(removeNotification: Boolean) {
    if (!isForeground) return
    isForeground = false
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        stopForeground(if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
      } else {
        @Suppress("DEPRECATION")
        stopForeground(removeNotification)
      }
    }
  }

  private fun loadArtworkBitmap(track: SpatialTrack): Bitmap? {
    return try {
      val uriStr = track.artworkUriString?.trim().orEmpty()
      val rawBytes: ByteArray? =
        when {
          uriStr.startsWith("/") -> File(uriStr).takeIf { it.exists() }?.readBytes()
          uriStr.startsWith("file://") -> File(Uri.parse(uriStr).path ?: "").takeIf { it.exists() }?.readBytes()
          uriStr.startsWith("content://") ->
            contentResolver.openInputStream(Uri.parse(uriStr))?.use { it.readBytes() }
          else -> null
        }
      if (rawBytes != null && rawBytes.isNotEmpty()) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / sample > 512) sample *= 2
        BitmapFactory.decodeByteArray(
          rawBytes,
          0,
          rawBytes.size,
          BitmapFactory.Options().apply { inSampleSize = sample },
        )
      } else if (track.artworkResId != null) {
        BitmapFactory.decodeResource(resources, track.artworkResId)
      } else {
        null
      }
    } catch (_: Throwable) {
      null
    }
  }
}
