package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.openjoc.JocExtractionSummary
import com.example.openjoc.SpatialTrack
import com.example.ui.SpatialPlayerViewModel
import com.example.ui.components.TrackArtwork
import com.example.ui.screens.BinauralScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.StageScreen
import com.example.ui.screens.formatDuration
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.HeightViolet
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SpatialJocTheme
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSecondary
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceLow
import kotlinx.coroutines.launch

private const val ROUTE_LIBRARY = "library"
private const val ROUTE_PLAYER = "player"
private const val ROUTE_AUDIO = "audio"

private data class NavDestination(
  val route: String,
  val label: String,
  val icon: ImageVector,
  val selectedIcon: ImageVector,
)

private val Destinations =
  listOf(
    NavDestination(ROUTE_LIBRARY, "Biblioteca", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    NavDestination(ROUTE_PLAYER, "Reproductor", Icons.Outlined.PlayCircle, Icons.Rounded.PlayCircle),
    NavDestination(ROUTE_AUDIO, "Audio", Icons.Outlined.Tune, Icons.Rounded.Tune),
  )

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      SpatialJocTheme {
        SpatialJocApp()
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpatialJocApp(vm: SpatialPlayerViewModel = viewModel()) {
  val state by vm.uiState.collectAsStateWithLifecycle()
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: ROUTE_LIBRARY
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val lifecycleOwner = LocalLifecycleOwner.current

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> vm.setAppInBackground(false)
        Lifecycle.Event.ON_STOP -> vm.setAppInBackground(true)
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val audioPermission =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_AUDIO
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        vm.scanDeviceLibrary()
      } else {
        scope.launch {
          snackbarHostState.showSnackbar(
            "Permiso denegado. Puedes añadir canciones manualmente usando el botón \"Añadir\"."
          )
        }
      }
    }

  val requestScanDevice = {
    val hasPermission =
      ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
    if (hasPermission) {
      vm.scanDeviceLibrary()
    } else {
      permissionLauncher.launch(audioPermission)
    }
  }

  // Zero-permission Storage Access Framework pickers (supports multi-select audio albums)
  val openAudioLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) vm.importAudioDocuments(uris)
    }
  val openSofaLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      uri?.let { vm.importSofaFile(it) }
    }

  val launchAudioPicker = {
    openAudioLauncher.launch(arrayOf("audio/*", "video/mp4", "application/octet-stream", "*/*"))
  }
  val launchSofaPicker = {
    openSofaLauncher.launch(arrayOf("*/*"))
  }

  var askedPostNotifications by remember { mutableStateOf(false) }
  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  LaunchedEffect(state.isPlaying) {
    if (
      state.isPlaying &&
        !askedPostNotifications &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    ) {
      val granted =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
      askedPostNotifications = true
      if (!granted) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  LaunchedEffect(state.statusMessage) {
    state.statusMessage?.let { msg ->
      snackbarHostState.showSnackbar(msg)
      vm.dismissStatusMessage()
    }
  }

  fun navigateTo(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      containerColor = ObsidianCanvas,
      contentWindowInsets = WindowInsets(0),
      snackbarHost = {
        SnackbarHost(snackbarHostState) { data ->
          Snackbar(
            snackbarData = data,
            containerColor = StudioSurfaceHigh,
            contentColor = StudioInk,
            actionColor = AtmosCyan,
            shape = RoundedCornerShape(14.dp),
          )
        }
      },
      bottomBar = {
        Column {
          // Persistent Mini-Player on Library & Audio tabs
          if (currentRoute != ROUTE_PLAYER) {
            MiniPlayerBar(
              track = state.activeTrack,
              isPlaying = state.isPlaying,
              progress = (state.positionMs.toFloat() / state.durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f),
              onOpenPlayer = { navigateTo(ROUTE_PLAYER) },
              onPlayPause = vm::togglePlayPause,
              onNext = vm::nextTrack,
            )
          }

          if (!useRail) {
            NavigationBar(
              containerColor = StudioSurfaceLow,
              windowInsets = WindowInsets.navigationBars,
            ) {
              Destinations.forEach { dest ->
                val selected = currentRoute == dest.route
                NavigationBarItem(
                  selected = selected,
                  onClick = { navigateTo(dest.route) },
                  icon = {
                    Icon(
                      imageVector = if (selected) dest.selectedIcon else dest.icon,
                      contentDescription = dest.label,
                    )
                  },
                  label = { Text(dest.label) },
                  colors =
                    NavigationBarItemDefaults.colors(
                      selectedIconColor = AtmosCyan,
                      selectedTextColor = AtmosCyan,
                      indicatorColor = AtmosCyanContainer,
                      unselectedIconColor = StudioInkMuted,
                      unselectedTextColor = StudioInkMuted,
                    ),
                  modifier = Modifier.testTag("nav_${dest.route}"),
                )
              }
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(innerPadding)) {
        if (useRail) {
          NavigationRail(
            containerColor = StudioSurfaceLow,
            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
          ) {
            Destinations.forEach { dest ->
              val selected = currentRoute == dest.route
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.icon,
                    contentDescription = dest.label,
                  )
                },
                label = { Text(dest.label) },
                colors =
                  NavigationRailItemDefaults.colors(
                    selectedIconColor = AtmosCyan,
                    selectedTextColor = AtmosCyan,
                    indicatorColor = AtmosCyanContainer,
                    unselectedIconColor = StudioInkMuted,
                    unselectedTextColor = StudioInkMuted,
                  ),
                modifier = Modifier.testTag("nav_rail_${dest.route}"),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          NavHost(navController = navController, startDestination = ROUTE_LIBRARY) {
            composable(ROUTE_LIBRARY) {
              LibraryScreen(
                state = state,
                onSelectTrack = { track ->
                  vm.selectAndPlayTrack(track)
                  navigateTo(ROUTE_PLAYER)
                },
                onOpenFiles = launchAudioPicker,
                onScanDevice = requestScanDevice,
                onPlayAll = {
                  vm.playAllFiltered()
                  navigateTo(ROUTE_PLAYER)
                },
                onShuffleAll = {
                  vm.shufflePlayAll()
                  navigateTo(ROUTE_PLAYER)
                },
                onPlayCollection = { tracks, shuffle ->
                  vm.playCollection(tracks, shuffle)
                  navigateTo(ROUTE_PLAYER)
                },
                onToggleFavorite = vm::toggleFavorite,
                onRemoveTrack = vm::removeImportedTrack,
                onInspectTrack = vm::inspectTrack,
                onTabChange = vm::setLibraryTab,
                onFilterChange = vm::setLibraryFilter,
                onSearchChange = vm::setLibrarySearchQuery,
                onCreatePlaylist = { name, trackId -> vm.createPlaylist(name, trackId) },
                onRenamePlaylist = vm::renamePlaylist,
                onDeletePlaylist = vm::deletePlaylist,
                onAddTrackToPlaylist = vm::addTrackToPlaylist,
                onRemoveTrackFromPlaylist = vm::removeTrackFromPlaylist,
              )
            }
            composable(ROUTE_PLAYER) {
              StageScreen(
                state = state,
                onPlayPause = vm::togglePlayPause,
                onPrevious = vm::previousTrack,
                onNext = vm::nextTrack,
                onSeek = vm::seekTo,
                onToggleShuffle = vm::toggleShuffle,
                onCycleRepeat = vm::cycleRepeatMode,
                onToggleFavorite = vm::toggleFavorite,
                onToggleBypass = vm::toggleBypassStereo,
                onToggleSpatialScene = vm::setShowSpatialScene,
                onCameraModeChange = vm::setDomeCameraMode,
                onRotateHead = { yawDelta, pitchDelta ->
                  vm.setManualHeadPose(
                    yawDeg = state.config.headPose.yawDeg + yawDelta,
                    pitchDeg = state.config.headPose.pitchDeg + pitchDelta,
                  )
                },
                onRecenterHead = vm::recenterHeadPose,
                onInspectActiveTrack = { vm.inspectTrack(state.activeTrack) },
              )
            }
            composable(ROUTE_AUDIO) {
              BinauralScreen(
                state = state,
                onSelectOutputMode = vm::setOutputMode,
                onSelectHrtf = vm::setHrtfProfile,
                onSelectLayout = vm::setSpeakerLayout,
                onImportSofa = launchSofaPicker,
                onSelectDialnormMode = vm::setDialnormMode,
                onOutputGainChange = vm::setOutputGainDb,
                onResetOutputGain = vm::resetOutputGain,
                onToggleJocObjects = vm::setJocObjectsEnabled,
                onToggleSpatialScene = vm::setShowSpatialScene,
                onToggleHeadTracking = vm::setHeadTrackingEnabled,
                onRecenterHead = vm::recenterHeadPose,
                onManualHeadPose = vm::setManualHeadPose,
                onUpdateProbe = vm::updateHrtfProbe,
                onRoomAmbienceChange = vm::setRoomAmbience,
                onLfeChange = vm::setLfeLevelDb,
                onSpreadChange = vm::setObjectSpread,
                onCrossfeedChange = vm::setCrossfeed,
                onRunSelfTest = vm::runBitstreamSelfTest,
              )
            }
          }
        }
      }
    }

    // Complete Decoded Metadata & Stream Diagnostics Sheet
    state.inspectedTrack?.let { track ->
      ModalBottomSheet(
        onDismissRequest = { vm.inspectTrack(null) },
        containerColor = StudioSurface,
      ) {
        TrackStreamDetailsSheet(
          track = track,
          liveJocSummary = if (track.id == state.activeTrack.id) state.jocSummary else null,
          jocEnabled = state.config.enableJocObjects,
        )
      }
    }
  }
}

@Composable
private fun MiniPlayerBar(
  track: SpatialTrack,
  isPlaying: Boolean,
  progress: Float,
  onOpenPlayer: () -> Unit,
  onPlayPause: () -> Unit,
  onNext: () -> Unit,
) {
  Surface(
    onClick = onOpenPlayer,
    color = StudioSurface,
    border = BorderStroke(1.dp, StudioHairline),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).testTag("mini_player_bar"),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        TrackArtwork(
          track = track,
          isPlaying = isPlaying,
          cornerRadius = 10.dp,
          iconSize = 20.dp,
          modifier = Modifier.size(44.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = track.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = StudioInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          val sub =
            buildString {
              append(track.artist.ifBlank { "Artista desconocido" })
              append(" · ")
              append(track.formatBadge)
            }
          Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = AtmosCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(onClick = onPlayPause, modifier = Modifier.testTag("mini_play_pause_button")) {
          Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
            tint = StudioInk,
          )
        }
        IconButton(onClick = onNext, modifier = Modifier.testTag("mini_next_button")) {
          Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = "Siguiente canción",
            tint = StudioInkSecondary,
          )
        }
      }
      LinearProgressIndicator(
        progress = { progress },
        color = AtmosCyan,
        trackColor = StudioSurfaceHigh,
        modifier = Modifier.fillMaxWidth().height(2.5.dp),
      )
    }
  }
}

@Composable
private fun TrackStreamDetailsSheet(
  track: SpatialTrack,
  liveJocSummary: JocExtractionSummary?,
  jocEnabled: Boolean,
) {
  val rep = track.analysisReport
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Cover art + Primary Title Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      TrackArtwork(
        track = track,
        cornerRadius = 14.dp,
        iconSize = 30.dp,
        modifier = Modifier.size(76.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = track.title,
          style = MaterialTheme.typography.titleLarge,
          color = StudioInk,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = track.artist.ifBlank { "Artista desconocido" },
          style = MaterialTheme.typography.bodyMedium,
          color = StudioInkSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (track.album.isNotBlank()) {
          Text(
            text = track.album,
            style = MaterialTheme.typography.bodySmall,
            color = AtmosCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    HorizontalDivider(color = StudioHairline)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      DetailStat("FORMATO", track.formatBadge, AtmosCyan)
      DetailStat("CANALES", track.channelBadge, HeightViolet)
      val khz =
        if (track.sampleRateHz % 1000 == 0) "${track.sampleRateHz / 1000} kHz"
        else "${"%.1f".format(track.sampleRateHz / 1000.0)} kHz"
      DetailStat("MUESTREO", khz, MeterGreen)
      DetailStat("BITRATE", if (track.bitrateKbps > 0) "${track.bitrateKbps} kbps" else "VBR", ObjectAmber)
    }

    HorizontalDivider(color = StudioHairline)
    Text(
      text = "METADATOS",
      style = MaterialTheme.typography.labelSmall,
      color = StudioInkMuted,
    )

    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(14.dp),
      color = StudioSurfaceHigh.copy(alpha = 0.65f),
      border = BorderStroke(1.dp, StudioHairline),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MetadataRow("Álbum", track.album.ifBlank { "—" })
        MetadataRow("Artista", track.artist.ifBlank { "—" })
        if (track.albumArtist.isNotBlank() && track.albumArtist != track.artist) {
          MetadataRow("Artista del álbum", track.albumArtist)
        }
        MetadataRow("Género", track.genre.ifBlank { "—" })
        if (track.year > 0) MetadataRow("Año", track.year.toString())
        val trackDisc =
          buildString {
            if (track.trackNumber > 0) append(track.trackNumber)
            if (track.discNumber > 0) {
              if (isNotEmpty()) append(" · ")
              append("Disco ${track.discNumber}")
            }
          }
        if (trackDisc.isNotEmpty()) MetadataRow("Pista", trackDisc)
        if (track.composer.isNotBlank()) MetadataRow("Compositor", track.composer)
        if (track.bitDepth > 0) MetadataRow("Profundidad", "${track.bitDepth}-bit")
        MetadataRow("Duración", formatDuration(track.durationMs))
        val sizeBytes = if (track.fileSizeBytes > 0L) track.fileSizeBytes else (rep?.fileSizeBytes ?: 0L)
        if (sizeBytes > 0L) MetadataRow("Tamaño", formatFileSize(sizeBytes))
      }
    }

    if (liveJocSummary != null && liveJocSummary.isEac3Stream) {
      HorizontalDivider(color = StudioHairline)
      Text(
        text = "Modo JOC en vivo: ${if (jocEnabled) liveJocSummary.modeLabel else "Solo núcleo 5.1 (desactivado)"}",
        style = MaterialTheme.typography.labelMedium,
        color = if (jocEnabled) ObjectAmber else StudioInkSecondary,
      )
      Text(
        text = "Analizados: ${liveJocSummary.framesParsed} frames · EMDF: ${liveJocSummary.emdfPackets} · OAMD: ${liveJocSummary.oamdPackets} · JOC: ${liveJocSummary.jocPackets}",
        style = MaterialTheme.typography.labelSmall,
        color = AtmosCyan,
      )
      if (liveJocSummary.activeDynamicObjectCount > 0 || liveJocSummary.jocDeclaredObjects > 0) {
        Text(
          text = "Objetos OAMD activos: ${liveJocSummary.activeDynamicObjectCount} · JOC declarados: ${liveJocSummary.jocDeclaredObjects}",
          style = MaterialTheme.typography.labelSmall,
          color = MeterGreen,
        )
      }
      Text(
        text = "La extracción EMDF/OAMD y reconstrucción de altura 7.1.4 se ejecuta en Kotlin sobre el núcleo 5.1 de FFmpeg.",
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    }

    if (rep != null) {
      HorizontalDivider(color = StudioHairline)
      Text(
        text = "Contenedor: ${rep.containerFormat} · Códec: ${rep.codecDetected}",
        style = MaterialTheme.typography.labelSmall,
        color = StudioInkSecondary,
      )
      if (rep.isEac3JocDetected || rep.emdfPacketsFound > 0) {
        Text(
          text = "BSID: ${rep.bsid} · Dialnorm: ${rep.dialnormDb} dB · Syncframes: ${rep.syncFramesScanned} · EMDF: ${rep.emdfPacketsFound} · JOC: ${rep.jocPacketsFound} · OAMD: ${rep.oamdPacketsFound}",
          style = MaterialTheme.typography.labelSmall,
          color = AtmosCyan,
        )
      }
      Text(
        text = rep.diagnosticNotes,
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    } else if (liveJocSummary == null || !liveJocSummary.isEac3Stream) {
      Text(
        text = "Pista demo OpenJOC 7.1.4 sintetizada localmente a 48 kHz.",
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    }
    Spacer(modifier = Modifier.height(20.dp))
  }
}

@Composable
private fun MetadataRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = StudioInkMuted,
      modifier = Modifier.padding(end = 12.dp),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      fontWeight = FontWeight.Medium,
      color = StudioInk,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun DetailStat(label: String, value: String, color: Color) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = StudioInkMuted)
    Text(text = value, style = MaterialTheme.typography.labelMedium, color = color)
  }
}

private fun formatFileSize(bytes: Long): String {
  if (bytes <= 0L) return "—"
  val kb = bytes / 1024.0
  val mb = kb / 1024.0
  return when {
    mb >= 1024.0 -> "${"%.2f".format(mb / 1024.0)} GB"
    mb >= 1.0 -> "${"%.1f".format(mb)} MB"
    else -> "${kb.toInt()} KB"
  }
}
