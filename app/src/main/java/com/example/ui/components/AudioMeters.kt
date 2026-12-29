package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.MeterGreen
import com.example.ui.theme.MeterRed
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioSurfaceHighest
import kotlin.math.log10

/** Dual horizontal L/R binaural RMS + peak output meters with phase correlation bar. */
@Composable
fun BinauralOutputMeters(
  leftRmsDb: Float,
  rightRmsDb: Float,
  leftPeak: Float,
  rightPeak: Float,
  phaseCorrelation: Float,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    MeterRow(label = "L", db = leftRmsDb, peak = leftPeak)
    MeterRow(label = "R", db = rightRmsDb, peak = rightPeak)
    Spacer(modifier = Modifier.height(2.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "PHASE",
        style = MaterialTheme.typography.labelSmall,
        color = StudioInkMuted,
      )
      Spacer(modifier = Modifier.width(8.dp))
      Canvas(modifier = Modifier.weight(1f).height(8.dp)) {
        val mid = size.width * 0.5f
        drawRoundRect(
          color = StudioSurfaceHighest,
          cornerRadius = CornerRadius(4f, 4f),
        )
        drawLine(
          color = StudioHairline,
          start = Offset(mid, 0f),
          end = Offset(mid, size.height),
          strokeWidth = 2f,
        )
        val clamped = phaseCorrelation.coerceIn(-1f, 1f)
        val markerX = mid + clamped * (size.width * 0.46f)
        val dotColor = if (clamped >= 0f) AtmosCyan else MeterRed
        drawLine(
          color = dotColor.copy(alpha = 0.7f),
          start = Offset(mid, size.height * 0.5f),
          end = Offset(markerX, size.height * 0.5f),
          strokeWidth = 5f,
          cap = StrokeCap.Round,
        )
        drawCircle(color = dotColor, radius = 4.5f, center = Offset(markerX, size.height * 0.5f))
      }
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = "%+.2f".format(phaseCorrelation),
        style = MaterialTheme.typography.labelSmall,
        color = if (phaseCorrelation >= 0f) AtmosCyan else MeterRed,
      )
    }
  }
}

@Composable
private fun MeterRow(label: String, db: Float, peak: Float) {
  val normRms = ((db + 54f) / 54f).coerceIn(0f, 1f)
  val normPeak = peak.coerceIn(0f, 1f)
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = StudioInkMuted,
      modifier = Modifier.width(18.dp),
    )
    Canvas(modifier = Modifier.weight(1f).height(10.dp)) {
      drawRoundRect(
        color = StudioSurfaceHighest,
        cornerRadius = CornerRadius(6f, 6f),
      )
      if (normRms > 0.01f) {
        drawRoundRect(
          brush =
            Brush.horizontalGradient(
              colors = listOf(MeterGreen, AtmosCyan, ObjectAmber, MeterRed),
              startX = 0f,
              endX = size.width,
            ),
          size = Size(size.width * normRms, size.height),
          cornerRadius = CornerRadius(6f, 6f),
        )
      }
      if (normPeak > 0.02f) {
        val px = (size.width * normPeak).coerceIn(2f, size.width - 2f)
        drawLine(
          color = Color.White,
          start = Offset(px, 0f),
          end = Offset(px, size.height),
          strokeWidth = 2.5f,
        )
      }
    }
    Spacer(modifier = Modifier.width(8.dp))
    Text(
      text = if (db <= -59f) "-∞" else "%+.0f dB".format(db),
      style = MaterialTheme.typography.labelSmall,
      color = StudioInkMuted,
      modifier = Modifier.width(42.dp),
    )
  }
}

/**
 * Dual-ear HRTF magnitude frequency response plot (180 Hz – 17.5 kHz, -24 to +10 dB).
 * Cyan = Left ear, Amber = Right ear. Visually reveals head-shadow ILD & pinna elevation notch!
 */
@Composable
fun HrtfFrequencyResponseChart(
  frequenciesHz: FloatArray,
  magLeftDb: FloatArray,
  magRightDb: FloatArray,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier.fillMaxWidth().height(150.dp)) {
    val padL = 8f
    val padR = 8f
    val padT = 12f
    val padB = 18f
    val plotW = size.width - padL - padR
    val plotH = size.height - padT - padB

    val minDb = -24f
    val maxDb = 10f
    fun yForDb(db: Float): Float {
      val norm = (db.coerceIn(minDb, maxDb) - minDb) / (maxDb - minDb)
      return padT + plotH * (1f - norm)
    }

    val minLog = log10(180f)
    val maxLog = log10(17500f)
    fun xForFreq(freq: Float): Float {
      val norm = ((log10(freq.coerceIn(180f, 17500f)) - minLog) / (maxLog - minLog)).coerceIn(0f, 1f)
      return padL + plotW * norm
    }

    // Grid lines at -18, -12, -6, 0, +6 dB
    listOf(-18f, -12f, -6f, 0f, 6f).forEach { db ->
      val y = yForDb(db)
      drawLine(
        color = if (db == 0f) StudioHairline else StudioHairline.copy(alpha = 0.45f),
        start = Offset(padL, y),
        end = Offset(size.width - padR, y),
        strokeWidth = if (db == 0f) 1.8f else 1f,
      )
    }

    // Vertical octave grid lines
    listOf(250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f).forEach { f ->
      val x = xForFreq(f)
      drawLine(
        color = StudioHairline.copy(alpha = 0.35f),
        start = Offset(x, padT),
        end = Offset(x, padT + plotH),
        strokeWidth = 1f,
      )
    }

    if (frequenciesHz.isNotEmpty() && magLeftDb.size == frequenciesHz.size && magRightDb.size == frequenciesHz.size) {
      val pathL = Path()
      val pathR = Path()
      for (i in frequenciesHz.indices) {
        val x = xForFreq(frequenciesHz[i])
        val yl = yForDb(magLeftDb[i])
        val yr = yForDb(magRightDb[i])
        if (i == 0) {
          pathL.moveTo(x, yl)
          pathR.moveTo(x, yr)
        } else {
          pathL.lineTo(x, yl)
          pathR.lineTo(x, yr)
        }
      }
      drawPath(path = pathL, color = AtmosCyan, style = Stroke(width = 4f, cap = StrokeCap.Round))
      drawPath(path = pathR, color = ObjectAmber, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
  }
}

/** Compact real-time dual L/R oscilloscope waveform strip. */
@Composable
fun BinauralWaveformStrip(
  waveL: FloatArray,
  waveR: FloatArray,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier.fillMaxWidth().height(36.dp)) {
    val mid = size.height * 0.5f
    drawLine(
      color = StudioHairline.copy(alpha = 0.5f),
      start = Offset(0f, mid),
      end = Offset(size.width, mid),
      strokeWidth = 1f,
    )
    if (waveL.size >= 2) {
      val pathL = Path()
      val pathR = Path()
      val dx = size.width / (waveL.size - 1).coerceAtLeast(1)
      for (i in waveL.indices) {
        val x = i * dx
        val yl = mid - waveL[i].coerceIn(-1f, 1f) * (size.height * 0.46f)
        val yr = mid - waveR[i].coerceIn(-1f, 1f) * (size.height * 0.46f)
        if (i == 0) {
          pathL.moveTo(x, yl)
          pathR.moveTo(x, yr)
        } else {
          pathL.lineTo(x, yl)
          pathR.lineTo(x, yr)
        }
      }
      drawPath(path = pathR, color = ObjectAmber.copy(alpha = 0.65f), style = Stroke(width = 2.2f, cap = StrokeCap.Round))
      drawPath(path = pathL, color = AtmosCyan, style = Stroke(width = 2.6f, cap = StrokeCap.Round))
    }
  }
}
