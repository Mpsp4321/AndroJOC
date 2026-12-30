package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.openjoc.SpatialTrack
import com.example.openjoc.UserPlaylist
import com.example.ui.components.ArtworkBox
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

private val GenreAccents = listOf(AtmosCyan, HeightViolet, ObjectAmber, MeterGreen)

internal const val FAVORITES_PLAYLIST_ID = "__smart_favorites__"

data class ArtistGroup(
  val name: String,
  val tracks: List<SpatialTrack>,
  val albumCount: Int,
  val artworkTrack: SpatialTrack?,
)

data class AlbumGroup(
  val key: String,
  val title: String,
  val artist: String,
  val year: Int,
  val tracks: List<SpatialTrack>,
  val artworkTrack: SpatialTrack?,
)

data class GenreGroup(
  val name: String,
  val tracks: List<SpatialTrack>,
  val artworkTrack: SpatialTrack?,
)

fun buildArtistGroups(tracks: List<SpatialTrack>): List<ArtistGroup> {
  return tracks
    .groupBy { it.albumArtist.ifBlank { it.artist }.ifBlank { "Artista desconocido" } }
    .entries
    .sortedBy { it.key.lowercase() }
    .map { (name, items) ->
      val albums = items.map { it.album.ifBlank { "Sencillos" }.lowercase() }.toSet().size
      val cover = items.firstOrNull { !it.artworkUriString.isNullOrBlank() || it.artworkResId != null } ?: items.firstOrNull()
      ArtistGroup(name = name, tracks = items, albumCount = albums, artworkTrack = cover)
    }
}

fun buildAlbumGroups(tracks: List<SpatialTrack>): List<AlbumGroup> {
  return tracks
    .groupBy { t ->
      val albumTitle = t.album.ifBlank { "Álbum desconocido" }
      val albumArtist = t.albumArtist.ifBlank { t.artist }.ifBlank { "Artista desconocido" }
      "${albumTitle.lowercase()}__${albumArtist.lowercase()}"
    }
    .entries
    .map { (key, items) ->
      val sorted = items.sortedWith(compareBy({ it.discNumber.takeIf { d -> d > 0 } ?: 1 }, { it.trackNumber.takeIf { n -> n > 0 } ?: 999 }, { it.title.lowercase() }))
      val first = sorted.first()
      val cover = sorted.firstOrNull { !it.artworkUriString.isNullOrBlank() || it.artworkResId != null } ?: first
      AlbumGroup(
        key = key,
        title = first.album.ifBlank { "Álbum desconocido" },
        artist = first.albumArtist.ifBlank { first.artist }.ifBlank { "Artista desconocido" },
        year = sorted.map { it.year }.firstOrNull { it > 0 } ?: 0,
        tracks = sorted,
        artworkTrack = cover,
      )
    }
    .sortedBy { it.title.lowercase() }
}

fun buildGenreGroups(tracks: List<SpatialTrack>): List<GenreGroup> {
  return tracks
    .groupBy { it.genre.ifBlank { "Sin género" } }
    .entries
    .sortedByDescending { it.value.size }
    .map { (name, items) ->
      val cover = items.firstOrNull { !it.artworkUriString.isNullOrBlank() || it.artworkResId != null } ?: items.firstOrNull()
      GenreGroup(name = name, tracks = items, artworkTrack = cover)
    }
}

@Composable
internal fun TrackRowCard(
  track: SpatialTrack,
  isActive: Boolean,
  isPlaying: Boolean,
  isFavorite: Boolean,
  onClick: () -> Unit,
  onToggleFavorite: () -> Unit,
  onInspect: () -> Unit,
  onAddToPlaylist: (() -> Unit)? = null,
  onRemoveFromPlaylist: (() -> Unit)? = null,
  onDelete: (() -> Unit)? = null,
  showTrackNumber: Boolean = false,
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
      if (showTrackNumber && track.trackNumber > 0) {
        Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.Center) {
          Text(
            text = track.trackNumber.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = if (isActive) AtmosCyan else StudioInkMuted,
          )
        }
      } else {
        TrackArtwork(
          track = track,
          isPlaying = isPlaying,
          cornerRadius = 12.dp,
          iconSize = 22.dp,
          modifier = Modifier.size(50.dp).aspectRatio(1f),
        )
      }

      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = track.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          color = if (isActive) AtmosCyan else StudioInk,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val metaLine =
          buildString {
            append(track.artist.ifBlank { "Artista desconocido" })
            if (track.album.isNotBlank()) {
              append(" · ")
              append(track.album)
            }
          }
        Text(
          text = metaLine,
          style = MaterialTheme.typography.bodySmall,
          color = StudioInkSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val badgeColor = formatBadgeColor(track.formatBadge)
          Surface(
            shape = RoundedCornerShape(5.dp),
            color = badgeColor.copy(alpha = 0.14f),
          ) {
            Text(
              text = track.formatBadge,
              style = MaterialTheme.typography.labelSmall,
              color = badgeColor,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            )
          }
          val tech =
            buildString {
              append(track.channelBadge)
              if (track.bitDepth > 0) append(" · ${track.bitDepth}-bit")
              else if (track.bitrateKbps > 0) append(" · ${track.bitrateKbps}k")
            }
          Text(
            text = tech,
            style = MaterialTheme.typography.labelSmall,
            color = StudioInkMuted,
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
          contentDescription = if (isFavorite) "Quitar de favoritos" else "Añadir a favoritos",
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
            contentDescription = "Opciones de canción",
            tint = StudioInkSecondary,
          )
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
          DropdownMenuItem(
            text = { Text("Ver metadatos") },
            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
            onClick = {
              menuExpanded = false
              onInspect()
            },
          )
          if (onAddToPlaylist != null) {
            DropdownMenuItem(
              text = { Text("Añadir a playlist") },
              leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onAddToPlaylist()
              },
            )
          }
          if (onRemoveFromPlaylist != null) {
            DropdownMenuItem(
              text = { Text("Quitar de esta playlist") },
              leadingIcon = { Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onRemoveFromPlaylist()
              },
            )
          }
          if (onDelete != null) {
            DropdownMenuItem(
              text = { Text("Quitar de biblioteca") },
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

internal fun formatBadgeColor(badge: String): Color =
  when {
    badge.contains("JOC", ignoreCase = true) -> AtmosCyan
    badge in setOf("FLAC", "ALAC", "WAV", "ADM WAV") -> MeterGreen
    badge.contains("Opus", ignoreCase = true) || badge.contains("Vorbis", ignoreCase = true) -> ObjectAmber
    else -> HeightViolet
  }

@Composable
internal fun ArtistsTabContent(
  artists: List<ArtistGroup>,
  onSelectArtist: (ArtistGroup) -> Unit,
) {
  if (artists.isEmpty()) {
    BrowseEmptyState(
      icon = Icons.Outlined.Person,
      title = "Sin artistas",
      subtitle = "Escanea tu dispositivo o añade archivos de música para ver tus artistas.",
    )
    return
  }
  Text(
    text = "${artists.size} ARTISTA${if (artists.size == 1) "" else "S"}",
    style = MaterialTheme.typography.labelSmall,
    color = StudioInkMuted,
  )
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    artists.forEach { artist ->
      Surface(
        onClick = { onSelectArtist(artist) },
        shape = RoundedCornerShape(16.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
        modifier = Modifier.fillMaxWidth().testTag("artist_row_${artist.name}"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          ArtworkBox(
            artworkUriString = artist.artworkTrack?.artworkUriString,
            artworkResId = artist.artworkTrack?.artworkResId,
            contentDescription = "Imagen de ${artist.name}",
            cornerRadius = 26.dp,
            fallbackIcon = Icons.Outlined.Person,
            iconSize = 24.dp,
            modifier = Modifier.size(52.dp).clip(CircleShape),
          )
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = artist.name,
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = StudioInk,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${artist.albumCount} ${if (artist.albumCount == 1) "álbum" else "álbumes"} · ${artist.tracks.size} ${if (artist.tracks.size == 1) "canción" else "canciones"}",
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkSecondary,
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun AlbumsTabContent(
  albums: List<AlbumGroup>,
  onSelectAlbum: (AlbumGroup) -> Unit,
) {
  if (albums.isEmpty()) {
    BrowseEmptyState(
      icon = Icons.Outlined.Album,
      title = "Sin álbumes",
      subtitle = "Escanea tu dispositivo o importa canciones para organizarlas por álbum.",
    )
    return
  }
  Text(
    text = "${albums.size} ÁLBUM${if (albums.size == 1) "" else "ES"}",
    style = MaterialTheme.typography.labelSmall,
    color = StudioInkMuted,
  )
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    albums.chunked(2).forEach { pair ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        pair.forEach { album ->
          Surface(
            onClick = { onSelectAlbum(album) },
            shape = RoundedCornerShape(18.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioHairline),
            modifier = Modifier.weight(1f).testTag("album_card_${album.title}"),
          ) {
            Column(
              modifier = Modifier.padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ArtworkBox(
                artworkUriString = album.artworkTrack?.artworkUriString,
                artworkResId = album.artworkTrack?.artworkResId,
                contentDescription = "Portada de ${album.title}",
                cornerRadius = 12.dp,
                fallbackIcon = Icons.Outlined.Album,
                iconSize = 36.dp,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
              )
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = album.title,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = StudioInk,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val subtitle =
                  buildString {
                    append(album.artist)
                    if (album.year > 0) append(" · ${album.year}")
                  }
                Text(
                  text = subtitle,
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioInkSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "${album.tracks.size} ${if (album.tracks.size == 1) "canción" else "canciones"}",
                  style = MaterialTheme.typography.labelSmall,
                  color = StudioInkMuted,
                )
              }
            }
          }
        }
        if (pair.size == 1) {
          Spacer(modifier = Modifier.weight(1f))
        }
      }
    }
  }
}

@Composable
internal fun PlaylistsTabContent(
  playlists: List<UserPlaylist>,
  allTracks: List<SpatialTrack>,
  favoriteTrackIds: Set<String>,
  onCreatePlaylist: () -> Unit,
  onSelectFavorites: () -> Unit,
  onSelectPlaylist: (UserPlaylist) -> Unit,
  onRenamePlaylist: (UserPlaylist) -> Unit,
  onDeletePlaylist: (UserPlaylist) -> Unit,
) {
  val trackMap = remember(allTracks) { allTracks.associateBy { it.id } }
  val favCount = remember(allTracks, favoriteTrackIds) { allTracks.count { it.id in favoriteTrackIds } }

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = "${playlists.size + 1} PLAYLISTS",
      style = MaterialTheme.typography.labelSmall,
      color = StudioInkMuted,
    )
    OutlinedButton(
      onClick = onCreatePlaylist,
      border = BorderStroke(1.dp, AtmosCyan.copy(alpha = 0.6f)),
      shape = RoundedCornerShape(12.dp),
      modifier = Modifier.height(48.dp).testTag("create_playlist_button"),
    ) {
      Icon(Icons.Rounded.Add, contentDescription = null, tint = AtmosCyan, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Text("Nueva playlist", color = AtmosCyan, style = MaterialTheme.typography.labelLarge)
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // Built-in smart Favorites playlist
    Surface(
      onClick = onSelectFavorites,
      shape = RoundedCornerShape(16.dp),
      color = StudioSurface,
      border = BorderStroke(1.dp, ObjectAmber.copy(alpha = 0.35f)),
      modifier = Modifier.fillMaxWidth().testTag("playlist_favorites_card"),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = ObjectAmber.copy(alpha = 0.16f),
          modifier = Modifier.size(52.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = Icons.Rounded.Favorite,
              contentDescription = "Favoritos",
              tint = ObjectAmber,
              modifier = Modifier.size(26.dp),
            )
          }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Favoritos",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = StudioInk,
          )
          Text(
            text = "$favCount ${if (favCount == 1) "canción" else "canciones"} · Inteligente",
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkSecondary,
          )
        }
      }
    }

    playlists.forEach { pl ->
      var menuOpen by remember { mutableStateOf(false) }
      val plTracks = pl.trackIds.mapNotNull { trackMap[it] }
      val cover = plTracks.firstOrNull { !it.artworkUriString.isNullOrBlank() || it.artworkResId != null } ?: plTracks.firstOrNull()

      Surface(
        onClick = { onSelectPlaylist(pl) },
        shape = RoundedCornerShape(16.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
        modifier = Modifier.fillMaxWidth().testTag("playlist_card_${pl.id}"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          ArtworkBox(
            artworkUriString = cover?.artworkUriString,
            artworkResId = cover?.artworkResId,
            contentDescription = "Portada de ${pl.name}",
            cornerRadius = 12.dp,
            fallbackIcon = Icons.AutoMirrored.Rounded.QueueMusic,
            iconSize = 24.dp,
            modifier = Modifier.size(52.dp),
          )
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = pl.name,
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = StudioInk,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${plTracks.size} ${if (plTracks.size == 1) "canción" else "canciones"}",
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkSecondary,
            )
          }
          Box {
            IconButton(
              onClick = { menuOpen = true },
              modifier = Modifier.testTag("playlist_menu_${pl.id}"),
            ) {
              Icon(Icons.Rounded.MoreVert, contentDescription = "Opciones de playlist", tint = StudioInkSecondary)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
              DropdownMenuItem(
                text = { Text("Renombrar") },
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = {
                  menuOpen = false
                  onRenamePlaylist(pl)
                },
              )
              DropdownMenuItem(
                text = { Text("Eliminar") },
                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                onClick = {
                  menuOpen = false
                  onDeletePlaylist(pl)
                },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun GenresTabContent(
  genres: List<GenreGroup>,
  onSelectGenre: (GenreGroup) -> Unit,
) {
  if (genres.isEmpty()) {
    BrowseEmptyState(
      icon = Icons.Outlined.Category,
      title = "Sin géneros",
      subtitle = "Los géneros aparecerán aquí al escanear o añadir canciones con metadatos.",
    )
    return
  }
  Text(
    text = "${genres.size} GÉNERO${if (genres.size == 1) "" else "S"}",
    style = MaterialTheme.typography.labelSmall,
    color = StudioInkMuted,
  )
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    genres.chunked(2).forEachIndexed { rowIdx, pair ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        pair.forEachIndexed { colIdx, genre ->
          val accent = GenreAccents[(rowIdx * 2 + colIdx) % GenreAccents.size]
          Surface(
            onClick = { onSelectGenre(genre) },
            shape = RoundedCornerShape(18.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.3f)),
            modifier = Modifier.weight(1f).height(104.dp).testTag("genre_card_${genre.name}"),
          ) {
            Box(
              modifier =
                Modifier.background(
                  Brush.linearGradient(
                    colors = listOf(accent.copy(alpha = 0.22f), StudioSurface),
                  )
                ).padding(14.dp),
            ) {
              Column(
                modifier = Modifier.align(Alignment.BottomStart),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = genre.name,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.SemiBold,
                  color = StudioInk,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "${genre.tracks.size} ${if (genre.tracks.size == 1) "canción" else "canciones"}",
                  style = MaterialTheme.typography.labelSmall,
                  color = accent,
                )
              }
              Icon(
                imageVector = Icons.Outlined.Category,
                contentDescription = null,
                tint = accent.copy(alpha = 0.65f),
                modifier = Modifier.align(Alignment.TopEnd).size(22.dp),
              )
            }
          }
        }
        if (pair.size == 1) {
          Spacer(modifier = Modifier.weight(1f))
        }
      }
    }
  }
}

@Composable
internal fun CollectionDetailView(
  title: String,
  subtitle: String,
  artworkTrack: SpatialTrack?,
  fallbackIcon: ImageVector,
  tracks: List<SpatialTrack>,
  activeTrackId: String,
  isPlaying: Boolean,
  favoriteTrackIds: Set<String>,
  showTrackNumbers: Boolean = false,
  onBack: () -> Unit,
  onPlayAll: () -> Unit,
  onShuffleAll: () -> Unit,
  onSelectTrack: (SpatialTrack) -> Unit,
  onToggleFavorite: (String) -> Unit,
  onInspectTrack: (SpatialTrack) -> Unit,
  onAddToPlaylist: (SpatialTrack) -> Unit,
  onRemoveFromPlaylist: ((SpatialTrack) -> Unit)? = null,
  onDeleteTrack: ((SpatialTrack) -> Unit)? = null,
) {
  BackHandler(onBack = onBack)

  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      IconButton(
        onClick = onBack,
        modifier = Modifier.testTag("collection_back_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Volver",
          tint = StudioInk,
        )
      }
      Text(
        text = "Volver a Biblioteca",
        style = MaterialTheme.typography.labelLarge,
        color = StudioInkSecondary,
      )
    }

    // Hero header card
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(20.dp),
      color = StudioSurface,
      border = BorderStroke(1.dp, StudioHairline),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        ArtworkBox(
          artworkUriString = artworkTrack?.artworkUriString,
          artworkResId = artworkTrack?.artworkResId,
          contentDescription = "Portada de $title",
          cornerRadius = 14.dp,
          fallbackIcon = fallbackIcon,
          iconSize = 34.dp,
          modifier = Modifier.size(84.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = StudioInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    // Play / Shuffle actions
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Button(
        onClick = onPlayAll,
        enabled = tracks.isNotEmpty(),
        colors = ButtonDefaults.buttonColors(containerColor = AtmosCyan, contentColor = ObsidianCanvas),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.weight(1f).height(48.dp).testTag("collection_play_all"),
      ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Reproducir", style = MaterialTheme.typography.labelLarge)
      }
      OutlinedButton(
        onClick = onShuffleAll,
        enabled = tracks.isNotEmpty(),
        border = BorderStroke(1.dp, StudioHairline),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.weight(1f).height(48.dp).testTag("collection_shuffle"),
      ) {
        Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = AtmosCyan, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Aleatorio", color = StudioInk, style = MaterialTheme.typography.labelLarge)
      }
    }

    if (tracks.isEmpty()) {
      BrowseEmptyState(
        icon = fallbackIcon,
        title = "Sin canciones",
        subtitle = "Añade canciones desde la pestaña Canciones usando el menú de opciones.",
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tracks.forEach { track ->
          TrackRowCard(
            track = track,
            isActive = activeTrackId == track.id,
            isPlaying = isPlaying && activeTrackId == track.id,
            isFavorite = track.id in favoriteTrackIds,
            showTrackNumber = showTrackNumbers,
            onClick = { onSelectTrack(track) },
            onToggleFavorite = { onToggleFavorite(track.id) },
            onInspect = { onInspectTrack(track) },
            onAddToPlaylist = { onAddToPlaylist(track) },
            onRemoveFromPlaylist = onRemoveFromPlaylist?.let { fn -> { fn(track) } },
            onDelete = if (!track.isDemo && onDeleteTrack != null) ({ onDeleteTrack(track) }) else null,
          )
        }
      }
    }
  }
}

@Composable
internal fun BrowseEmptyState(
  icon: ImageVector,
  title: String,
  subtitle: String,
) {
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
        imageVector = icon,
        contentDescription = null,
        tint = StudioInkMuted,
        modifier = Modifier.size(36.dp),
      )
      Text(text = title, style = MaterialTheme.typography.titleMedium, color = StudioInk)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkMuted,
        textAlign = TextAlign.Center,
      )
    }
  }
}

@Composable
internal fun PlaylistNameDialog(
  title: String,
  confirmLabel: String,
  initialName: String = "",
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var text by remember(initialName) { mutableStateOf(initialName) }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = StudioSurface,
    title = { Text(title, color = StudioInk) },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        placeholder = { Text("Nombre de la playlist", color = StudioInkMuted) },
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AtmosCyan,
            unfocusedBorderColor = StudioHairline,
            focusedContainerColor = StudioSurfaceHigh,
            unfocusedContainerColor = StudioSurfaceHigh,
          ),
        modifier = Modifier.fillMaxWidth().testTag("playlist_name_input"),
      )
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(text) },
        enabled = text.trim().isNotEmpty(),
        colors = ButtonDefaults.buttonColors(containerColor = AtmosCyan, contentColor = ObsidianCanvas),
        modifier = Modifier.testTag("playlist_dialog_confirm"),
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancelar", color = StudioInkSecondary)
      }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToPlaylistSheet(
  track: SpatialTrack,
  playlists: List<UserPlaylist>,
  onDismiss: () -> Unit,
  onPickPlaylist: (UserPlaylist) -> Unit,
  onCreateNew: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss, containerColor = StudioSurface) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = "Añadir a playlist",
        style = MaterialTheme.typography.titleLarge,
        color = StudioInk,
      )
      Text(
        text = "${track.title} · ${track.artist}",
        style = MaterialTheme.typography.bodySmall,
        color = StudioInkSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      HorizontalDivider(color = StudioHairline)

      Surface(
        onClick = {
          onDismiss()
          onCreateNew()
        },
        shape = RoundedCornerShape(14.dp),
        color = AtmosCyanContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, AtmosCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().testTag("sheet_create_playlist_button"),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(Icons.Rounded.Add, contentDescription = null, tint = AtmosCyan)
          Text(
            text = "Crear nueva playlist",
            style = MaterialTheme.typography.titleSmall,
            color = AtmosCyan,
          )
        }
      }

      if (playlists.isEmpty()) {
        Text(
          text = "Aún no tienes playlists creadas.",
          style = MaterialTheme.typography.bodySmall,
          color = StudioInkMuted,
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else {
        playlists.forEach { pl ->
          val alreadyIn = track.id in pl.trackIds
          Surface(
            onClick = {
              onPickPlaylist(pl)
              onDismiss()
            },
            shape = RoundedCornerShape(14.dp),
            color = StudioSurfaceHigh,
            modifier = Modifier.fillMaxWidth().testTag("pick_playlist_${pl.id}"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = pl.name,
                  style = MaterialTheme.typography.titleSmall,
                  color = StudioInk,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "${pl.trackIds.size} canciones",
                  style = MaterialTheme.typography.labelSmall,
                  color = StudioInkMuted,
                )
              }
              if (alreadyIn) {
                Text(
                  text = "Ya incluida",
                  style = MaterialTheme.typography.labelSmall,
                  color = AtmosCyan,
                )
              }
            }
          }
        }
      }
      Spacer(modifier = Modifier.height(20.dp))
    }
  }
}
