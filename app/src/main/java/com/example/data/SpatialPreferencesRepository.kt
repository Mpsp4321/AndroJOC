package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.binaural.BinauralRenderConfig
import com.example.openjoc.DialnormMode
import com.example.openjoc.HrtfProfile
import com.example.openjoc.SpatialTrack
import com.example.openjoc.SpeakerLayoutPreset
import com.example.openjoc.StreamAnalysisReport
import com.example.openjoc.UserPlaylist
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.spatialDataStore: DataStore<Preferences> by preferencesDataStore(name = "spatial_joc_prefs")

data class PersistedAppPreferences(
  val config: BinauralRenderConfig = BinauralRenderConfig(),
  val importedTracks: List<SpatialTrack> = emptyList(),
  val favoriteTrackIds: Set<String> = emptySet(),
  val playlists: List<UserPlaylist> = emptyList(),
  val showSpatialScene: Boolean = false,
)

class SpatialPreferencesRepository(private val context: Context) {
  private object Keys {
    val HRTF_PROFILE = stringPreferencesKey("hrtf_profile")
    val SPEAKER_LAYOUT = stringPreferencesKey("speaker_layout")
    val ROOM_AMBIENCE = floatPreferencesKey("room_ambience")
    val LFE_LEVEL_DB = floatPreferencesKey("lfe_level_db")
    val OBJECT_SPREAD = floatPreferencesKey("object_spread")
    val CROSSFEED = floatPreferencesKey("crossfeed")
    val BYPASS_STEREO = booleanPreferencesKey("bypass_stereo")
    val ENABLE_JOC_OBJECTS = booleanPreferencesKey("enable_joc_objects")
    val DIALNORM_MODE = stringPreferencesKey("dialnorm_mode")
    val OUTPUT_GAIN_DB = floatPreferencesKey("output_gain_db")
    val SHOW_SPATIAL_SCENE = booleanPreferencesKey("show_spatial_scene")
    val FAVORITE_IDS = stringSetPreferencesKey("favorite_track_ids")
    val IMPORTED_TRACKS_JSON = stringPreferencesKey("imported_tracks_json")
    val PLAYLISTS_JSON = stringPreferencesKey("playlists_json")
  }

  val preferencesFlow: Flow<PersistedAppPreferences> =
    context.spatialDataStore.data.map { prefs ->
      val profile =
        prefs[Keys.HRTF_PROFILE]
          ?.let { runCatching { HrtfProfile.valueOf(it) }.getOrNull() }
          ?: HrtfProfile.SADIE_II_D1_KU100
      val layout =
        prefs[Keys.SPEAKER_LAYOUT]
          ?.let { runCatching { SpeakerLayoutPreset.valueOf(it) }.getOrNull() }
          ?: SpeakerLayoutPreset.ATMOS_7_1_4
      val dialnormMode =
        prefs[Keys.DIALNORM_MODE]
          ?.let { runCatching { DialnormMode.valueOf(it) }.getOrNull() }
          ?: DialnormMode.CALIBRATED
      val config =
        BinauralRenderConfig(
          hrtfProfile = profile,
          speakerLayout = layout,
          roomAmbience = prefs[Keys.ROOM_AMBIENCE] ?: 0.22f,
          lfeLevelDb = prefs[Keys.LFE_LEVEL_DB] ?: 0f,
          objectSpreadScale = prefs[Keys.OBJECT_SPREAD] ?: 1.0f,
          crossfeedAmount = prefs[Keys.CROSSFEED] ?: 0.14f,
          bypassToStereo = prefs[Keys.BYPASS_STEREO] ?: false,
          enableJocObjects = prefs[Keys.ENABLE_JOC_OBJECTS] ?: true,
          dialnormMode = dialnormMode,
          outputGainDb = (prefs[Keys.OUTPUT_GAIN_DB] ?: 0.0f).coerceIn(-12f, 12f),
        )
      PersistedAppPreferences(
        config = config,
        importedTracks = decodeTracksJson(prefs[Keys.IMPORTED_TRACKS_JSON]),
        favoriteTrackIds = prefs[Keys.FAVORITE_IDS] ?: emptySet(),
        playlists = decodePlaylistsJson(prefs[Keys.PLAYLISTS_JSON]),
        showSpatialScene = prefs[Keys.SHOW_SPATIAL_SCENE] ?: false,
      )
    }

  suspend fun saveConfig(config: BinauralRenderConfig) {
    context.spatialDataStore.edit { prefs ->
      prefs[Keys.HRTF_PROFILE] = config.hrtfProfile.name
      prefs[Keys.SPEAKER_LAYOUT] = config.speakerLayout.name
      prefs[Keys.ROOM_AMBIENCE] = config.roomAmbience
      prefs[Keys.LFE_LEVEL_DB] = config.lfeLevelDb
      prefs[Keys.OBJECT_SPREAD] = config.objectSpreadScale
      prefs[Keys.CROSSFEED] = config.crossfeedAmount
      prefs[Keys.BYPASS_STEREO] = config.bypassToStereo
      prefs[Keys.ENABLE_JOC_OBJECTS] = config.enableJocObjects
      prefs[Keys.DIALNORM_MODE] = config.dialnormMode.name
      prefs[Keys.OUTPUT_GAIN_DB] = config.outputGainDb
    }
  }

  suspend fun saveShowSpatialScene(show: Boolean) {
    context.spatialDataStore.edit { prefs ->
      prefs[Keys.SHOW_SPATIAL_SCENE] = show
    }
  }

  suspend fun saveFavoriteIds(ids: Set<String>) {
    context.spatialDataStore.edit { prefs ->
      prefs[Keys.FAVORITE_IDS] = ids
    }
  }

  suspend fun saveImportedTracks(tracks: List<SpatialTrack>) {
    val json = encodeTracksJson(tracks)
    context.spatialDataStore.edit { prefs ->
      prefs[Keys.IMPORTED_TRACKS_JSON] = json
    }
  }

  suspend fun savePlaylists(playlists: List<UserPlaylist>) {
    val json = encodePlaylistsJson(playlists)
    context.spatialDataStore.edit { prefs ->
      prefs[Keys.PLAYLISTS_JSON] = json
    }
  }

  private fun encodePlaylistsJson(playlists: List<UserPlaylist>): String {
    val arr = JSONArray()
    playlists.forEach { pl ->
      val obj = JSONObject()
      obj.put("id", pl.id)
      obj.put("name", pl.name)
      obj.put("createdAtMs", pl.createdAtMs)
      val ids = JSONArray()
      pl.trackIds.forEach { ids.put(it) }
      obj.put("trackIds", ids)
      arr.put(obj)
    }
    return arr.toString()
  }

  private fun decodePlaylistsJson(raw: String?): List<UserPlaylist> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
          val name = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
          val idsArr = obj.optJSONArray("trackIds")
          val trackIds =
            if (idsArr != null) {
              List(idsArr.length()) { idx -> idsArr.optString(idx) }.filter { it.isNotBlank() }
            } else emptyList()
          add(
            UserPlaylist(
              id = id,
              name = name,
              trackIds = trackIds,
              createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun encodeTracksJson(tracks: List<SpatialTrack>): String {
    val arr = JSONArray()
    tracks.forEach { t ->
      val obj = JSONObject()
      obj.put("id", t.id)
      obj.put("title", t.title)
      obj.put("artist", t.artist)
      obj.put("formatBadge", t.formatBadge)
      obj.put("channelBadge", t.channelBadge)
      obj.put("durationMs", t.durationMs)
      obj.put("sampleRateHz", t.sampleRateHz)
      obj.put("bitrateKbps", t.bitrateKbps)
      obj.put("uriString", t.uriString ?: "")
      obj.put("artworkUriString", t.artworkUriString ?: "")
      obj.put("album", t.album)
      obj.put("albumArtist", t.albumArtist)
      obj.put("genre", t.genre)
      obj.put("year", t.year)
      obj.put("trackNumber", t.trackNumber)
      obj.put("discNumber", t.discNumber)
      obj.put("composer", t.composer)
      obj.put("bitDepth", t.bitDepth)
      obj.put("fileSizeBytes", t.fileSizeBytes)
      t.analysisReport?.let { r ->
        val rep = JSONObject()
        rep.put("fileName", r.fileName)
        rep.put("containerFormat", r.containerFormat)
        rep.put("codecDetected", r.codecDetected)
        rep.put("isEac3JocDetected", r.isEac3JocDetected)
        rep.put("isAtmosMetadataPresent", r.isAtmosMetadataPresent)
        rep.put("sampleRateHz", r.sampleRateHz)
        rep.put("bitrateKbps", r.bitrateKbps)
        rep.put("channelConfigLabel", r.channelConfigLabel)
        rep.put("bsid", r.bsid)
        rep.put("lfeOn", r.lfeOn)
        rep.put("syncFramesScanned", r.syncFramesScanned)
        rep.put("emdfPacketsFound", r.emdfPacketsFound)
        rep.put("jocPacketsFound", r.jocPacketsFound)
        rep.put("oamdPacketsFound", r.oamdPacketsFound)
        rep.put("dialnormDb", r.dialnormDb)
        rep.put("durationMs", r.durationMs)
        rep.put("fileSizeBytes", r.fileSizeBytes)
        rep.put("diagnosticNotes", r.diagnosticNotes)
        obj.put("report", rep)
      }
      arr.put(obj)
    }
    return arr.toString()
  }

  private fun decodeTracksJson(raw: String?): List<SpatialTrack> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          val uriStr = obj.optString("uriString").takeIf { it.isNotBlank() } ?: continue
          val repObj = obj.optJSONObject("report")
          val report =
            repObj?.let { r ->
              StreamAnalysisReport(
                fileName = r.optString("fileName"),
                containerFormat = r.optString("containerFormat"),
                codecDetected = r.optString("codecDetected"),
                isEac3JocDetected = r.optBoolean("isEac3JocDetected"),
                isAtmosMetadataPresent = r.optBoolean("isAtmosMetadataPresent"),
                sampleRateHz = r.optInt("sampleRateHz", 48000),
                bitrateKbps = r.optInt("bitrateKbps", 0),
                channelConfigLabel = r.optString("channelConfigLabel"),
                bsid = r.optInt("bsid", 0),
                lfeOn = r.optBoolean("lfeOn", false),
                syncFramesScanned = r.optInt("syncFramesScanned", 0),
                emdfPacketsFound = r.optInt("emdfPacketsFound", 0),
                jocPacketsFound = r.optInt("jocPacketsFound", 0),
                oamdPacketsFound = r.optInt("oamdPacketsFound", 0),
                dialnormDb = r.optInt("dialnormDb", -31),
                durationMs = r.optLong("durationMs", 0L),
                fileSizeBytes = r.optLong("fileSizeBytes", 0L),
                diagnosticNotes = r.optString("diagnosticNotes"),
              )
            }
          add(
            SpatialTrack(
              id = obj.optString("id"),
              title = obj.optString("title"),
              artist = obj.optString("artist"),
              formatBadge = obj.optString("formatBadge", "M4A"),
              channelBadge = obj.optString("channelBadge", "2.0"),
              durationMs = obj.optLong("durationMs", 180_000L),
              sampleRateHz = obj.optInt("sampleRateHz", 48000),
              bitrateKbps = obj.optInt("bitrateKbps", 0),
              isDemo = false,
              uriString = uriStr,
              artworkUriString = obj.optString("artworkUriString").takeIf { it.isNotBlank() },
              album = obj.optString("album", ""),
              albumArtist = obj.optString("albumArtist", ""),
              genre = obj.optString("genre", ""),
              year = obj.optInt("year", 0),
              trackNumber = obj.optInt("trackNumber", 0),
              discNumber = obj.optInt("discNumber", 0),
              composer = obj.optString("composer", ""),
              bitDepth = obj.optInt("bitDepth", 0),
              fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
              analysisReport = report,
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }
}
