package com.example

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.example.ui.screens.BinauralScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.StageScreen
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
    NavDestination(ROUTE_LIBRARY, "Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    NavDestination(ROUTE_PLAYER, "Player", Icons.Outlined.PlayCircle, Icons.Rounded.PlayCircle),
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

  // Zero-permission Storage Access Framework pickers (supports multi-select .m4a albums!)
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
                onPlayAll = {
                  vm.playAllFiltered()
                  navigateTo(ROUTE_PLAYER)
                },
                onShuffleAll = {
                  vm.shufflePlayAll()
                  navigateTo(ROUTE_PLAYER)
                },
                onToggleFavorite = vm::toggleFavorite,
                onRemoveTrack = vm::removeImportedTrack,
                onInspectTrack = vm::inspectTrack,
                onFilterChange = vm::setLibraryFilter,
                onSearchChange = vm::setLibrarySearchQuery,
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
                onSelectHrtf = vm::setHrtfProfile,
                onSelectLayout = vm::setSpeakerLayout,
                onImportSofa = launchSofaPicker,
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

    // On-demand Stream / Bitstream Metadata Sheet (keeps main UI clean & low-overhead)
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
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.GraphicEq,
          contentDescription = null,
          tint = AtmosCyan,
          modifier = Modifier.size(22.dp),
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
          Text(
            text = "${track.formatBadge} · ${track.channelBadge}",
            style = MaterialTheme.typography.labelSmall,
            color = AtmosCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(onClick = onPlayPause, modifier = Modifier.testTag("mini_play_pause_button")) {
          Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            tint = StudioInk,
          )
        }
        IconButton(onClick = onNext, modifier = Modifier.testTag("mini_next_button")) {
          Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = "Next track",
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
    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(text = track.title, style = MaterialTheme.typography.titleLarge, color = StudioInk)
    Text(text = track.artist, style = MaterialTheme.typography.bodyMedium, color = StudioInkSecondary)
    HorizontalDivider(color = StudioHairline)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      DetailStat("FORMAT", track.formatBadge, AtmosCyan)
      DetailStat("LAYOUT", track.channelBadge, HeightViolet)
      DetailStat("RATE", "${track.sampleRateHz / 1000} kHz", MeterGreen)
      DetailStat("BITRATE", if (track.bitrateKbps > 0) "${track.bitrateKbps}k" else "VBR", ObjectAmber)
    }

    if (liveJocSummary != null && liveJocSummary.isEac3Stream) {
      HorizontalDivider(color = StudioHairline)
      Text(
        text = "Live JOC Mode: ${if (jocEnabled) liveJocSummary.modeLabel else "5.1 Core Only (disabled)"}",
        style = MaterialTheme.typography.labelMedium,
        color = if (jocEnabled) ObjectAmber else StudioInkSecondary,
      )
      Text(
        text = "Parsed: ${liveJocSummary.framesParsed} frames · EMDF: ${liveJocSummary.emdfPackets} · OAMD: ${liveJocSummary.oamdPackets} · JOC: ${liveJocSummary.jocPackets}",
        style = MaterialTheme.typography.labelSmall,
        color = AtmosCyan,
      )
      if (liveJocSummary.activeDynamicObjectCount > 0 || liveJocSummary.jocDeclaredObjects > 0) {
        Text(
          text = "Active OAMD objects: ${liveJocSummary.activeDynamicObjectCount} · JOC declared: ${liveJocSummary.jocDeclaredObjects}",
          style = MaterialTheme.typography.labelSmall,
          color = MeterGreen,
        )
      }
      Text(
        text = "Pure-Kotlin EMDF/OAMD extraction + 7.1.4 height reconstruction runs atop FFmpeg's 5.1 core. Sample-exact JOC QMF matrix inversion requires dropping in a native libopenjoc.so.",
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    }

    if (rep != null) {
      HorizontalDivider(color = StudioHairline)
      Text(
        text = "Container: ${rep.containerFormat} · BSID: ${rep.bsid} · Dialnorm: ${rep.dialnormDb} dB",
        style = MaterialTheme.typography.labelSmall,
        color = StudioInkSecondary,
      )
      Text(
        text = "Syncframes: ${rep.syncFramesScanned} · EMDF: ${rep.emdfPacketsFound} · JOC: ${rep.jocPacketsFound} · OAMD: ${rep.oamdPacketsFound}",
        style = MaterialTheme.typography.labelSmall,
        color = AtmosCyan,
      )
      Text(
        text = rep.diagnosticNotes,
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    } else if (liveJocSummary == null || !liveJocSummary.isEac3Stream) {
      Text(
        text = "Built-in OpenJOC 7.1.4 + dynamic object reference stream synthesized locally at 48 kHz.",
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
      )
    }
    Spacer(modifier = Modifier.height(20.dp))
  }
}

@Composable
private fun DetailStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = StudioInkMuted)
    Text(text = value, style = MaterialTheme.typography.labelMedium, color = color)
  }
}
