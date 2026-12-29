package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.ui.DomeCameraMode
import com.example.ui.RepeatMode
import com.example.ui.SpatialUiState
import com.example.ui.components.BinauralOutputMeters
import com.example.ui.components.SpatialSoundfieldDome
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.HeightViolet
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSecondary
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

/**
 * Clean, low-resource Now Playing screen tailored for `.m4a` (E-AC-3 JOC) music playback.
 * The 3D Spatial Scene / objects visualization is hidden by default and only rendered
 * when the user explicitly toggles the secondary scene button.
 */
@Composable
fun StageScreen(
  state: SpatialUiState,
  onPlayPause: () -> Unit,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
  onSeek: (Long) -> Unit,
  onToggleShuffle: () -> Unit,
  onCycleRepeat: () -> Unit,
  onToggleFavorite: (String) -> Unit,
  onToggleBypass: () -> Unit,
  onToggleSpatialScene: (Boolean) -> Unit,
  onCameraModeChange: (DomeCameraMode) -> Unit,
  onRotateHead: (yawDelta: Float, pitchDelta: Float) -> Unit,
  onRecenterHead: () -> Unit,
  onInspectActiveTrack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scrollState = rememberScrollState()
  val isFavorite = state.activeTrack.id in state.favoriteTrackIds

  Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .widthIn(max = 560.dp)
          .verticalScroll(scrollState)
          .padding(horizontal = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Top minimal player header
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column {
          Text(
            text = "NOW PLAYING",
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted,
          )
          Text(
            text = "${state.config.speakerLayout.shortName} · ${state.config.hrtfProfile.shortName}",
            style = MaterialTheme.typography.labelMedium,
            color = if (state.config.bypassToStereo) StudioInkSecondary else AtmosCyan,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = { onToggleSpatialScene(!state.showSpatialScene) },
            modifier = Modifier.testTag("toggle_spatial_scene_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Radar,
              contentDescription = if (state.showSpatialScene) "Hide spatial scene" else "Show spatial scene",
              tint = if (state.showSpatialScene) AtmosCyan else StudioInkMuted,
            )
          }
          IconButton(
            onClick = onInspectActiveTrack,
            modifier = Modifier.testTag("player_track_info_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = "Track stream metadata",
              tint = StudioInkSecondary,
            )
          }
        }
      }

      // Main Artwork Hero (or optional secondary Spatial Scene when user explicitly enables it)
      if (!state.showSpatialScene) {
        val artId = state.activeTrack.artworkResId
        Surface(
          modifier =
            Modifier
              .fillMaxWidth(0.86f)
              .widthIn(max = 320.dp)
              .aspectRatio(1f),
          shape = RoundedCornerShape(28.dp),
          color = StudioSurface,
          border = BorderStroke(1.dp, StudioHairline),
          shadowElevation = 12.dp,
        ) {
          if (artId != null) {
            val previewPainter = if (LocalInspectionMode.current) painterResource(artId) else null
            AsyncImage(
              model = artId,
              contentDescription = "${state.activeTrack.title} album art",
              placeholder = previewPainter,
              error = previewPainter,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)),
            )
          } else {
            Box(
              modifier =
                Modifier.fillMaxSize().background(
                  Brush.radialGradient(
                    colors = listOf(AtmosCyanContainer, StudioSurface, ObsidianCanvas),
                  )
                ),
              contentAlignment = Alignment.Center,
            ) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.GraphicEq,
                  contentDescription = null,
                  tint = AtmosCyan,
                  modifier = Modifier.size(64.dp),
                )
                Text(
                  text = state.activeTrack.formatBadge,
                  style = MaterialTheme.typography.labelMedium,
                  color = AtmosCyan,
                )
              }
            }
          }
        }
      }

      // Optional Secondary Feature: Spatial Objects Visualizer (OFF by default)
      AnimatedVisibility(
        visible = state.showSpatialScene,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(22.dp),
          color = StudioSurface,
          border = BorderStroke(1.dp, StudioHairline),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              val activeObjCount = state.telemetry.activeObjects.count { !it.isBedChannel }
              Text(
                text = "SPATIAL SCENE · $activeObjCount OBJ",
                style = MaterialTheme.typography.labelSmall,
                color = ObjectAmber,
              )
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                  text = "Y ${"%+.0f".format(state.config.headPose.yawDeg)}°",
                  style = MaterialTheme.typography.labelSmall,
                  color = StudioInkMuted,
                )
                IconButton(
                  onClick = onRecenterHead,
                  modifier = Modifier.testTag("stage_recenter_button"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.MyLocation,
                    contentDescription = "Re-center head pose",
                    tint = AtmosCyan,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }

            SpatialSoundfieldDome(
              layout = state.config.speakerLayout,
              objects = state.telemetry.activeObjects,
              headPose = state.config.headPose,
              cameraMode = state.domeCameraMode,
              isBypassed = state.config.bypassToStereo,
              onManualRotate = onRotateHead,
            )

            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              DomeCameraMode.entries.forEach { mode ->
                FilterChip(
                  selected = state.domeCameraMode == mode,
                  onClick = { onCameraModeChange(mode) },
                  label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                  modifier = Modifier.testTag("dome_mode_${mode.name.lowercase()}"),
                  colors =
                    FilterChipDefaults.filterChipColors(
                      selectedContainerColor = AtmosCyanContainer,
                      selectedLabelColor = AtmosCyan,
                    ),
                )
              }
            }

            BinauralOutputMeters(
              leftRmsDb = state.telemetry.leftRmsDb,
              rightRmsDb = state.telemetry.rightRmsDb,
              leftPeak = state.telemetry.leftPeak,
              rightPeak = state.telemetry.rightPeak,
              phaseCorrelation = state.telemetry.phaseCorrelation,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(2.dp))

      // Track Title, Artist & Favorite Button
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = state.activeTrack.title,
            style = MaterialTheme.typography.headlineMedium,
            color = StudioInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = state.activeTrack.artist,
            style = MaterialTheme.typography.bodyLarge,
            color = StudioInkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(
          onClick = { onToggleFavorite(state.activeTrack.id) },
          modifier = Modifier.testTag("player_favorite_button"),
        ) {
          Icon(
            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
            tint = if (isFavorite) ObjectAmber else StudioInkSecondary,
          )
        }
      }

      // Concise Format / OpenJOC Telemetry Pills
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FormatChip(text = state.activeTrack.formatBadge, color = AtmosCyan)
        FormatChip(text = state.activeTrack.channelBadge, color = HeightViolet)
        if (state.jocSummary.isEac3Stream && !state.config.bypassToStereo) {
          FormatChip(
            text = if (state.config.enableJocObjects) state.jocSummary.modeLabel else "5.1 Core Only",
            color = if (state.config.enableJocObjects) ObjectAmber else StudioInkMuted,
          )
        }
        FormatChip(
          text = "${state.activeTrack.sampleRateHz / 1000} kHz" +
            if (state.activeTrack.bitrateKbps > 0) " · ${state.activeTrack.bitrateKbps}k" else "",
          color = StudioInkSecondary,
        )
      }

      // Timeline Scrubber
      Column(modifier = Modifier.fillMaxWidth()) {
        val dur = state.durationMs.coerceAtLeast(1L).toFloat()
        Slider(
          value = state.positionMs.coerceIn(0L, state.durationMs).toFloat(),
          onValueChange = { onSeek(it.toLong()) },
          valueRange = 0f..dur,
          colors =
            SliderDefaults.colors(
              thumbColor = AtmosCyan,
              activeTrackColor = AtmosCyan,
              inactiveTrackColor = StudioSurfaceHigh,
            ),
          modifier = Modifier.fillMaxWidth().testTag("playback_seek_slider"),
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = formatDuration(state.positionMs),
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted,
          )
          Text(
            text = formatDuration(state.durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted,
          )
        }
      }

      // Main Transport Controls: Shuffle / Prev / Play-Pause / Next / Repeat
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onToggleShuffle,
          modifier = Modifier.testTag("shuffle_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Shuffle,
            contentDescription = "Toggle shuffle",
            tint = if (state.isShuffleEnabled) AtmosCyan else StudioInkMuted,
          )
        }

        IconButton(
          onClick = onPrevious,
          modifier = Modifier.testTag("prev_track_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipPrevious,
            contentDescription = "Previous track",
            tint = StudioInk,
            modifier = Modifier.size(34.dp),
          )
        }

        FilledIconButton(
          onClick = onPlayPause,
          shape = CircleShape,
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = AtmosCyan,
              contentColor = ObsidianCanvas,
            ),
          modifier = Modifier.size(72.dp).testTag("play_pause_button"),
        ) {
          Icon(
            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (state.isPlaying) "Pause" else "Play",
            modifier = Modifier.size(38.dp),
          )
        }

        IconButton(
          onClick = onNext,
          modifier = Modifier.testTag("next_track_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = "Next track",
            tint = StudioInk,
            modifier = Modifier.size(34.dp),
          )
        }

        IconButton(
          onClick = onCycleRepeat,
          modifier = Modifier.testTag("repeat_button"),
        ) {
          Icon(
            imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            contentDescription = "Repeat mode ${state.repeatMode.name}",
            tint = if (state.repeatMode != RepeatMode.OFF) AtmosCyan else StudioInkMuted,
          )
        }
      }

      // Quick Audio Mode Toggle Strip (Binaural HRTF vs Stereo Bypass)
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (state.config.bypassToStereo) "Stereo Bypass" else "OpenJOC Binaural",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = StudioInk,
            )
            Text(
              text = if (state.showSpatialScene) "Spatial visualizer active" else "Low-power audio mode",
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkMuted,
            )
          }
          FilterChip(
            selected = !state.config.bypassToStereo,
            onClick = onToggleBypass,
            leadingIcon = {
              Icon(
                imageVector = if (state.config.bypassToStereo) Icons.Rounded.SurroundSound else Icons.Outlined.Headphones,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
            },
            label = {
              Text(
                text = if (state.config.bypassToStereo) "Off" else "HRTF On",
                style = MaterialTheme.typography.labelLarge,
              )
            },
            modifier = Modifier.testTag("toggle_binaural_chip"),
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = AtmosCyanContainer,
                selectedLabelColor = AtmosCyan,
                selectedLeadingIconColor = AtmosCyan,
              ),
          )
        }
      }

      if (!state.showSpatialScene) {
        Text(
          text = "Tap the radar icon above to show the optional Spatial Scene",
          style = MaterialTheme.typography.bodySmall,
          color = StudioInkMuted,
          textAlign = TextAlign.Center,
        )
      }

      Spacer(modifier = Modifier.height(12.dp))
    }
  }
}

@Composable
private fun FormatChip(text: String, color: Color) {
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = color.copy(alpha = 0.14f),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = color,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

private fun formatDuration(ms: Long): String {
  val totalSec = (ms / 1000L).coerceAtLeast(0L)
  val mins = totalSec / 60L
  val secs = totalSec % 60L
  return "%d:%02d".format(mins, secs)
}
