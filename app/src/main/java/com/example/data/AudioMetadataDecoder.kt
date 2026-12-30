package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.openjoc.Eac3JocBitstreamParser
import com.example.openjoc.SpatialTrack
import com.example.openjoc.StreamAnalysisReport
import com.example.openjoc.UniversalFormatParser
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Full metadata + embedded cover-art decoder supporting:
 * **E-AC-3 JOC / AC-3, MP3 (ID3v2 APIC), AAC-LC, HE-AAC, Opus, Ogg Vorbis, FLAC, ALAC, and WAV**.
 *
 * Uses `MediaMetadataRetriever` first, then falls back to clean-room binary parsing for
 * container headers (e.g., MP4/M4A `covr`, ID3v2 `APIC`, FLAC `METADATA_BLOCK_PICTURE`),
 * downscaling large covers (such as 4000×4000 Atmos artwork) safely to ≤512×512 cached JPEGs
 * in `cacheDir/artwork/` so scrolling stays smooth and low-memory.
 */
object AudioMetadataDecoder {

  const val UNKNOWN_ARTIST = "Artista desconocido"
  const val UNKNOWN_ALBUM = "Álbum desconocido"
  const val UNKNOWN_GENRE = "Sin género"

  data class MediaStoreHints(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null,
    val year: Int = 0,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val composer: String? = null,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val mimeType: String? = null,
    val fallbackArtworkUri: String? = null,
  )

  fun decodeTrack(
    context: Context,
    uri: Uri,
    explicitFileName: String? = null,
    hints: MediaStoreHints? = null,
    readFullCoverIfMissing: Boolean = true,
  ): SpatialTrack {
    val fileName = explicitFileName ?: queryFileName(context, uri) ?: "Audio"
    val fileSize = hints?.sizeBytes?.takeIf { it > 0L } ?: queryFileSize(context, uri)

    // Read representative header window (256 KB covers moov/dec3, FLAC STREAMINFO, ID3v2, Ogg, ADTS)
    val headerBytes = readBytesWindow(context, uri, maxBytes = 256 * 1024)
    val analysis =
      Eac3JocBitstreamParser.analyze(
        fileName = fileName,
        bytes = headerBytes,
        totalFileSizeBytes = if (fileSize > 0L) fileSize else headerBytes.size.toLong(),
      )

    var title = hints?.title?.takeIf { it.isNotBlank() }
    var artist = hints?.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
    var album = hints?.album?.takeIf { it.isNotBlank() && it != "<unknown>" }
    var albumArtist = hints?.albumArtist?.takeIf { it.isNotBlank() && it != "<unknown>" }
    var genre = hints?.genre?.takeIf { it.isNotBlank() && it != "<unknown>" }
    var composer = hints?.composer?.takeIf { it.isNotBlank() }
    var year = hints?.year ?: 0
    var trackNum = hints?.trackNumber ?: 0
    var discNum = hints?.discNumber ?: 0
    var durationMs = hints?.durationMs ?: 0L
    var bitrateKbps = analysis.bitrateKbps
    var sampleRateHz = analysis.sampleRateHz
    var embeddedPicBytes: ByteArray? = null

    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(context, uri)
      if (title.isNullOrBlank()) {
        title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()
      }
      if (artist.isNullOrBlank()) {
        artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim()
      }
      if (album.isNullOrBlank()) {
        album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
      }
      if (albumArtist.isNullOrBlank()) {
        albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.trim()
      }
      if (genre.isNullOrBlank()) {
        genre = cleanGenre(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE))
      }
      if (composer.isNullOrBlank()) {
        composer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER)?.trim()
      }
      if (year <= 0) {
        year = parseYear(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR))
          .takeIf { it > 0 }
          ?: parseYear(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
      }
      if (trackNum <= 0) {
        trackNum = parseLeadingNumber(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
      }
      if (discNum <= 0) {
        discNum = parseLeadingNumber(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER))
      }
      if (durationMs <= 0L) {
        durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      }
      if (bitrateKbps <= 0) {
        val bps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
        if (bps >= 8000L) bitrateKbps = (bps / 1000L).toInt()
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val sr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
        if (sr in 8000..384000) sampleRateHz = sr
      }
      embeddedPicBytes = runCatching { retriever.embeddedPicture }.getOrNull()
    } catch (_: Exception) {
      // Fallback gracefully to header inspection & MediaStore hints
    } finally {
      runCatching { retriever.release() }
    }

    // Fallback binary cover-art extraction (MP4 covr / ID3v2 APIC / FLAC PICTURE)
    if (embeddedPicBytes == null && readFullCoverIfMissing) {
      embeddedPicBytes = UniversalFormatParser.extractEmbeddedArtworkBytes(headerBytes)
      if (embeddedPicBytes == null && fileSize in 1..(8 * 1024 * 1024)) {
        val larger = readBytesWindow(context, uri, maxBytes = 3 * 1024 * 1024)
        embeddedPicBytes = UniversalFormatParser.extractEmbeddedArtworkBytes(larger)
      }
    }

    val artworkUri =
      when {
        embeddedPicBytes != null && embeddedPicBytes.isNotEmpty() ->
          cacheDownscaledArtwork(context, uri.toString(), embeddedPicBytes)
            ?: hints?.fallbackArtworkUri
        else -> hints?.fallbackArtworkUri
      }

    val bitDepth = UniversalFormatParser.detectBitDepth(headerBytes)
    val formatBadge = resolveFormatBadge(fileName, hints?.mimeType, analysis)
    val channelBadge = analysis.channelConfigLabel.ifBlank { "2.0 Stereo" }
    val resolvedDuration =
      when {
        durationMs > 0L -> durationMs
        analysis.durationMs > 0L -> analysis.durationMs
        else -> 180_000L
      }
    val stableId = "dev_${sha1Short(uri.toString())}"

    return SpatialTrack(
      id = if (uri.scheme == "content") stableId else "local_${UUID.randomUUID()}",
      title = title?.takeIf { it.isNotBlank() } ?: fileName.substringBeforeLast('.'),
      artist = artist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN_ARTIST,
      formatBadge = formatBadge,
      channelBadge = channelBadge,
      durationMs = resolvedDuration,
      sampleRateHz = sampleRateHz,
      bitrateKbps = bitrateKbps,
      isDemo = false,
      uriString = uri.toString(),
      artworkUriString = artworkUri,
      album = album?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN_ALBUM,
      albumArtist = albumArtist?.takeIf { it.isNotBlank() } ?: "",
      genre = genre?.takeIf { it.isNotBlank() } ?: UNKNOWN_GENRE,
      year = year,
      trackNumber = trackNum,
      discNumber = discNum,
      composer = composer?.takeIf { it.isNotBlank() } ?: "",
      bitDepth = bitDepth,
      fileSizeBytes = fileSize,
      analysisReport = analysis.copy(durationMs = resolvedDuration, sampleRateHz = sampleRateHz, bitrateKbps = bitrateKbps),
    )
  }

  private fun resolveFormatBadge(
    fileName: String,
    mimeType: String?,
    report: StreamAnalysisReport,
  ): String {
    val codec = report.codecDetected
    return when {
      report.isEac3JocDetected -> "E-AC-3 JOC"
      codec.contains("E-AC-3", ignoreCase = true) -> "E-AC-3"
      codec.contains("AC-3", ignoreCase = true) -> "AC-3"
      codec.contains("ALAC", ignoreCase = true) -> "ALAC"
      codec.contains("FLAC", ignoreCase = true) -> "FLAC"
      codec.contains("Opus", ignoreCase = true) -> "Opus"
      codec.contains("Vorbis", ignoreCase = true) -> "Vorbis"
      codec.contains("HE-AACv2", ignoreCase = true) -> "HE-AACv2"
      codec.contains("HE-AAC", ignoreCase = true) -> "HE-AAC"
      codec.contains("AAC-LC", ignoreCase = true) -> "AAC-LC"
      codec.contains("AAC", ignoreCase = true) -> "AAC"
      codec.contains("MP3", ignoreCase = true) -> "MP3"
      codec.contains("ADM", ignoreCase = true) -> "ADM WAV"
      codec.contains("PCM WAV", ignoreCase = true) -> "WAV"
      else -> {
        val ext = fileName.substringAfterLast('.', "").uppercase()
        when (ext) {
          "MP3", "FLAC", "ALAC", "WAV", "OPUS", "OGG", "OGA", "AAC", "M4A", "EC3", "EAC3", "AC3" -> ext
          else -> mimeType?.substringAfterLast('/', "AUDIO")?.uppercase()?.take(8) ?: "AUDIO"
        }
      }
    }
  }

  /** Safely decodes & downscales cover art (including 4000×4000 JPEGs) to ≤512 px cached JPEG. */
  private fun cacheDownscaledArtwork(context: Context, key: String, rawBytes: ByteArray): String? {
    return runCatching {
      val dir = File(context.cacheDir, "artwork").apply { mkdirs() }
      val target = File(dir, "${sha1Short(key)}.jpg")
      if (target.exists() && target.length() > 128L) {
        return Uri.fromFile(target).toString()
      }

      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
      val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
      if (maxDim <= 0) return null

      var sampleSize = 1
      while (maxDim / sampleSize > 512) {
        sampleSize *= 2
      }

      val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
      val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
      try {
        FileOutputStream(target).use { fos ->
          bmp.compress(Bitmap.CompressFormat.JPEG, 86, fos)
        }
      } finally {
        bmp.recycle()
      }
      Uri.fromFile(target).toString()
    }.getOrNull()
  }

  fun readBytesWindow(context: Context, uri: Uri, maxBytes: Int): ByteArray {
    return runCatching {
      context.contentResolver.openInputStream(uri)?.use { stream ->
        val out = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
          val read = stream.read(out, total, maxBytes - total)
          if (read <= 0) break
          total += read
        }
        if (total == maxBytes) out else out.copyOf(total)
      } ?: ByteArray(0)
    }.getOrDefault(ByteArray(0))
  }

  private fun queryFileName(context: Context, uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()
  }

  private fun queryFileSize(context: Context, uri: Uri): Long {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
      } ?: 0L
    }.getOrDefault(0L)
  }

  private fun cleanGenre(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    // Some ID3v1 tags store numeric genre like "(17)" or "17"
    if (trimmed.matches(Regex("^\\(\\d+\\)$")) || trimmed.all { it.isDigit() }) {
      val id = trimmed.trim('(', ')').toIntOrNull() ?: return trimmed
      return ID3V1_GENRES.getOrElse(id) { trimmed }
    }
    return trimmed
  }

  private fun parseYear(raw: String?): Int {
    if (raw.isNullOrBlank()) return 0
    val match = Regex("(19|20)\\d{2}").find(raw) ?: return 0
    return match.value.toIntOrNull() ?: 0
  }

  private fun parseLeadingNumber(raw: String?): Int {
    if (raw.isNullOrBlank()) return 0
    return raw.substringBefore('/').trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
  }

  private fun sha1Short(text: String): String {
    val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(10).joinToString("") { "%02x".format(it) }
  }

  private val ID3V1_GENRES =
    arrayOf(
      "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop",
      "Jazz", "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock",
      "Techno", "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack",
      "Euro-Techno", "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance",
      "Classical", "Instrumental", "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise",
      "Alternative Rock", "Bass", "Soul", "Punk", "Space", "Meditative", "Instrumental Pop",
      "Instrumental Rock", "Ethnic", "Gothic", "Darkwave", "Techno-Industrial", "Electronic",
      "Pop-Folk", "Eurodance", "Dream", "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40",
      "Christian Rap", "Pop/Funk", "Jungle", "Native US", "Cabaret", "New Wave", "Psychedelic",
      "Rave", "Showtunes", "Trailer", "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka",
      "Retro", "Musical", "Rock & Roll", "Hard Rock", "Folk", "Latin", "Balada",
    )
}
