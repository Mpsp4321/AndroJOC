package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Biotech
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.openjoc.DialnormMode
import com.example.openjoc.HrtfProfile
import com.example.openjoc.OpenJocOutputMode
import com.example.openjoc.SpeakerLayoutPreset
import com.example.ui.SpatialUiState
import com.example.ui.components.HrtfFrequencyResponseChart
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.AtmosCyanContainer
import com.example.ui.theme.HeightViolet
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioInkSecondary
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceHigh

/**
 * Lightweight Audio / Binaural Settings screen for OpenJOC HRTF headphone playback.
 * Heavy visualizations (Spatial Scene & HRTF Response Graph) are collapsed/off by default
 * to keep resource consumption minimal.
 */
@Composable
fun BinauralScreen(
  state: SpatialUiState,
  onSelectOutputMode: (OpenJocOutputMode) -> Unit,
  onSelectHrtf: (HrtfProfile) -> Unit,
  onSelectLayout: (SpeakerLayoutPreset) -> Unit,
  onImportSofa: () -> Unit,
  onSelectDialnormMode: (DialnormMode) -> Unit,
  onOutputGainChange: (Float) -> Unit,
  onResetOutputGain: () -> Unit,
  onToggleJocObjects: (Boolean) -> Unit,
  onToggleSpatialScene: (Boolean) -> Unit,
  onToggleHeadTracking: (Boolean) -> Unit,
  onRecenterHead: () -> Unit,
  onManualHeadPose: (yaw: Float, pitch: Float, roll: Float) -> Unit,
  onUpdateProbe: (az: Float, el: Float) -> Unit,
  onRoomAmbienceChange: (Float) -> Unit,
  onLfeChange: (Float) -> Unit,
  onSpreadChange: (Float) -> Unit,
  onCrossfeedChange: (Float) -> Unit,
  onRunSelfTest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scrollState = rememberScrollState()
  var showAdvancedCurve by remember { mutableStateOf(false) }

  val currentOutputMode =
    if (state.config.bypassToStereo) OpenJocOutputMode.STEREO_SPEAKERS
    else OpenJocOutputMode.BINAURAL_HEADPHONES
  val isBinauralEnabled = currentOutputMode == OpenJocOutputMode.BINAURAL_HEADPHONES

  Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(
      modifier =
        Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .verticalScroll(scrollState)
          .padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
          text = "Audio y OpenJOC",
          style = MaterialTheme.typography.headlineSmall,
          color = StudioInk,
        )
        Text(
          text = "Configuración OpenJOC · Motor HRTF 48 kHz de bajo consumo",
          style = MaterialTheme.typography.bodySmall,
          color = StudioInkMuted,
        )
      }

      // 1. Output (matches LAV Audio Decoder -> OpenJOC -> Output)
      SectionHeader(icon = Icons.Rounded.SpeakerGroup, title = "Salida")
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OpenJocDropdownRow(
            label = "Salida OpenJOC",
            selectedText = currentOutputMode.displayName,
            options = OpenJocOutputMode.entries,
            optionLabel = { it.displayName },
            enabled = true,
            testTag = "openjoc_output_dropdown",
            onSelect = onSelectOutputMode,
          )
          Text(
            text =
              "Altavoces: elige la mezcla estéreo para tu sistema. Auriculares: elige Binaural para renderizado espacial HRTF.\n" +
                "Ambos modos entregan PCM de 2 canales con semántica de renderizado distinta.",
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkMuted,
          )
        }
      }

      // 2. Binaural (Headphones) (matches LAV Audio Decoder -> OpenJOC -> Binaural (Headphones))
      SectionHeader(icon = Icons.Rounded.Headphones, title = "Binaural (Auriculares)")
      Surface(
        modifier = Modifier.fillMaxWidth().alpha(if (isBinauralEnabled) 1f else 0.48f),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          OpenJocDropdownRow(
            label = "Diseño virtual",
            selectedText =
              if (state.config.speakerLayout == SpeakerLayoutPreset.ATMOS_7_1_4) "7.1.4 Atmos (Predeterminado)"
              else state.config.speakerLayout.displayName,
            options = SpeakerLayoutPreset.entries,
            optionLabel = {
              if (it == SpeakerLayoutPreset.ATMOS_7_1_4) "7.1.4 Atmos (Predeterminado)"
              else it.displayName
            },
            enabled = isBinauralEnabled,
            testTag = "virtual_layout_dropdown",
            onSelect = onSelectLayout,
          )

          OpenJocDropdownRow(
            label = "HRTF",
            selectedText = hrtfDropdownLabel(state.config.hrtfProfile),
            options = HrtfProfile.entries,
            optionLabel = ::hrtfDropdownLabel,
            enabled = isBinauralEnabled,
            testTag = "hrtf_profile_dropdown",
            onSelect = onSelectHrtf,
          )

          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = "Archivo SOFA",
              style = MaterialTheme.typography.bodySmall,
              color = StudioInkSecondary,
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Surface(
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(12.dp),
                color = StudioSurfaceHigh.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, StudioHairline),
              ) {
                Box(
                  modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                  contentAlignment = Alignment.CenterStart,
                ) {
                  Text(
                    text = state.customSofa?.fileName ?: "Ningún archivo .SOFA / CSV cargado",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.customSofa != null) AtmosCyan else StudioInkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              OutlinedButton(
                onClick = onImportSofa,
                enabled = isBinauralEnabled,
                border = BorderStroke(1.dp, if (isBinauralEnabled) AtmosCyan.copy(alpha = 0.65f) else StudioHairline),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AtmosCyan),
                modifier = Modifier.height(48.dp).testTag("import_sofa_button"),
              ) {
                Icon(imageVector = Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Examinar…")
              }
            }
          }
        }
      }

      // 3. Program Level (matches LAV Audio Decoder -> OpenJOC -> Program Level)
      SectionHeader(icon = Icons.Outlined.GraphicEq, title = "Nivel de programa")
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          OpenJocDropdownRow(
            label = "Dialnorm",
            selectedText = state.config.dialnormMode.displayName,
            options = DialnormMode.entries,
            optionLabel = { it.displayName },
            enabled = true,
            testTag = "dialnorm_mode_dropdown",
            onSelect = onSelectDialnormMode,
          )

          val activeDialnorm = state.activeTrack.analysisReport?.dialnormDb ?: -31
          if (state.activeTrack.analysisReport?.isEac3JocDetected == true || activeDialnorm in -30..-1) {
            val appliedAtten =
              if (state.config.dialnormMode == DialnormMode.CALIBRATED && activeDialnorm in -30..-1) {
                (-31 - activeDialnorm).coerceIn(-24, 0)
              } else {
                0
              }
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = AtmosCyanContainer.copy(alpha = 0.55f),
            ) {
              Text(
                text = "Dialnorm detectado: $activeDialnorm dB · Ajuste aplicado: ${if (appliedAtten == 0) "0 dB" else "$appliedAtten dB"}",
                style = MaterialTheme.typography.labelSmall,
                color = AtmosCyan,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              )
            }
          }

          Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = "Ganancia de salida",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkSecondary,
              )
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = "${"%+.1f".format(state.config.outputGainDb)} dB".replace("+0.0", "0.0"),
                  style = MaterialTheme.typography.labelMedium,
                  color = if (state.config.outputGainDb > 0f) ObjectAmber else AtmosCyan,
                )
                OutlinedButton(
                  onClick = onResetOutputGain,
                  enabled = state.config.outputGainDb != 0.0f,
                  border = BorderStroke(1.dp, StudioHairline),
                  modifier = Modifier.height(48.dp).testTag("reset_output_gain_button"),
                ) {
                  Icon(imageVector = Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(4.dp))
                  Text("Restablecer", style = MaterialTheme.typography.labelMedium)
                }
              }
            }
            Slider(
              value = state.config.outputGainDb.coerceIn(-12f, 12f),
              onValueChange = onOutputGainChange,
              valueRange = -12f..12f,
              steps = 47, // 0.5 dB steps
              colors =
                SliderDefaults.colors(
                  thumbColor = AtmosCyan,
                  activeTrackColor = AtmosCyan,
                  inactiveTrackColor = StudioSurfaceHigh,
                ),
              modifier = Modifier.fillMaxWidth().testTag("output_gain_slider"),
            )
          }

          Text(
            text =
              "Calibrado respeta el dialnorm incluido en el flujo E-AC-3.\n" +
                "Unity desactiva la ganancia dialnorm por compatibilidad y puede sonar más fuerte.\n" +
                "0.0 dB deja el nivel sin cambios. La ganancia positiva puede causar saturación (clipping).",
            style = MaterialTheme.typography.bodySmall,
            color = StudioInkMuted,
          )
        }
      }

      // Acoustic Tuning Parameters
      SectionHeader(icon = Icons.Outlined.Tune, title = "Acoustic Tuning")
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
              Text(
                text = "Dynamic JOC Objects & Height",
                style = MaterialTheme.typography.titleSmall,
                color = StudioInk,
              )
              Text(
                text =
                  if (state.config.enableJocObjects) "Extracts EMDF/OAMD objects & 7.1.4 height from 5.1 E-AC-3 core"
                  else "Plays decoded 5.1 core channels directly",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkMuted,
              )
            }
            Switch(
              checked = state.config.enableJocObjects,
              onCheckedChange = onToggleJocObjects,
              colors = SwitchDefaults.colors(checkedThumbColor = StudioSurface, checkedTrackColor = AtmosCyan),
              modifier = Modifier.testTag("joc_objects_switch"),
            )
          }
          LabeledSlider(
            label = "Room Early Reflections",
            valueText = "${(state.config.roomAmbience * 100).toInt()}%",
            value = state.config.roomAmbience,
            range = 0f..1f,
            accent = AtmosCyan,
            testTag = "room_ambience_slider",
            onChange = onRoomAmbienceChange,
          )
          LabeledSlider(
            label = "LFE Sub Level",
            valueText = "${"%+.1f".format(state.config.lfeLevelDb)} dB",
            value = state.config.lfeLevelDb,
            range = -12f..6f,
            accent = MeterGreen,
            testTag = "lfe_level_slider",
            onChange = onLfeChange,
          )
          LabeledSlider(
            label = "Object Size / Spread",
            valueText = "${"%.2f".format(state.config.objectSpreadScale)}×",
            value = state.config.objectSpreadScale,
            range = 0.5f..2.0f,
            accent = ObjectAmber,
            testTag = "object_spread_slider",
            onChange = onSpreadChange,
          )
          LabeledSlider(
            label = "Headphone Crossfeed",
            valueText = "${(state.config.crossfeedAmount * 100).toInt()}%",
            value = state.config.crossfeedAmount,
            range = 0f..1f,
            accent = HeightViolet,
            testTag = "crossfeed_slider",
            onChange = onCrossfeedChange,
          )
        }
      }

      // 3DoF Head Tracking
      SectionHeader(icon = Icons.Outlined.Explore, title = "3DoF Head Tracking")
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Gyroscope Rotation Tracking",
                style = MaterialTheme.typography.titleSmall,
                color = StudioInk,
              )
              Text(
                text =
                  if (state.isGyroscopeAvailable) "Rotate head to anchor soundstage"
                  else "No hardware gyroscope · Use manual angle below",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkMuted,
              )
            }
            Switch(
              checked = state.headTrackingEnabled,
              onCheckedChange = onToggleHeadTracking,
              colors = SwitchDefaults.colors(checkedThumbColor = StudioSurface, checkedTrackColor = AtmosCyan),
              modifier = Modifier.testTag("head_tracking_switch"),
            )
          }
          LabeledSlider(
            label = "Yaw Offset",
            valueText = "${"%+.0f".format(state.config.headPose.yawDeg)}°",
            value = state.config.headPose.yawDeg,
            range = -180f..180f,
            accent = AtmosCyan,
            testTag = "head_yaw_slider",
            onChange = { onManualHeadPose(it, state.config.headPose.pitchDeg, state.config.headPose.rollDeg) },
          )
          OutlinedButton(
            onClick = onRecenterHead,
            border = BorderStroke(1.dp, StudioHairline),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binaural_recenter_button"),
          ) {
            Icon(imageVector = Icons.Outlined.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Re-Center (0°, 0°, 0°)")
          }
        }
      }

      // Secondary / Optional Visualization & Diagnostics
      SectionHeader(icon = Icons.Outlined.Radar, title = "Secondary Tools & Diagnostics")
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioHairline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Spatial Scene Visualizer",
                style = MaterialTheme.typography.titleSmall,
                color = StudioInk,
              )
              Text(
                text = "Off by default to minimize CPU & battery usage",
                style = MaterialTheme.typography.bodySmall,
                color = StudioInkMuted,
              )
            }
            Switch(
              checked = state.showSpatialScene,
              onCheckedChange = onToggleSpatialScene,
              colors = SwitchDefaults.colors(checkedThumbColor = StudioSurface, checkedTrackColor = AtmosCyan),
              modifier = Modifier.testTag("settings_spatial_scene_switch"),
            )
          }

          Surface(
            onClick = { showAdvancedCurve = !showAdvancedCurve },
            shape = RoundedCornerShape(12.dp),
            color = StudioSurfaceHigh,
            modifier = Modifier.fillMaxWidth().testTag("toggle_hrtf_curve_button"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Inspect HRTF Response & ITD",
                style = MaterialTheme.typography.titleSmall,
                color = StudioInk,
              )
              Icon(
                imageVector = if (showAdvancedCurve) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = StudioInkSecondary,
              )
            }
          }

          AnimatedVisibility(visible = showAdvancedCurve) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              HrtfFrequencyResponseChart(
                frequenciesHz = state.hrtfProbe.frequenciesHz,
                magLeftDb = state.hrtfProbe.magLeftDb,
                magRightDb = state.hrtfProbe.magRightDb,
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = "ITD ${"%+.0f".format(state.hrtfProbe.itdMicros)} μs",
                  style = MaterialTheme.typography.labelSmall,
                  color = AtmosCyan,
                )
                Text(
                  text = "ILD ${"%+.1f".format(state.hrtfProbe.ildDb)} dB",
                  style = MaterialTheme.typography.labelSmall,
                  color = ObjectAmber,
                )
              }
              LabeledSlider(
                label = "Probe Azimuth",
                valueText = "${"%+.0f".format(state.hrtfProbe.azimuthDeg)}°",
                value = state.hrtfProbe.azimuthDeg,
                range = -180f..180f,
                accent = AtmosCyan,
                testTag = "hrtf_probe_az_slider",
                onChange = { onUpdateProbe(it, state.hrtfProbe.elevationDeg) },
              )
              LabeledSlider(
                label = "Probe Elevation",
                valueText = "${"%+.0f".format(state.hrtfProbe.elevationDeg)}°",
                value = state.hrtfProbe.elevationDeg,
                range = -30f..88f,
                accent = HeightViolet,
                testTag = "hrtf_probe_el_slider",
                onChange = { onUpdateProbe(state.hrtfProbe.azimuthDeg, it) },
              )
            }
          }

          OutlinedButton(
            onClick = onRunSelfTest,
            border = BorderStroke(1.dp, ObjectAmber.copy(alpha = 0.65f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = ObjectAmber),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("run_selftest_button"),
          ) {
            Icon(imageVector = Icons.Outlined.Biotech, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Run E-AC-3 JOC + EMDF Self-Test")
          }

          state.selfTestReport?.let { report ->
            Text(
              text = "${report.codecDetected}: ${report.syncFramesScanned} frames, ${report.emdfPacketsFound} EMDF (${report.jocPacketsFound} JOC, ${report.oamdPacketsFound} OAMD).",
              style = MaterialTheme.typography.bodySmall,
              color = MeterGreen,
            )
          }

          Text(
            text = "Backend: ${state.backendMode.displayName}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = StudioInkMuted,
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))
    }
  }
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.padding(top = 4.dp),
  ) {
    Icon(imageVector = icon, contentDescription = null, tint = AtmosCyan, modifier = Modifier.size(18.dp))
    Text(text = title, style = MaterialTheme.typography.titleMedium, color = StudioInk)
  }
}

private fun hrtfDropdownLabel(profile: HrtfProfile): String =
  when (profile) {
    HrtfProfile.SADIE_II_D1_KU100 -> "SADIE II — KU100 (Predeterminado)"
    HrtfProfile.SADIE_II_D2_KEMAR -> "SADIE II — KEMAR"
    HrtfProfile.CUSTOM_SOFA -> "SOFA personalizado"
  }

@Composable
private fun <T> OpenJocDropdownRow(
  label: String,
  selectedText: String,
  options: List<T>,
  optionLabel: (T) -> String,
  enabled: Boolean,
  testTag: String,
  onSelect: (T) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(text = label, style = MaterialTheme.typography.bodySmall, color = StudioInkSecondary)
    Box(modifier = Modifier.fillMaxWidth()) {
      Surface(
        onClick = { if (enabled) expanded = true },
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = StudioSurfaceHigh,
        border = BorderStroke(1.dp, if (expanded) AtmosCyan else StudioHairline),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag(testTag),
      ) {
        Row(
          modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = selectedText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) StudioInk else StudioInkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          Icon(
            imageVector = Icons.Rounded.ArrowDropDown,
            contentDescription = label,
            tint = if (enabled) AtmosCyan else StudioInkMuted,
          )
        }
      }
      DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        containerColor = StudioSurfaceHigh,
      ) {
        options.forEach { option ->
          DropdownMenuItem(
            text = {
              Text(
                text = optionLabel(option),
                style = MaterialTheme.typography.bodyMedium,
                color = StudioInk,
              )
            },
            onClick = {
              expanded = false
              onSelect(option)
            },
          )
        }
      }
    }
  }
}

@Composable
private fun LabeledSlider(
  label: String,
  valueText: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  accent: Color,
  testTag: String,
  onChange: (Float) -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(text = label, style = MaterialTheme.typography.bodySmall, color = StudioInkSecondary)
      Text(text = valueText, style = MaterialTheme.typography.labelSmall, color = accent)
    }
    Slider(
      value = value.coerceIn(range.start, range.endInclusive),
      onValueChange = onChange,
      valueRange = range,
      colors =
        SliderDefaults.colors(
          thumbColor = accent,
          activeTrackColor = accent,
          inactiveTrackColor = StudioSurfaceHigh,
        ),
      modifier = Modifier.fillMaxWidth().testTag(testTag),
    )
  }
}
