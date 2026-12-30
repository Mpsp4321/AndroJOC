package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.DomeCameraMode
import com.example.ui.RepeatMode
import com.example.ui.SpatialUiState
import com.example.ui.components.BinauralOutputMeters
import com.example.ui.components.SpatialSoundfieldDome
import com.example.ui.components.TrackArtwork
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.HeightViolet
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSecondary
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

/**
 * Clean, low-resource Now Playing screen supporting cover art & decoded metadata
 * across E-AC-3 JOC, MP3, AAC-LC, HE-AAC, Opus, Ogg Vorbis, FLAC, ALAC, and WAV.
 * The 3D Spatial Scene / objects visualization stays hidden by default.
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
  val track = state.activeTrack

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
            text = "REPRODUCIENDO",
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
              contentDescription = if (state.showSpatialScene) "Ocultar escena espacial" else "Mostrar escena espacial",
              tint = if (state.showSpatialScene) AtmosCyan else StudioInkMuted,
            )
          }
          IconButton(
            onClick = onInspectActiveTrack,
            modifier = Modifier.testTag("player_track_info_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Info,
              contentDescription = "Ver metadatos de la canción",
              tint = StudioInkSecondary,
            )
          }
        }
      }

      // Main Artwork Hero (supports embedded/cached covers, bundled demos, and fallback graphic)
      if (!state.showSpatialScene) {
        TrackArtwork(
          track = track,
          isPlaying = false,
          cornerRadius = 28.dp,
          showFormatLabelOnFallback = true,
          elevation = 12.dp,
          iconSize = 68.dp,
          fallbackIcon = Icons.Rounded.GraphicEq,
          modifier =
            Modifier
              .fillMaxWidth(0.86f)
              .widthIn(max = 320.dp)
              .aspectRatio(1f),
        )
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
                text = "ESCENA ESPACIAL · $activeObjCount OBJ",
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
                    contentDescription = "Centrar orientación",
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

      // Track Title, Artist, Album/Year/Genre & Favorite Button
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text(
            text = track.title,
            style = MaterialTheme.typography.headlineMedium,
            color = StudioInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = track.artist.ifBlank { "Artista desconocido" },
            style = MaterialTheme.typography.bodyLarge,
            color = StudioInkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          val extraMeta =
            listOfNotNull(
              track.album.takeIf { it.isNotBlank() },
              track.year.takeIf { it > 0 }?.toString(),
              track.genre.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
          if (extraMeta.isNotBlank()) {
            Text(
              text = extraMeta,
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        IconButton(
          onClick = { onToggleFavorite(track.id) },
          modifier = Modifier.testTag("player_favorite_button"),
        ) {
          Icon(
            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos",
            tint = if (isFavorite) ObjectAmber else StudioInkSecondary,
          )
        }
      }

      // Format / Audio Metadata Pills
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FormatChip(text = track.formatBadge, color = AtmosCyan)
        FormatChip(text = track.channelBadge, color = HeightViolet)
        if (track.bitDepth > 0) {
          FormatChip(text = "${track.bitDepth}-bit", color = MeterGreen)
        }
        if (state.jocSummary.isEac3Stream && !state.config.bypassToStereo) {
          FormatChip(
            text = if (state.config.enableJocObjects) state.jocSummary.modeLabel else "5.1 Core",
            color = if (state.config.enableJocObjects) ObjectAmber else StudioInkMuted,
          )
        }
        val khz =
          if (track.sampleRateHz % 1000 == 0) "${track.sampleRateHz / 1000} kHz"
          else "${"%.1f".format(track.sampleRateHz / 1000.0)} kHz"
        FormatChip(
          text = khz + if (track.bitrateKbps > 0) " · ${track.bitrateKbps}k" else "",
          color = StudioInkSecondary,
        )
      }

      // Timeline Scrubber (commits seek once on release/tap to avoid overlapping decoder flushes)
      Column(modifier = Modifier.fillMaxWidth()) {
        val dur = state.durationMs.coerceAtLeast(1L).toFloat()
        var isDragging by remember { mutableStateOf(false) }
        var dragPosMs by remember { mutableFloatStateOf(0f) }
        val displayedPosMs =
          if (isDragging) dragPosMs.coerceIn(0f, dur).toLong()
          else state.positionMs.coerceIn(0L, state.durationMs)
        Slider(
          value = displayedPosMs.toFloat(),
          onValueChange = { value ->
            isDragging = true
            dragPosMs = value
          },
          onValueChangeFinished = {
            val targetMs = dragPosMs.coerceIn(0f, dur).toLong()
            isDragging = false
            onSeek(targetMs)
          },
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
            text = formatDuration(displayedPosMs),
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

      // Main Transport Controls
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
            contentDescription = "Reproducción aleatoria",
            tint = if (state.isShuffleEnabled) AtmosCyan else StudioInkMuted,
          )
        }

        IconButton(
          onClick = onPrevious,
          modifier = Modifier.testTag("prev_track_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipPrevious,
            contentDescription = "Canción anterior",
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
            contentDescription = if (state.isPlaying) "Pausar" else "Reproducir",
            modifier = Modifier.size(38.dp),
          )
        }

        IconButton(
          onClick = onNext,
          modifier = Modifier.testTag("next_track_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.SkipNext,
            contentDescription = "Siguiente canción",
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
            contentDescription = "Modo de repetición ${state.repeatMode.name}",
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
              text = if (state.config.bypassToStereo) "Estéreo directo" else "OpenJOC Binaural",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = StudioInk,
            )
            Text(
              text = if (state.showSpatialScene) "Visualizador espacial activo" else "Modo audio de bajo consumo",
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
          text = "Pulsa el icono de radar arriba para mostrar la Escena Espacial opcional",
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

internal fun formatDuration(ms: Long): String {
  val totalSec = (ms / 1000L).coerceAtLeast(0L)
  val mins = totalSec / 60L
  val secs = totalSec % 60L
  return "%d:%02d".format(mins, secs)
}
