package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.openjoc.SpatialTrack
import com.example.openjoc.UserPlaylist
import com.example.ui.LibraryFilter
import com.example.ui.LibraryTab
import com.example.ui.SpatialUiState
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSecondary
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

/**
 * Full-featured local music Library with device scanning (MediaStore), SAF multi-file import,
 * decoded metadata & cover art, and 5 browse tabs: Artistas, Álbumes, Playlists, Géneros, Canciones.
 */
@Composable
fun LibraryScreen(
  state: SpatialUiState,
  onSelectTrack: (SpatialTrack) -> Unit,
  onOpenFiles: () -> Unit,
  onScanDevice: () -> Unit,
  onPlayAll: () -> Unit,
  onShuffleAll: () -> Unit,
  onPlayCollection: (List<SpatialTrack>, Boolean) -> Unit,
  onToggleFavorite: (String) -> Unit,
  onRemoveTrack: (String) -> Unit,
  onInspectTrack: (SpatialTrack) -> Unit,
  onTabChange: (LibraryTab) -> Unit,
  onFilterChange: (LibraryFilter) -> Unit,
  onSearchChange: (String) -> Unit,
  onCreatePlaylist: (String, String?) -> Unit,
  onRenamePlaylist: (String, String) -> Unit,
  onDeletePlaylist: (String) -> Unit,
  onAddTrackToPlaylist: (String, String) -> Unit,
  onRemoveTrackFromPlaylist: (String, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scrollState = rememberScrollState()
  val allTracks = state.allTracks
  val tracks = state.filteredTracks

  // Drill-down selection inside browse tabs
  var selectedArtistName by remember { mutableStateOf<String?>(null) }
  var selectedAlbumKey by remember { mutableStateOf<String?>(null) }
  var selectedPlaylistId by remember { mutableStateOf<String?>(null) }
  var selectedGenreName by remember { mutableStateOf<String?>(null) }

  // Playlist dialogs & sheets
  var showCreatePlaylistDialog by remember { mutableStateOf(false) }
  var pendingTrackAfterCreate by remember { mutableStateOf<String?>(null) }
  var renamingPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
  var addToPlaylistTrack by remember { mutableStateOf<SpatialTrack?>(null) }

  val q = state.librarySearchQuery.trim()
  val searchableAll =
    remember(allTracks, q) {
      if (q.isEmpty()) allTracks
      else {
        allTracks.filter { t ->
          t.title.contains(q, ignoreCase = true) ||
            t.artist.contains(q, ignoreCase = true) ||
            t.albumArtist.contains(q, ignoreCase = true) ||
            t.album.contains(q, ignoreCase = true) ||
            t.genre.contains(q, ignoreCase = true) ||
            t.formatBadge.contains(q, ignoreCase = true)
        }
      }
    }

  val artists = remember(searchableAll) { buildArtistGroups(searchableAll) }
  val albums = remember(searchableAll) { buildAlbumGroups(searchableAll) }
  val genres = remember(searchableAll) { buildGenreGroups(searchableAll) }
  val trackById = remember(allTracks) { allTracks.associateBy { it.id } }

  fun clearDrillDown() {
    selectedArtistName = null
    selectedAlbumKey = null
    selectedPlaylistId = null
    selectedGenreName = null
  }

  val inDrillDown =
    (state.libraryTab == LibraryTab.ARTISTS && selectedArtistName != null) ||
      (state.libraryTab == LibraryTab.ALBUMS && selectedAlbumKey != null) ||
      (state.libraryTab == LibraryTab.PLAYLISTS && selectedPlaylistId != null) ||
      (state.libraryTab == LibraryTab.GENRES && selectedGenreName != null)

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
      // Header + Scan & Add actions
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
            text = "Atmos E-AC-3 JOC · FLAC · ALAC · MP3 · Opus",
            style = MaterialTheme.typography.labelSmall,
            color = AtmosCyan,
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedButton(
            onClick = onScanDevice,
            enabled = !state.isScanningLibrary,
            border = BorderStroke(1.dp, AtmosCyan.copy(alpha = 0.6f)),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.height(48.dp).testTag("library_scan_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.FolderOpen,
              contentDescription = "Escanear música del dispositivo",
              tint = AtmosCyan,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Escanear", color = AtmosCyan, style = MaterialTheme.typography.labelLarge)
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
            Spacer(modifier = Modifier.width(4.dp))
            Text("Añadir", style = MaterialTheme.typography.labelLarge)
          }
        }
      }

      // Live Device Scan Progress Banner
      AnimatedVisibility(visible = state.isScanningLibrary) {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(14.dp),
          color = AtmosCyanContainer.copy(alpha = 0.55f),
          border = BorderStroke(1.dp, AtmosCyan.copy(alpha = 0.45f)),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val label =
              if (state.scanTotal > 0) "Escaneando dispositivo… ${state.scanProcessed} / ${state.scanTotal}"
              else "Buscando archivos de música en el dispositivo…"
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = AtmosCyan)
            if (state.scanTotal > 0) {
              LinearProgressIndicator(
                progress = { (state.scanProcessed.toFloat() / state.scanTotal).coerceIn(0f, 1f) },
                color = AtmosCyan,
                trackColor = StudioSurfaceHigh,
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
              )
            } else {
              LinearProgressIndicator(
                color = AtmosCyan,
                trackColor = StudioSurfaceHigh,
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
              )
            }
          }
        }
      }

      // Scrollable 5-tab bar: Artistas, Álbumes, Playlists, Géneros, Canciones
      if (!inDrillDown) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          LibraryTab.entries.forEach { tab ->
            val selected = state.libraryTab == tab
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier =
                Modifier
                  .clip(RoundedCornerShape(12.dp))
                  .clickable {
                    clearDrillDown()
                    onTabChange(tab)
                  }
                  .padding(horizontal = 12.dp, vertical = 10.dp)
                  .testTag("lib_tab_${tab.name.lowercase()}"),
            ) {
              Text(
                text = tab.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) AtmosCyan else StudioInkSecondary,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Box(
                modifier =
                  Modifier
                    .width(if (selected) 28.dp else 0.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(AtmosCyan),
              )
            }
          }
        }

        // Shared search input across tabs
        OutlinedTextField(
          value = state.librarySearchQuery,
          onValueChange = onSearchChange,
          placeholder = {
            Text(
              text = "Buscar canción, artista, álbum, género o formato",
              color = StudioInkMuted,
            )
          },
          leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null, tint = StudioInkMuted) },
          trailingIcon = {
            if (state.librarySearchQuery.isNotEmpty()) {
              IconButton(onClick = { onSearchChange("") }, modifier = Modifier.testTag("clear_search_button")) {
                Icon(imageVector = Icons.Outlined.Close, contentDescription = "Limpiar búsqueda", tint = StudioInkSecondary)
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
      }

      // Active Tab / Drill-Down Content
      when (state.libraryTab) {
        LibraryTab.ARTISTS -> {
          val selectedArtist = artists.firstOrNull { it.name == selectedArtistName }
            ?: buildArtistGroups(allTracks).firstOrNull { it.name == selectedArtistName }
          if (selectedArtist != null) {
            CollectionDetailView(
              title = selectedArtist.name,
              subtitle = "${selectedArtist.albumCount} ${if (selectedArtist.albumCount == 1) "álbum" else "álbumes"} · ${selectedArtist.tracks.size} ${if (selectedArtist.tracks.size == 1) "canción" else "canciones"}",
              artworkTrack = selectedArtist.artworkTrack,
              fallbackIcon = Icons.Outlined.Person,
              tracks = selectedArtist.tracks,
              activeTrackId = state.activeTrack.id,
              isPlaying = state.isPlaying,
              favoriteTrackIds = state.favoriteTrackIds,
              onBack = { selectedArtistName = null },
              onPlayAll = { onPlayCollection(selectedArtist.tracks, false) },
              onShuffleAll = { onPlayCollection(selectedArtist.tracks, true) },
              onSelectTrack = onSelectTrack,
              onToggleFavorite = onToggleFavorite,
              onInspectTrack = onInspectTrack,
              onAddToPlaylist = { addToPlaylistTrack = it },
              onDeleteTrack = { onRemoveTrack(it.id) },
            )
          } else {
            ArtistsTabContent(
              artists = artists,
              onSelectArtist = { selectedArtistName = it.name },
            )
          }
        }

        LibraryTab.ALBUMS -> {
          val selectedAlbum = albums.firstOrNull { it.key == selectedAlbumKey }
            ?: buildAlbumGroups(allTracks).firstOrNull { it.key == selectedAlbumKey }
          if (selectedAlbum != null) {
            val subtitle =
              buildString {
                append(selectedAlbum.artist)
                if (selectedAlbum.year > 0) append(" · ${selectedAlbum.year}")
                append(" · ${selectedAlbum.tracks.size} ${if (selectedAlbum.tracks.size == 1) "canción" else "canciones"}")
              }
            CollectionDetailView(
              title = selectedAlbum.title,
              subtitle = subtitle,
              artworkTrack = selectedAlbum.artworkTrack,
              fallbackIcon = Icons.Outlined.Album,
              tracks = selectedAlbum.tracks,
              activeTrackId = state.activeTrack.id,
              isPlaying = state.isPlaying,
              favoriteTrackIds = state.favoriteTrackIds,
              showTrackNumbers = true,
              onBack = { selectedAlbumKey = null },
              onPlayAll = { onPlayCollection(selectedAlbum.tracks, false) },
              onShuffleAll = { onPlayCollection(selectedAlbum.tracks, true) },
              onSelectTrack = onSelectTrack,
              onToggleFavorite = onToggleFavorite,
              onInspectTrack = onInspectTrack,
              onAddToPlaylist = { addToPlaylistTrack = it },
              onDeleteTrack = { onRemoveTrack(it.id) },
            )
          } else {
            AlbumsTabContent(
              albums = albums,
              onSelectAlbum = { selectedAlbumKey = it.key },
            )
          }
        }

        LibraryTab.PLAYLISTS -> {
          when {
            selectedPlaylistId == FAVORITES_PLAYLIST_ID -> {
              val favTracks = allTracks.filter { it.id in state.favoriteTrackIds }
              CollectionDetailView(
                title = "Favoritos",
                subtitle = "Playlist inteligente · ${favTracks.size} ${if (favTracks.size == 1) "canción" else "canciones"}",
                artworkTrack = favTracks.firstOrNull(),
                fallbackIcon = Icons.Rounded.Favorite,
                tracks = favTracks,
                activeTrackId = state.activeTrack.id,
                isPlaying = state.isPlaying,
                favoriteTrackIds = state.favoriteTrackIds,
                onBack = { selectedPlaylistId = null },
                onPlayAll = { onPlayCollection(favTracks, false) },
                onShuffleAll = { onPlayCollection(favTracks, true) },
                onSelectTrack = onSelectTrack,
                onToggleFavorite = onToggleFavorite,
                onInspectTrack = onInspectTrack,
                onAddToPlaylist = { addToPlaylistTrack = it },
                onDeleteTrack = { onRemoveTrack(it.id) },
              )
            }
            selectedPlaylistId != null -> {
              val pl = state.playlists.firstOrNull { it.id == selectedPlaylistId }
              if (pl != null) {
                val plTracks = pl.trackIds.mapNotNull { trackById[it] }
                CollectionDetailView(
                  title = pl.name,
                  subtitle = "${plTracks.size} ${if (plTracks.size == 1) "canción" else "canciones"}",
                  artworkTrack = plTracks.firstOrNull(),
                  fallbackIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                  tracks = plTracks,
                  activeTrackId = state.activeTrack.id,
                  isPlaying = state.isPlaying,
                  favoriteTrackIds = state.favoriteTrackIds,
                  onBack = { selectedPlaylistId = null },
                  onPlayAll = { onPlayCollection(plTracks, false) },
                  onShuffleAll = { onPlayCollection(plTracks, true) },
                  onSelectTrack = onSelectTrack,
                  onToggleFavorite = onToggleFavorite,
                  onInspectTrack = onInspectTrack,
                  onAddToPlaylist = { addToPlaylistTrack = it },
                  onRemoveFromPlaylist = { track -> onRemoveTrackFromPlaylist(pl.id, track.id) },
                )
              } else {
                selectedPlaylistId = null
              }
            }
            else -> {
              PlaylistsTabContent(
                playlists = state.playlists,
                allTracks = allTracks,
                favoriteTrackIds = state.favoriteTrackIds,
                onCreatePlaylist = {
                  pendingTrackAfterCreate = null
                  showCreatePlaylistDialog = true
                },
                onSelectFavorites = { selectedPlaylistId = FAVORITES_PLAYLIST_ID },
                onSelectPlaylist = { selectedPlaylistId = it.id },
                onRenamePlaylist = { renamingPlaylist = it },
                onDeletePlaylist = { pl -> onDeletePlaylist(pl.id) },
              )
            }
          }
        }

        LibraryTab.GENRES -> {
          val selectedGenre = genres.firstOrNull { it.name == selectedGenreName }
            ?: buildGenreGroups(allTracks).firstOrNull { it.name == selectedGenreName }
          if (selectedGenre != null) {
            CollectionDetailView(
              title = selectedGenre.name,
              subtitle = "${selectedGenre.tracks.size} ${if (selectedGenre.tracks.size == 1) "canción" else "canciones"}",
              artworkTrack = selectedGenre.artworkTrack,
              fallbackIcon = Icons.Outlined.Category,
              tracks = selectedGenre.tracks,
              activeTrackId = state.activeTrack.id,
              isPlaying = state.isPlaying,
              favoriteTrackIds = state.favoriteTrackIds,
              onBack = { selectedGenreName = null },
              onPlayAll = { onPlayCollection(selectedGenre.tracks, false) },
              onShuffleAll = { onPlayCollection(selectedGenre.tracks, true) },
              onSelectTrack = onSelectTrack,
              onToggleFavorite = onToggleFavorite,
              onInspectTrack = onInspectTrack,
              onAddToPlaylist = { addToPlaylistTrack = it },
              onDeleteTrack = { onRemoveTrack(it.id) },
            )
          } else {
            GenresTabContent(
              genres = genres,
              onSelectGenre = { selectedGenreName = it.name },
            )
          }
        }

        LibraryTab.SONGS -> {
          // Format / Source Filter Chips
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
              Text("Reproducir todo", style = MaterialTheme.typography.labelLarge)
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
              Text("Aleatorio", color = StudioInk, style = MaterialTheme.typography.labelLarge)
            }
          }

          Text(
            text = "${tracks.size} CANCI${if (tracks.size == 1) "ÓN" else "ONES"}",
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted,
            modifier = Modifier.padding(top = 2.dp),
          )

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
                    if (state.libraryFilter == LibraryFilter.M4A_IMPORTED) "Aún no hay música del dispositivo"
                    else "Sin coincidencias",
                  style = MaterialTheme.typography.titleMedium,
                  color = StudioInk,
                )
                Text(
                  text =
                    if (state.libraryFilter == LibraryFilter.M4A_IMPORTED) {
                      "Pulsa \"Escanear\" para indexar tu música (MP3, AAC-LC, HE-AAC, Opus, Ogg Vorbis, FLAC, ALAC, WAV y E-AC-3 JOC) o \"Añadir\" para elegir archivos manualmente."
                    } else {
                      "Prueba limpiando la búsqueda o cambiando el filtro a Todas."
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
                  onAddToPlaylist = { addToPlaylistTrack = track },
                  onDelete = if (!track.isDemo) ({ onRemoveTrack(track.id) }) else null,
                )
              }
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
    }
  }

  if (showCreatePlaylistDialog) {
    PlaylistNameDialog(
      title = "Nueva playlist",
      confirmLabel = "Crear",
      onDismiss = {
        showCreatePlaylistDialog = false
        pendingTrackAfterCreate = null
      },
      onConfirm = { name ->
        onCreatePlaylist(name, pendingTrackAfterCreate)
        showCreatePlaylistDialog = false
        pendingTrackAfterCreate = null
      },
    )
  }

  renamingPlaylist?.let { pl ->
    PlaylistNameDialog(
      title = "Renombrar playlist",
      confirmLabel = "Guardar",
      initialName = pl.name,
      onDismiss = { renamingPlaylist = null },
      onConfirm = { name ->
        onRenamePlaylist(pl.id, name)
        renamingPlaylist = null
      },
    )
  }

  addToPlaylistTrack?.let { track ->
    AddToPlaylistSheet(
      track = track,
      playlists = state.playlists,
      onDismiss = { addToPlaylistTrack = null },
      onPickPlaylist = { pl -> onAddTrackToPlaylist(pl.id, track.id) },
      onCreateNew = {
        pendingTrackAfterCreate = track.id
        showCreatePlaylistDialog = true
      },
    )
  }
}
