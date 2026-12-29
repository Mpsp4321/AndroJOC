package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.openjoc.SpatialTrack
import com.example.ui.LibraryFilter
import com.example.ui.SpatialUiState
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
 * Primary Music Library for `.m4a` (E-AC-3 JOC), `.ec3`, `.wav`, and spatial demo tracks.
 * Supports multi-file SAF import, live search, format/favorite filtering, Play All, Shuffle,
 * and on-demand stream metadata inspection via each track's overflow menu.
 */
@Composable
fun LibraryScreen(
  state: SpatialUiState,
  onSelectTrack: (SpatialTrack) -> Unit,
  onOpenFiles: () -> Unit,
  onPlayAll: () -> Unit,
  onShuffleAll: () -> Unit,
  onToggleFavorite: (String) -> Unit,
  onRemoveTrack: (String) -> Unit,
  onInspectTrack: (SpatialTrack) -> Unit,
  onFilterChange: (LibraryFilter) -> Unit,
  onSearchChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scrollState = rememberScrollState()
  val tracks = state.filteredTracks

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .verticalScroll(scrollState)
          .padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Library Header + Add .m4a Action
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "SpatialJOC",
            style = MaterialTheme.typography.headlineSmall,
            color = StudioInk,
          )
          Text(
            text = "OpenJOC · E-AC-3 JOC & .m4a Library",
            style = MaterialTheme.typography.labelSmall,
            color = AtmosCyan,
          )
        }
        Button(
          onClick = onOpenFiles,
          colors =
            ButtonDefaults.buttonColors(
              containerColor = AtmosCyan,
              contentColor = ObsidianCanvas,
            ),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.height(48.dp).testTag("library_import_file_button"),
        ) {
          Icon(imageVector = Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Add .m4a", style = MaterialTheme.typography.labelLarge)
        }
      }

      // Search Field
      OutlinedTextField(
        value = state.librarySearchQuery,
        onValueChange = onSearchChange,
        placeholder = { Text("Search tracks, codecs, or layouts", color = StudioInkMuted) },
        leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null, tint = StudioInkMuted) },
        trailingIcon = {
          if (state.librarySearchQuery.isNotEmpty()) {
            IconButton(onClick = { onSearchChange("") }, modifier = Modifier.testTag("clear_search_button")) {
              Icon(imageVector = Icons.Outlined.Close, contentDescription = "Clear search", tint = StudioInkSecondary)
            }
          }
        },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AtmosCyan,
            unfocusedBorderColor = StudioHairline,
            focusedContainerColor = StudioSurface,
            unfocusedContainerColor = StudioSurface,
          ),
        modifier = Modifier.fillMaxWidth().testTag("library_search_input"),
      )

      // Filter Chips
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        LibraryFilter.entries.forEach { filter ->
          val selected = state.libraryFilter == filter
          FilterChip(
            selected = selected,
            onClick = { onFilterChange(filter) },
            label = { Text(filter.label, style = MaterialTheme.typography.labelLarge) },
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = AtmosCyanContainer,
                selectedLabelColor = AtmosCyan,
              ),
            modifier = Modifier.testTag("filter_${filter.name.lowercase()}"),
          )
        }
      }

      // Play All / Shuffle Bar
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Button(
          onClick = onPlayAll,
          enabled = tracks.isNotEmpty(),
          colors = ButtonDefaults.buttonColors(containerColor = StudioSurfaceHigh, contentColor = StudioInk),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("library_play_all_button"),
        ) {
          Icon(imageVector = Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Play All", style = MaterialTheme.typography.labelLarge)
        }
        OutlinedButton(
          onClick = onShuffleAll,
          enabled = tracks.isNotEmpty(),
          border = BorderStroke(1.dp, StudioHairline),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("library_shuffle_button"),
        ) {
          Icon(imageVector = Icons.Rounded.Shuffle, contentDescription = null, tint = AtmosCyan, modifier = Modifier.size(18.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Shuffle", color = StudioInk, style = MaterialTheme.typography.labelLarge)
        }
      }

      Text(
        text = "${tracks.size} TRACK${if (tracks.size == 1) "" else "S"}",
        style = MaterialTheme.typography.labelSmall,
        color = StudioInkMuted,
        modifier = Modifier.padding(top = 2.dp),
      )

      // Track List or Empty State
      if (tracks.isEmpty()) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(20.dp),
          color = StudioSurface,
          border = BorderStroke(1.dp, StudioHairline),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.AudioFile,
              contentDescription = null,
              tint = StudioInkMuted,
              modifier = Modifier.size(36.dp),
            )
            Text(
              text =
                if (state.libraryFilter == LibraryFilter.M4A_IMPORTED) "No .m4a Files Added Yet"
                else "No Matching Tracks",
              style = MaterialTheme.typography.titleMedium,
              color = StudioInk,
            )
            Text(
              text =
                if (state.libraryFilter == LibraryFilter.M4A_IMPORTED) {
                  "Tap \"Add .m4a\" to import one or multiple E-AC-3 JOC, .ec3, .mp4, .wav, or .flac files into your persistent library."
                } else {
                  "Try clearing your search or switching to the All filter."
                },
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkMuted,
              textAlign = TextAlign.Center,
            )
          }
        }
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          tracks.forEach { track ->
            TrackRowCard(
              track = track,
              isActive = state.activeTrack.id == track.id,
              isPlaying = state.isPlaying && state.activeTrack.id == track.id,
              isFavorite = track.id in state.favoriteTrackIds,
              onClick = { onSelectTrack(track) },
              onToggleFavorite = { onToggleFavorite(track.id) },
              onInspect = { onInspectTrack(track) },
              onDelete = if (!track.isDemo) ({ onRemoveTrack(track.id) }) else null,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
    }
  }
}

@Composable
private fun TrackRowCard(
  track: SpatialTrack,
  isActive: Boolean,
  isPlaying: Boolean,
  isFavorite: Boolean,
  onClick: () -> Unit,
  onToggleFavorite: () -> Unit,
  onInspect: () -> Unit,
  onDelete: (() -> Unit)?,
) {
  var menuExpanded by remember { mutableStateOf(false) }

  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(16.dp),
    color = if (isActive) AtmosCyanContainer.copy(alpha = 0.55f) else StudioSurface,
    border = BorderStroke(if (isActive) 1.4.dp else 1.dp, if (isActive) AtmosCyan else StudioHairline),
    modifier = Modifier.fillMaxWidth().testTag("track_card_${track.id}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      val artId = track.artworkResId
      if (artId != null) {
        val previewPainter = if (LocalInspectionMode.current) painterResource(artId) else null
        AsyncImage(
          model = artId,
          contentDescription = "${track.title} artwork",
          placeholder = previewPainter,
          error = previewPainter,
          contentScale = ContentScale.Crop,
          modifier = Modifier.size(50.dp).aspectRatio(1f).clip(RoundedCornerShape(12.dp)),
        )
      } else {
        Surface(
          modifier = Modifier.size(50.dp),
          shape = RoundedCornerShape(12.dp),
          color = StudioSurfaceHigh,
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = if (isPlaying) Icons.Rounded.GraphicEq else Icons.Outlined.AudioFile,
              contentDescription = null,
              tint = AtmosCyan,
              modifier = Modifier.size(24.dp),
            )
          }
        }
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = track.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = if (isActive) AtmosCyan else StudioInk,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Surface(
            shape = RoundedCornerShape(5.dp),
            color = (if (track.formatBadge.contains("JOC")) AtmosCyan else HeightViolet).copy(alpha = 0.14f),
          ) {
            Text(
              text = track.formatBadge,
              style = MaterialTheme.typography.labelSmall,
              color = if (track.formatBadge.contains("JOC")) AtmosCyan else HeightViolet,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
          Text(
            text = track.channelBadge,
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      IconButton(
        onClick = onToggleFavorite,
        modifier = Modifier.testTag("fav_${track.id}"),
      ) {
        Icon(
          imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
          contentDescription = if (isFavorite) "Remove favorite" else "Favorite track",
          tint = if (isFavorite) ObjectAmber else StudioInkMuted,
          modifier = Modifier.size(20.dp),
        )
      }

      Box {
        IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.testTag("menu_${track.id}"),
        ) {
          Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = "Track options",
            tint = StudioInkSecondary,
          )
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
          DropdownMenuItem(
            text = { Text("Stream Info") },
            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
            onClick = {
              menuExpanded = false
              onInspect()
            },
          )
          if (onDelete != null) {
            DropdownMenuItem(
              text = { Text("Remove from Library") },
              leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onDelete()
              },
            )
          }
        }
      }
    }
  }
}
