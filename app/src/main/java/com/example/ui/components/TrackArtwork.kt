package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.openjoc.SpatialTrack
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh
import java.io.File

/**
 * Resolves a Coil model preferring extracted/cached cover art (`artworkUriString`),
 * falling back to a bundled drawable resource (`artworkResId`).
 */
fun resolveArtworkModel(artworkUriString: String?, artworkResId: Int?): Any? {
  val raw = artworkUriString?.trim().orEmpty()
  if (raw.isNotEmpty()) {
    return when {
      raw.startsWith("/") -> File(raw)
      raw.startsWith("file://") -> File(Uri.parse(raw).path ?: raw.removePrefix("file://"))
      else -> Uri.parse(raw)
    }
  }
  return artworkResId
}

@Composable
fun TrackArtwork(
  track: SpatialTrack,
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 12.dp,
  isPlaying: Boolean = false,
  showFormatLabelOnFallback: Boolean = false,
  borderColor: Color = StudioHairline,
  elevation: Dp = 0.dp,
  iconSize: Dp = 24.dp,
  fallbackIcon: ImageVector = Icons.Outlined.AudioFile,
) {
  ArtworkBox(
    artworkUriString = track.artworkUriString,
    artworkResId = track.artworkResId,
    contentDescription = "Portada de ${track.title}",
    fallbackLabel = if (showFormatLabelOnFallback) track.formatBadge else null,
    modifier = modifier,
    cornerRadius = cornerRadius,
    borderColor = borderColor,
    elevation = elevation,
    iconSize = iconSize,
    fallbackIcon = if (isPlaying) Icons.Rounded.GraphicEq else fallbackIcon,
    accentColor = AtmosCyan,
  )
}

@Composable
fun ArtworkBox(
  artworkUriString: String?,
  artworkResId: Int?,
  contentDescription: String,
  modifier: Modifier = Modifier,
  cornerRadius: Dp = 12.dp,
  fallbackLabel: String? = null,
  borderColor: Color = StudioHairline,
  elevation: Dp = 0.dp,
  iconSize: Dp = 28.dp,
  fallbackIcon: ImageVector = Icons.Outlined.Album,
  accentColor: Color = AtmosCyan,
) {
  val shape = RoundedCornerShape(cornerRadius)
  val model = remember(artworkUriString, artworkResId) {
    resolveArtworkModel(artworkUriString, artworkResId)
  }
  val isPreview = LocalInspectionMode.current
  val context = LocalContext.current

  Surface(
    modifier = modifier,
    shape = shape,
    color = StudioSurface,
    border = BorderStroke(1.dp, borderColor),
    shadowElevation = elevation,
  ) {
    if (model != null) {
      val previewPainter =
        if (isPreview && artworkResId != null) painterResource(artworkResId) else null
      val request =
        remember(model, context) {
          ImageRequest.Builder(context)
            .data(model)
            .crossfade(true)
            .build()
        }
      Box(modifier = Modifier.fillMaxSize()) {
        // Subtle gradient sits behind the image while it loads or if a content:// cover fails
        Box(
          modifier =
            Modifier.fillMaxSize().background(
              Brush.radialGradient(
                colors = listOf(AtmosCyanContainer.copy(alpha = 0.65f), StudioSurfaceHigh, ObsidianCanvas),
              )
            ),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = fallbackIcon,
            contentDescription = null,
            tint = accentColor.copy(alpha = 0.5f),
            modifier = Modifier.size(iconSize),
          )
        }
        AsyncImage(
          model = request,
          contentDescription = contentDescription,
          placeholder = previewPainter,
          error = previewPainter,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize().clip(shape),
        )
      }
    } else {
      Box(
        modifier =
          Modifier.fillMaxSize().background(
            Brush.radialGradient(
              colors = listOf(accentColor.copy(alpha = 0.18f), StudioSurfaceHigh, ObsidianCanvas),
            )
          ),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = fallbackIcon,
            contentDescription = contentDescription,
            tint = accentColor,
            modifier = Modifier.size(iconSize),
          )
          if (!fallbackLabel.isNullOrBlank()) {
            Text(
              text = fallbackLabel,
              style = MaterialTheme.typography.labelMedium,
              color = accentColor,
            )
          }
        }
      }
    }
  }
}
