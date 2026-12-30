package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.BinauralAudioPlayer
import com.example.audio.PlaybackControlBridge
import com.example.audio.PlaybackNotificationService
import com.example.binaural.BinauralRenderConfig
import com.example.binaural.BinauralTelemetry
import com.example.binaural.CustomSofaDataset
import com.example.binaural.HeadTrackerSensorManager
import com.example.binaural.HrtfDatabase
import com.example.binaural.SofaHrtfParser
import com.example.data.AudioMetadataDecoder
import com.example.data.DeviceMusicScanner
import com.example.data.SpatialPreferencesRepository
import com.example.openjoc.DemoAtmosStreamGenerator
import com.example.openjoc.DialnormMode
import com.example.openjoc.Eac3JocBitstreamParser
import com.example.openjoc.HeadPose
import com.example.openjoc.HeadPoseSource
import com.example.openjoc.HrtfProfile
import com.example.openjoc.JocExtractionSummary
import com.example.openjoc.OpenJocBackendMode
import com.example.openjoc.OpenJocNativeBridge
import com.example.openjoc.OpenJocOutputMode
import com.example.openjoc.SpatialTrack
import com.example.openjoc.SpeakerLayoutPreset
import com.example.openjoc.StreamAnalysisReport
import com.example.openjoc.UserPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class DomeCameraMode(val label: String) {
  TOP_DOWN("Top-Down"),
  PERSPECTIVE("3D Dome"),
  ELEVATION("Front El°"),
}

enum class RepeatMode {
  OFF,
  ALL,
  ONE,
}

enum class LibraryTab(val label: String) {
  ARTISTS("Artistas"),
  ALBUMS("Álbumes"),
  PLAYLISTS("Playlists"),
  GENRES("Géneros"),
  SONGS("Canciones"),
}

enum class LibraryFilter(val label: String) {
  ALL("Todas"),
  EAC3_JOC("E-AC-3 JOC"),
  LOSSLESS("Lossless"),
  M4A_IMPORTED("Dispositivo"),
  FAVORITES("Favoritos"),
  DEMOS("Demos"),
}

data class HrtfProbeSnapshot(
  val azimuthDeg: Float = 45f,
  val elevationDeg: Float = 20f,
  val itdMicros: Float = 382f,
  val ildDb: Float = 5.4f,
  val frequenciesHz: FloatArray = FloatArray(0),
  val magLeftDb: FloatArray = FloatArray(0),
  val magRightDb: FloatArray = FloatArray(0),
)

data class SpatialUiState(
  val backendMode: OpenJocBackendMode = OpenJocNativeBridge.backendMode,
  val demoTracks: List<SpatialTrack> = DemoAtmosStreamGenerator.builtInDemoTracks(),
  val importedTracks: List<SpatialTrack> = emptyList(),
  val favoriteTrackIds: Set<String> = emptySet(),
  val playlists: List<UserPlaylist> = emptyList(),
  val activeTrack: SpatialTrack = DemoAtmosStreamGenerator.builtInDemoTracks().first(),
  val isPlaying: Boolean = false,
  val positionMs: Long = 0L,
  val durationMs: Long = 180_000L,
  val isShuffleEnabled: Boolean = false,
  val repeatMode: RepeatMode = RepeatMode.ALL,
  val libraryTab: LibraryTab = LibraryTab.SONGS,
  val libraryFilter: LibraryFilter = LibraryFilter.ALL,
  val librarySearchQuery: String = "",
  val isScanningLibrary: Boolean = false,
  val scanProcessed: Int = 0,
  val scanTotal: Int = 0,
  val config: BinauralRenderConfig = BinauralRenderConfig(),
  val telemetry: BinauralTelemetry = BinauralTelemetry(),
  val jocSummary: JocExtractionSummary = JocExtractionSummary(),
  val headTrackingEnabled: Boolean = false,
  val isGyroscopeAvailable: Boolean = false,
  /** Secondary visualization feature — hidden by default for low resource usage. */
  val showSpatialScene: Boolean = false,
  val domeCameraMode: DomeCameraMode = DomeCameraMode.PERSPECTIVE,
  val hrtfProbe: HrtfProbeSnapshot = HrtfProbeSnapshot(),
  val customSofa: CustomSofaDataset? = null,
  val selfTestReport: StreamAnalysisReport? = null,
  val inspectedTrack: SpatialTrack? = null,
  val statusMessage: String? = null,
) {
  val allTracks: List<SpatialTrack>
    get() = importedTracks + demoTracks

  val filteredTracks: List<SpatialTrack>
    get() {
      val q = librarySearchQuery.trim()
      return allTracks.filter { track ->
        val matchesFilter =
          when (libraryFilter) {
            LibraryFilter.ALL -> true
            LibraryFilter.EAC3_JOC ->
              track.formatBadge.contains("JOC", ignoreCase = true) ||
                track.analysisReport?.isEac3JocDetected == true
            LibraryFilter.LOSSLESS ->
              track.formatBadge in setOf("FLAC", "ALAC", "WAV", "ADM WAV")
            LibraryFilter.M4A_IMPORTED -> !track.isDemo
            LibraryFilter.FAVORITES -> track.id in favoriteTrackIds
            LibraryFilter.DEMOS -> track.isDemo
          }
        val matchesQuery =
          q.isEmpty() ||
            track.title.contains(q, ignoreCase = true) ||
            track.artist.contains(q, ignoreCase = true) ||
            track.album.contains(q, ignoreCase = true) ||
            track.genre.contains(q, ignoreCase = true) ||
            track.formatBadge.contains(q, ignoreCase = true) ||
            track.channelBadge.contains(q, ignoreCase = true)
        matchesFilter && matchesQuery
      }
    }
}

class SpatialPlayerViewModel(application: Application) : AndroidViewModel(application) {
  private val prefsRepo = SpatialPreferencesRepository(application)
  private val hrtfDb = HrtfDatabase(sampleRateHz = BinauralAudioPlayer.SAMPLE_RATE, filterLength = 32)

  private val _uiState = MutableStateFlow(SpatialUiState())
  val uiState: StateFlow<SpatialUiState> = _uiState.asStateFlow()

  private val headTracker =
    HeadTrackerSensorManager(application) { pose ->
      if (_uiState.value.headTrackingEnabled) {
        applyHeadPose(pose)
      }
    }

  private var loadedTrackId: String? = null
  private var lastNotifSyncMs: Long = 0L
  private var lastNotifPlaying: Boolean = false
  private var lastNotifTrackId: String? = null
  private var isAppInBackground: Boolean = false

  private val audioPlayer =
    BinauralAudioPlayer(
      context = application,
      onTelemetry = { tel -> _uiState.update { it.copy(telemetry = tel) } },
      onJocSummaryChanged = { summary -> _uiState.update { it.copy(jocSummary = summary) } },
      onPositionChanged = { pos, dur ->
        _uiState.update { it.copy(positionMs = pos, durationMs = dur.coerceAtLeast(1L)) }
        syncNotification(force = false)
      },
      onPlaybackFinished = { handleTrackEnded() },
      onError = { msg ->
        _uiState.update { it.copy(isPlaying = false, statusMessage = msg) }
        syncNotification(force = true)
      },
    )

  init {
    audioPlayer.setTelemetryEnabled(false)
    PlaybackControlBridge.listener =
      object : PlaybackControlBridge.Listener {
        override fun onRemotePlay() {
          viewModelScope.launch {
            if (!_uiState.value.isPlaying) togglePlayPause()
          }
        }

        override fun onRemotePause() {
          viewModelScope.launch {
            if (_uiState.value.isPlaying) togglePlayPause()
          }
        }

        override fun onRemoteTogglePlayPause() {
          viewModelScope.launch { togglePlayPause() }
        }

        override fun onRemoteNext() {
          viewModelScope.launch { nextTrack() }
        }

        override fun onRemotePrevious() {
          viewModelScope.launch { previousTrack() }
        }

        override fun onRemoteSeekTo(positionMs: Long) {
          viewModelScope.launch { seekTo(positionMs) }
        }

        override fun onRemoteStop() {
          viewModelScope.launch {
            audioPlayer.stop()
            loadedTrackId = null
            _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
            PlaybackNotificationService.stopService(getApplication())
          }
        }
      }
    _uiState.update {
      it.copy(
        isGyroscopeAvailable = headTracker.isHardwareAvailable,
        hrtfProbe = computeProbe(it.config.hrtfProfile, 45f, 20f, null),
      )
    }

    viewModelScope.launch {
      val saved = prefsRepo.preferencesFlow.first()
      audioPlayer.updateConfig(saved.config)
      audioPlayer.setTelemetryEnabled(saved.showSpatialScene)
      val initialTrack = saved.importedTracks.firstOrNull() ?: _uiState.value.activeTrack
      _uiState.update {
        it.copy(
          config = saved.config,
          importedTracks = saved.importedTracks,
          favoriteTrackIds = saved.favoriteTrackIds,
          playlists = saved.playlists,
          showSpatialScene = saved.showSpatialScene,
          activeTrack = initialTrack,
          durationMs = initialTrack.durationMs.coerceAtLeast(1L),
          hrtfProbe = computeProbe(saved.config.hrtfProfile, it.hrtfProbe.azimuthDeg, it.hrtfProbe.elevationDeg, it.customSofa),
        )
      }
    }
  }

  fun togglePlayPause() {
    val state = _uiState.value
    if (state.isPlaying) {
      audioPlayer.pause()
      _uiState.update { it.copy(isPlaying = false) }
      syncNotification(force = true)
    } else {
      val atEnd = state.positionMs >= (state.durationMs - 250L).coerceAtLeast(0L)
      val resumed =
        !atEnd && loadedTrackId == state.activeTrack.id && audioPlayer.resume()
      if (!resumed) {
        val pos = if (atEnd) 0L else state.positionMs
        loadedTrackId = state.activeTrack.id
        audioPlayer.playTrack(state.activeTrack, pos)
      }
      _uiState.update { it.copy(isPlaying = true) }
      syncNotification(force = true)
    }
  }

  fun selectAndPlayTrack(track: SpatialTrack) {
    loadedTrackId = track.id
    _uiState.update {
      it.copy(
        activeTrack = track,
        positionMs = 0L,
        durationMs = track.durationMs.coerceAtLeast(1L),
        isPlaying = true,
        jocSummary = JocExtractionSummary(),
      )
    }
    audioPlayer.playTrack(track, 0L)
    syncNotification(force = true)
  }

  fun playAllFiltered() {
    val list = _uiState.value.filteredTracks
    if (list.isEmpty()) return
    selectAndPlayTrack(list.first())
  }

  fun shufflePlayAll() {
    val list = _uiState.value.filteredTracks
    if (list.isEmpty()) return
    _uiState.update { it.copy(isShuffleEnabled = true) }
    selectAndPlayTrack(list.random())
  }

  fun nextTrack() {
    val all = _uiState.value.filteredTracks.ifEmpty { _uiState.value.allTracks }
    if (all.isEmpty()) return
    val next =
      if (_uiState.value.isShuffleEnabled && all.size > 1) {
        all.filterNot { it.id == _uiState.value.activeTrack.id }.random()
      } else {
        val idx = all.indexOfFirst { it.id == _uiState.value.activeTrack.id }
        all[(idx + 1) % all.size]
      }
    selectAndPlayTrack(next)
  }

  fun previousTrack() {
    if (_uiState.value.positionMs > 4000L) {
      seekTo(0L)
      return
    }
    val all = _uiState.value.filteredTracks.ifEmpty { _uiState.value.allTracks }
    if (all.isEmpty()) return
    val idx = all.indexOfFirst { it.id == _uiState.value.activeTrack.id }
    val prev = all[(idx - 1 + all.size) % all.size]
    selectAndPlayTrack(prev)
  }

  private fun handleTrackEnded() {
    when (_uiState.value.repeatMode) {
      RepeatMode.ONE -> selectAndPlayTrack(_uiState.value.activeTrack)
      RepeatMode.ALL -> nextTrack()
      RepeatMode.OFF -> {
        val all = _uiState.value.filteredTracks.ifEmpty { _uiState.value.allTracks }
        val idx = all.indexOfFirst { it.id == _uiState.value.activeTrack.id }
        if (idx >= 0 && idx < all.lastIndex) {
          selectAndPlayTrack(all[idx + 1])
        } else {
          audioPlayer.pause()
          _uiState.update { it.copy(isPlaying = false, positionMs = 0L) }
        }
      }
    }
  }

  fun toggleShuffle() {
    _uiState.update { it.copy(isShuffleEnabled = !it.isShuffleEnabled) }
  }

  fun cycleRepeatMode() {
    _uiState.update {
      val next =
        when (it.repeatMode) {
          RepeatMode.OFF -> RepeatMode.ALL
          RepeatMode.ALL -> RepeatMode.ONE
          RepeatMode.ONE -> RepeatMode.OFF
        }
      it.copy(repeatMode = next)
    }
  }

  fun toggleFavorite(trackId: String) {
    val updated =
      _uiState.value.favoriteTrackIds.toMutableSet().apply {
        if (!add(trackId)) remove(trackId)
      }
    _uiState.update { it.copy(favoriteTrackIds = updated) }
    viewModelScope.launch { prefsRepo.saveFavoriteIds(updated) }
  }

  fun setLibraryTab(tab: LibraryTab) {
    _uiState.update { it.copy(libraryTab = tab) }
  }

  fun setLibraryFilter(filter: LibraryFilter) {
    _uiState.update { it.copy(libraryFilter = filter) }
  }

  fun setLibrarySearchQuery(query: String) {
    _uiState.update { it.copy(librarySearchQuery = query) }
  }

  fun playCollection(tracks: List<SpatialTrack>, shuffle: Boolean = false) {
    if (tracks.isEmpty()) return
    _uiState.update { it.copy(isShuffleEnabled = shuffle) }
    val target = if (shuffle) tracks.random() else tracks.first()
    selectAndPlayTrack(target)
  }

  fun createPlaylist(rawName: String, initialTrackId: String? = null) {
    val name = rawName.trim()
    if (name.isEmpty()) return
    val initialIds = if (initialTrackId != null) listOf(initialTrackId) else emptyList()
    val newPl = UserPlaylist(id = "pl_${UUID.randomUUID()}", name = name, trackIds = initialIds)
    val updated = listOf(newPl) + _uiState.value.playlists
    val msg =
      if (initialTrackId != null) "Playlist \"$name\" creada con la canción añadida"
      else "Playlist \"$name\" creada"
    _uiState.update { it.copy(playlists = updated, statusMessage = msg) }
    viewModelScope.launch { prefsRepo.savePlaylists(updated) }
  }

  fun renamePlaylist(playlistId: String, rawName: String) {
    val name = rawName.trim()
    if (name.isEmpty()) return
    val updated = _uiState.value.playlists.map { if (it.id == playlistId) it.copy(name = name) else it }
    _uiState.update { it.copy(playlists = updated) }
    viewModelScope.launch { prefsRepo.savePlaylists(updated) }
  }

  fun deletePlaylist(playlistId: String) {
    val updated = _uiState.value.playlists.filterNot { it.id == playlistId }
    _uiState.update { it.copy(playlists = updated, statusMessage = "Playlist eliminada") }
    viewModelScope.launch { prefsRepo.savePlaylists(updated) }
  }

  fun addTrackToPlaylist(playlistId: String, trackId: String) {
    var targetName = ""
    val updated =
      _uiState.value.playlists.map { pl ->
        if (pl.id == playlistId) {
          targetName = pl.name
          if (trackId in pl.trackIds) pl else pl.copy(trackIds = pl.trackIds + trackId)
        } else pl
      }
    _uiState.update {
      it.copy(
        playlists = updated,
        statusMessage = if (targetName.isNotBlank()) "Añadida a \"$targetName\"" else null,
      )
    }
    viewModelScope.launch { prefsRepo.savePlaylists(updated) }
  }

  fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
    val updated =
      _uiState.value.playlists.map { pl ->
        if (pl.id == playlistId) pl.copy(trackIds = pl.trackIds - trackId) else pl
      }
    _uiState.update { it.copy(playlists = updated) }
    viewModelScope.launch { prefsRepo.savePlaylists(updated) }
  }

  fun scanDeviceLibrary() {
    if (_uiState.value.isScanningLibrary) return
    viewModelScope.launch {
      _uiState.update { it.copy(isScanningLibrary = true, scanProcessed = 0, scanTotal = 0) }
      val ctx = getApplication<Application>()
      val scanned =
        withContext(Dispatchers.IO) {
          DeviceMusicScanner.scanDeviceMusic(ctx) { done, total ->
            _uiState.update { it.copy(scanProcessed = done, scanTotal = total) }
          }
        }
      val existing = _uiState.value.importedTracks
      val scannedUris = scanned.mapNotNull { it.uriString }.toSet()
      val merged = scanned + existing.filterNot { it.uriString in scannedUris }
      val newCount = scanned.count { t -> existing.none { it.uriString == t.uriString } }
      _uiState.update {
        it.copy(
          isScanningLibrary = false,
          scanProcessed = scanned.size,
          scanTotal = scanned.size,
          importedTracks = merged,
          statusMessage =
            when {
              scanned.isEmpty() -> "No se encontraron archivos de música en el dispositivo."
              newCount > 0 -> "Escaneo listo: $newCount nuevas (${scanned.size} encontradas)."
              else -> "Biblioteca actualizada (${scanned.size} canciones en el dispositivo)."
            },
        )
      }
      prefsRepo.saveImportedTracks(merged)
    }
  }

  fun setShowSpatialScene(show: Boolean) {
    audioPlayer.setTelemetryEnabled(show)
    _uiState.update { it.copy(showSpatialScene = show) }
    viewModelScope.launch { prefsRepo.saveShowSpatialScene(show) }
  }

  fun setAppInBackground(inBackground: Boolean) {
    isAppInBackground = inBackground
    audioPlayer.setAppInBackground(inBackground)
  }

  fun inspectTrack(track: SpatialTrack?) {
    _uiState.update { it.copy(inspectedTrack = track) }
  }

  fun seekTo(positionMs: Long) {
    val dur = _uiState.value.durationMs.coerceAtLeast(1L)
    val clamped = positionMs.coerceIn(0L, dur)
    _uiState.update { it.copy(positionMs = clamped) }
    audioPlayer.seekTo(clamped)
    syncNotification(force = true)
  }

  fun setDomeCameraMode(mode: DomeCameraMode) {
    _uiState.update { it.copy(domeCameraMode = mode) }
  }

  fun setHrtfProfile(profile: HrtfProfile) {
    updateConfigAndSave { it.copy(hrtfProfile = profile) }
  }

  fun setSpeakerLayout(layout: SpeakerLayoutPreset) {
    updateConfigAndSave { it.copy(speakerLayout = layout) }
  }

  fun setRoomAmbience(value: Float) {
    updateConfigAndSave { it.copy(roomAmbience = value.coerceIn(0f, 1f)) }
  }

  fun setLfeLevelDb(value: Float) {
    updateConfigAndSave { it.copy(lfeLevelDb = value.coerceIn(-12f, 6f)) }
  }

  fun setObjectSpread(value: Float) {
    updateConfigAndSave { it.copy(objectSpreadScale = value.coerceIn(0.5f, 2.0f)) }
  }

  fun setCrossfeed(value: Float) {
    updateConfigAndSave { it.copy(crossfeedAmount = value.coerceIn(0f, 1f)) }
  }

  fun toggleBypassStereo() {
    updateConfigAndSave { it.copy(bypassToStereo = !it.bypassToStereo) }
  }

  fun setOutputMode(mode: OpenJocOutputMode) {
    updateConfigAndSave { it.copy(bypassToStereo = (mode == OpenJocOutputMode.STEREO_SPEAKERS)) }
  }

  fun setDialnormMode(mode: DialnormMode) {
    updateConfigAndSave { it.copy(dialnormMode = mode) }
  }

  fun setOutputGainDb(gainDb: Float) {
    val snapped = (Math.round(gainDb.coerceIn(-12f, 12f) * 2f) / 2f)
    updateConfigAndSave { it.copy(outputGainDb = snapped) }
  }

  fun resetOutputGain() {
    updateConfigAndSave { it.copy(outputGainDb = 0.0f) }
  }

  fun setJocObjectsEnabled(enabled: Boolean) {
    updateConfigAndSave { it.copy(enableJocObjects = enabled) }
  }

  fun setHeadTrackingEnabled(enabled: Boolean) {
    if (enabled && !headTracker.isHardwareAvailable) {
      _uiState.update {
        it.copy(
          headTrackingEnabled = false,
          statusMessage = "No 3DoF gyroscope detected on this device; manual Yaw/Pitch controls are active.",
        )
      }
      return
    }
    _uiState.update { it.copy(headTrackingEnabled = enabled) }
    if (enabled) headTracker.start() else headTracker.stop()
  }

  fun recenterHeadPose() {
    if (_uiState.value.headTrackingEnabled) {
      headTracker.recenter()
    } else {
      applyHeadPose(HeadPose(0f, 0f, 0f, HeadPoseSource.LOCKED))
    }
  }

  fun setManualHeadPose(yawDeg: Float, pitchDeg: Float, rollDeg: Float = _uiState.value.config.headPose.rollDeg) {
    if (_uiState.value.headTrackingEnabled) {
      headTracker.stop()
      _uiState.update { it.copy(headTrackingEnabled = false) }
    }
    applyHeadPose(
      HeadPose(
        yawDeg = yawDeg.coerceIn(-180f, 180f),
        pitchDeg = pitchDeg.coerceIn(-65f, 65f),
        rollDeg = rollDeg.coerceIn(-45f, 45f),
        source = HeadPoseSource.MANUAL,
      )
    )
  }

  fun updateHrtfProbe(azimuthDeg: Float, elevationDeg: Float) {
    val state = _uiState.value
    _uiState.update {
      it.copy(hrtfProbe = computeProbe(state.config.hrtfProfile, azimuthDeg, elevationDeg, state.customSofa))
    }
  }

  fun runBitstreamSelfTest() {
    viewModelScope.launch(Dispatchers.Default) {
      val report = Eac3JocBitstreamParser.runBitstreamSelfTest()
      _uiState.update {
        it.copy(
          selfTestReport = report,
          statusMessage = "Verified ${report.syncFramesScanned} E-AC-3 JOC frames (${report.emdfPacketsFound} EMDF packets).",
        )
      }
    }
  }

  fun importAudioDocuments(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      val ctx = getApplication<Application>()
      val addedTracks =
        withContext(Dispatchers.IO) {
          uris.map { uri ->
            runCatching {
              ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            AudioMetadataDecoder.decodeTrack(context = ctx, uri = uri)
          }
        }

      val existing = _uiState.value.importedTracks
      val newUris = addedTracks.mapNotNull { it.uriString }.toSet()
      val merged = addedTracks + existing.filterNot { it.uriString in newUris }
      _uiState.update {
        it.copy(
          importedTracks = merged,
          statusMessage =
            if (addedTracks.size == 1) "Añadida \"${addedTracks.first().title}\" (${addedTracks.first().formatBadge})"
            else "Añadidas ${addedTracks.size} canciones a tu biblioteca",
        )
      }
      prefsRepo.saveImportedTracks(merged)
    }
  }

  fun importSofaFile(uri: Uri) {
    viewModelScope.launch {
      val result =
        withContext(Dispatchers.IO) {
          val name = queryFileName(uri) ?: "custom.sofa"
          val bytes = readHeaderSample(uri, maxBytes = 512 * 1024)
          SofaHrtfParser.parse(name, bytes)
        }
      result
        .onSuccess { dataset ->
          _uiState.update {
            val newCfg = it.config.copy(hrtfProfile = HrtfProfile.CUSTOM_SOFA, customSofa = dataset)
            audioPlayer.updateConfig(newCfg)
            it.copy(
              config = newCfg,
              customSofa = dataset,
              hrtfProbe = computeProbe(HrtfProfile.CUSTOM_SOFA, it.hrtfProbe.azimuthDeg, it.hrtfProbe.elevationDeg, dataset),
              statusMessage = dataset.summary,
            )
          }
          prefsRepo.saveConfig(_uiState.value.config)
        }
        .onFailure { err ->
          _uiState.update { it.copy(statusMessage = err.message ?: "Could not load SOFA/HRIR dataset.") }
        }
    }
  }

  fun removeImportedTrack(trackId: String) {
    val updated = _uiState.value.importedTracks.filterNot { it.id == trackId }
    val updatedFavs = _uiState.value.favoriteTrackIds - trackId
    _uiState.update { state ->
      val nextActive =
        if (state.activeTrack.id == trackId) (updated.firstOrNull() ?: state.demoTracks.first())
        else state.activeTrack
      if (state.activeTrack.id == trackId && state.isPlaying) {
        audioPlayer.playTrack(nextActive, 0L)
      }
      state.copy(importedTracks = updated, favoriteTrackIds = updatedFavs, activeTrack = nextActive)
    }
    viewModelScope.launch {
      prefsRepo.saveImportedTracks(updated)
      prefsRepo.saveFavoriteIds(updatedFavs)
    }
  }

  fun dismissStatusMessage() {
    _uiState.update { it.copy(statusMessage = null) }
  }

  private fun applyHeadPose(pose: HeadPose) {
    val updated = _uiState.value.config.copy(headPose = pose)
    audioPlayer.updateConfig(updated)
    _uiState.update { it.copy(config = updated) }
  }

  private fun updateConfigAndSave(transform: (BinauralRenderConfig) -> BinauralRenderConfig) {
    val next = transform(_uiState.value.config)
    audioPlayer.updateConfig(next)
    _uiState.update {
      it.copy(
        config = next,
        hrtfProbe = computeProbe(next.hrtfProfile, it.hrtfProbe.azimuthDeg, it.hrtfProbe.elevationDeg, it.customSofa),
      )
    }
    viewModelScope.launch { prefsRepo.saveConfig(next) }
  }

  private fun computeProbe(
    profile: HrtfProfile,
    az: Float,
    el: Float,
    customSofa: CustomSofaDataset?,
  ): HrtfProbeSnapshot {
    val pair = hrtfDb.evaluate(profile, az, el, customSofa)
    val (curveL, curveR) = hrtfDb.evaluateMagnitudeCurveDb(profile, az, el, customSofa)
    return HrtfProbeSnapshot(
      azimuthDeg = az,
      elevationDeg = el,
      itdMicros = pair.itdMicros,
      ildDb = pair.ildDb,
      frequenciesHz = hrtfDb.getPlotFrequencies(),
      magLeftDb = curveL,
      magRightDb = curveR,
    )
  }

  private fun queryFileName(uri: Uri): String? {
    val cr = getApplication<Application>().contentResolver
    return cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0) else null
    }
  }

  private fun readHeaderSample(uri: Uri, maxBytes: Int): ByteArray {
    val cr = getApplication<Application>().contentResolver
    return cr.openInputStream(uri)?.use { stream ->
      val out = ByteArray(maxBytes)
      var total = 0
      while (total < maxBytes) {
        val read = stream.read(out, total, maxBytes - total)
        if (read <= 0) break
        total += read
      }
      if (total == maxBytes) out else out.copyOf(total)
    } ?: ByteArray(0)
  }

  private fun syncNotification(force: Boolean) {
    val state = _uiState.value
    val now = SystemClock.elapsedRealtime()
    val stateChanged =
      state.isPlaying != lastNotifPlaying || state.activeTrack.id != lastNotifTrackId
    val minIntervalMs = if (isAppInBackground) 8_000L else 4_000L
    if (!force && !stateChanged && now - lastNotifSyncMs < minIntervalMs) return
    if (!state.isPlaying && lastNotifTrackId == null && !force) return
    lastNotifSyncMs = now
    lastNotifPlaying = state.isPlaying
    lastNotifTrackId = state.activeTrack.id
    PlaybackNotificationService.sync(
      context = getApplication(),
      track = state.activeTrack,
      isPlaying = state.isPlaying,
      positionMs = state.positionMs,
      durationMs = state.durationMs,
    )
  }

  override fun onCleared() {
    super.onCleared()
    PlaybackControlBridge.listener = null
    PlaybackNotificationService.stopService(getApplication())
    headTracker.stop()
    audioPlayer.release()
  }
}
