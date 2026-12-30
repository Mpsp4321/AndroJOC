package com.example.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.openjoc.SpatialTrack

/**
 * Scans local device audio files via `MediaStore.Audio.Media` supporting:
 * `.m4a`, `.mp4`, `.ec3`, `.eac3`, `.ac3`, `.mp3`, `.aac`, `.opus`, `.ogg`, `.oga`, `.flac`, `.alac`, `.wav`.
 *
 * Uses `ALBUM_ID` artwork URIs for fast initial discovery and upgrades every track with
 * [AudioMetadataDecoder] (embedded high-res cover art downscaled to ≤512 px + codec/bitrate/genre/year).
 */
object DeviceMusicScanner {

  val SUPPORTED_EXTENSIONS =
    setOf(
      "m4a", "mp4", "ec3", "eac3", "ac3",
      "mp3", "aac", "adts",
      "opus", "ogg", "oga",
      "flac", "alac",
      "wav", "wave",
    )

  fun scanDeviceMusic(
    context: Context,
    onProgress: (scanned: Int, total: Int) -> Unit = { _, _ -> },
  ): List<SpatialTrack> {
    val resolver = context.contentResolver
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val genreMap = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) queryLegacyGenreMap(context) else emptyMap()

    val projection = buildList {
      add(MediaStore.Audio.Media._ID)
      add(MediaStore.Audio.Media.DISPLAY_NAME)
      add(MediaStore.Audio.Media.TITLE)
      add(MediaStore.Audio.Media.ARTIST)
      add(MediaStore.Audio.Media.ALBUM)
      add(MediaStore.Audio.Media.ALBUM_ID)
      add(MediaStore.Audio.Media.DURATION)
      add(MediaStore.Audio.Media.SIZE)
      add(MediaStore.Audio.Media.MIME_TYPE)
      add(MediaStore.Audio.Media.YEAR)
      add(MediaStore.Audio.Media.TRACK)
      add(MediaStore.Audio.Media.COMPOSER)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        add(MediaStore.Audio.Media.GENRE)
        add(MediaStore.Audio.Media.ALBUM_ARTIST)
        add(MediaStore.Audio.Media.DISC_NUMBER)
      }
    }.toTypedArray()

    // Include music OR supported extensions even if Android didn't classify .ec3/.opus/.alac as IS_MUSIC
    val selection = "${MediaStore.Audio.Media.SIZE} > 0"
    val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

    data class Candidate(
      val uri: Uri,
      val fileName: String,
      val hints: AudioMetadataDecoder.MediaStoreHints,
    )

    val candidates = mutableListOf<Candidate>()
    runCatching {
      resolver.query(collection, projection, selection, null, sortOrder)?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
        val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
        val albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
        val albumIdCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
        val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
        val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
        val yearCol = cursor.getColumnIndex(MediaStore.Audio.Media.YEAR)
        val trackCol = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
        val composerCol = cursor.getColumnIndex(MediaStore.Audio.Media.COMPOSER)
        val genreCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cursor.getColumnIndex(MediaStore.Audio.Media.GENRE) else -1
        val albumArtistCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST) else -1
        val discCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cursor.getColumnIndex(MediaStore.Audio.Media.DISC_NUMBER) else -1

        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val fileName = (if (nameCol >= 0) cursor.getString(nameCol) else null) ?: "track_$id"
          val ext = fileName.substringAfterLast('.', "").lowercase()
          val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
          val durationMs = if (durCol >= 0) cursor.getLong(durCol) else 0L
          val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L

          val supportedExt = ext in SUPPORTED_EXTENSIONS
          val supportedMime = mime != null && (mime.startsWith("audio/") || mime == "video/mp4")
          if (!supportedExt && !supportedMime) continue

          // Filter out short system UI clicks / notifications (< 5 s unless spatial extension)
          val isSpatialExt = ext in setOf("ec3", "eac3", "ac3", "flac", "alac", "wav")
          if (durationMs in 1L..4999L && !isSpatialExt) continue

          val rawTrack = if (trackCol >= 0) cursor.getInt(trackCol) else 0
          val parsedDisc =
            if (discCol >= 0 && cursor.getInt(discCol) > 0) cursor.getInt(discCol)
            else if (rawTrack >= 1000) rawTrack / 1000 else 0
          val parsedTrack = if (rawTrack >= 1000) rawTrack % 1000 else rawTrack

          val albumId = if (albumIdCol >= 0) cursor.getLong(albumIdCol) else -1L
          val albumArtUri =
            if (albumId > 0L) {
              ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), albumId).toString()
            } else null

          val contentUri = ContentUris.withAppendedId(collection, id)
          val genre =
            (if (genreCol >= 0) cursor.getString(genreCol) else null)?.takeIf { it.isNotBlank() }
              ?: genreMap[id]

          candidates.add(
            Candidate(
              uri = contentUri,
              fileName = fileName,
              hints =
                AudioMetadataDecoder.MediaStoreHints(
                  title = if (titleCol >= 0) cursor.getString(titleCol) else null,
                  artist = if (artistCol >= 0) cursor.getString(artistCol) else null,
                  album = if (albumCol >= 0) cursor.getString(albumCol) else null,
                  albumArtist = if (albumArtistCol >= 0) cursor.getString(albumArtistCol) else null,
                  genre = genre,
                  year = if (yearCol >= 0) cursor.getInt(yearCol) else 0,
                  trackNumber = parsedTrack,
                  discNumber = parsedDisc,
                  composer = if (composerCol >= 0) cursor.getString(composerCol) else null,
                  durationMs = durationMs,
                  sizeBytes = sizeBytes,
                  mimeType = mime,
                  fallbackArtworkUri = albumArtUri,
                ),
            )
          )
        }
      }
    }

    val total = candidates.size
    if (total == 0) return emptyList()

    val results = ArrayList<SpatialTrack>(total)
    candidates.forEachIndexed { idx, candidate ->
      results.add(
        AudioMetadataDecoder.decodeTrack(
          context = context,
          uri = candidate.uri,
          explicitFileName = candidate.fileName,
          hints = candidate.hints,
          readFullCoverIfMissing = true,
        )
      )
      if ((idx + 1) % 3 == 0 || idx == total - 1) {
        onProgress(idx + 1, total)
      }
    }
    return results
  }

  /** Pre-Android 11 fallback mapping audio IDs to their MediaStore genre name. */
  private fun queryLegacyGenreMap(context: Context): Map<Long, String> {
    val map = mutableMapOf<Long, String>()
    runCatching {
      val resolver = context.contentResolver
      val genresUri = MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI
      resolver.query(
        genresUri,
        arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
        null,
        null,
        null,
      )?.use { gCursor ->
        val gIdCol = gCursor.getColumnIndex(MediaStore.Audio.Genres._ID)
        val gNameCol = gCursor.getColumnIndex(MediaStore.Audio.Genres.NAME)
        while (gCursor.moveToNext()) {
          val gId = gCursor.getLong(gIdCol)
          val gName = gCursor.getString(gNameCol)?.takeIf { it.isNotBlank() } ?: continue
          val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", gId)
          resolver.query(membersUri, arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null)?.use { mCursor ->
            val audioIdCol = mCursor.getColumnIndex(MediaStore.Audio.Genres.Members.AUDIO_ID)
            while (mCursor.moveToNext()) {
              map.putIfAbsent(mCursor.getLong(audioIdCol), gName)
            }
          }
        }
      }
    }
    return map
  }
}
