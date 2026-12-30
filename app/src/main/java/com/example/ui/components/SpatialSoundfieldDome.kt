package com.example.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.openjoc.AudioObjectMeta
import com.example.openjoc.HeadPose
import com.example.openjoc.SpeakerLayoutPreset
import com.example.ui.DomeCameraMode
import com.example.ui.theme.AtmosCyan
import com.example.ui.theme.HeightViolet
import com.example.ui.theme.ObjectAmber
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioInkSecondary
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive 3D spatial hemisphere radar displaying virtual speaker bed nodes,
 * live moving dynamic JOC audio objects with altitude stems & motion trails,
 * and the listener's 3DoF head orientation.
 *
 * Drag horizontally/vertically across the dome to steer listener Yaw & Pitch directly.
 */
@Composable
fun SpatialSoundfieldDome(
  layout: SpeakerLayoutPreset,
  objects: List<AudioObjectMeta>,
  headPose: HeadPose,
  cameraMode: DomeCameraMode,
  isBypassed: Boolean,
  onManualRotate: (yawDelta: Float, pitchDelta: Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val labelPaint = remember {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.argb(200, 195, 212, 232)
      textSize = 22f
      textAlign = Paint.Align.CENTER
    }
  }
  val objectLabelPaint = remember {
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = android.graphics.Color.argb(255, 255, 240, 200)
      textSize = 20f
      isFakeBoldText = true
      textAlign = Paint.Align.CENTER
    }
  }

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(286.dp)
        .testTag("spatial_dome_canvas")
        .pointerInput(Unit) {
          detectDragGestures { change, dragAmount ->
            change.consume()
            onManualRotate(dragAmount.x * 0.45f, -dragAmount.y * 0.3f)
          }
        }
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      val cx = size.width * 0.5f
      val cy =
        when (cameraMode) {
          DomeCameraMode.ELEVATION -> size.height * 0.72f
          DomeCameraMode.PERSPECTIVE -> size.height * 0.57f
          DomeCameraMode.TOP_DOWN -> size.height * 0.50f
        }
      val radius = (minOf(size.width, size.height) * 0.42f).coerceAtLeast(80f)

      // Atmospheric radial backdrop glow
      val glowColor = if (isBypassed) Color(0x286B7B94) else Color(0x3638E1FF)
      drawCircle(
        brush =
          Brush.radialGradient(
            colors = listOf(glowColor, Color(0x0D9382FF), Color.Transparent),
            center = Offset(cx, cy * 0.92f),
            radius = radius * 1.48f,
          ),
        radius = radius * 1.48f,
        center = Offset(cx, cy * 0.92f),
      )

      val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f)

      when (cameraMode) {
        DomeCameraMode.TOP_DOWN -> {
          drawTopDownGrid(cx, cy, radius, dash, labelPaint)
        }
        DomeCameraMode.PERSPECTIVE -> {
          drawPerspectiveDomeGrid(cx, cy, radius, dash, labelPaint)
        }
        DomeCameraMode.ELEVATION -> {
          drawElevationArcGrid(cx, cy, radius, dash, labelPaint)
        }
      }

      // Draw listener head & orientation arrow
      drawListenerHead(cx, cy, headPose, cameraMode, isBypassed)

      // Draw virtual bed speakers from selected layout
      layout.speakers.forEach { sp ->
        val bedEnergy =
          objects.firstOrNull { it.isBedChannel && it.label == sp.label }?.activeRms ?: 0f
        val pos = projectPoint(sp.azimuthDeg, sp.elevationDeg, 1.0f, cx, cy, radius, cameraMode)
        val basePos = projectPoint(sp.azimuthDeg, 0f, 1.0f, cx, cy, radius, cameraMode)

        if (sp.isHeight && cameraMode != DomeCameraMode.TOP_DOWN) {
          drawLine(
            color = HeightViolet.copy(alpha = 0.28f),
            start = basePos,
            end = pos,
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f),
          )
        }

        val nodeColor =
          when {
            isBypassed -> StudioInkSecondary.copy(alpha = 0.55f)
            sp.isLfe -> Color(0xFF56D4A7)
            sp.isHeight -> HeightViolet
            else -> AtmosCyan
          }
        val glowRadius = (10f + bedEnergy * 24f)
        drawCircle(color = nodeColor.copy(alpha = 0.16f + bedEnergy * 0.26f), radius = glowRadius, center = pos)
        drawCircle(color = nodeColor, radius = if (sp.isLfe) 5.5f else 6.5f, center = pos)
        drawIntoCanvas { canvas ->
          canvas.nativeCanvas.drawText(sp.label, pos.x, pos.y - 12f, labelPaint)
        }
      }

      // Draw ALL dynamic JOC audio objects sorted by RMS so loudest objects appear on top
      val dynamicObjs = objects.filter { !it.isBedChannel }.sortedBy { it.activeRms }
      val useCompactLabels = dynamicObjs.size > 6
      val earLevelPalette =
        listOf(
          Color(0xFF4DD0E1), // Electric cyan-teal
          Color(0xFFFF8A65), // Warm coral
          Color(0xFF7CE8A6), // Mint green
          Color(0xFFB39DDB), // Soft iris
        )

      dynamicObjs.forEach { obj ->
        val orbColor =
          when {
            isBypassed -> Color(0xFF9AA8BC)
            obj.elevationDeg > 20f -> ObjectAmber
            obj.elevationDeg > 6f -> Color(0xFFFF8A65)
            else -> earLevelPalette[(obj.id and 0x7FFFFFFF) % earLevelPalette.size]
          }

        // Draw motion trail in top-down/perspective modes
        if (obj.trail.size >= 2 && cameraMode != DomeCameraMode.ELEVATION) {
          val path = Path()
          obj.trail.forEachIndexed { i, (tx, ty) ->
            val dx = (0.5f - tx) * 2f
            val dy = (0.5f - ty) * 2f
            val tAz = Math.toDegrees(kotlin.math.atan2(dx.toDouble(), dy.toDouble())).toFloat()
            val pt = projectPoint(tAz, obj.elevationDeg * 0.85f, 0.90f, cx, cy, radius, cameraMode)
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
          }
          drawPath(
            path = path,
            color = orbColor.copy(alpha = 0.42f),
            style = Stroke(width = 2.6f, cap = StrokeCap.Round),
          )
        }

        val pos = projectPoint(obj.azimuthDeg, obj.elevationDeg, 0.90f, cx, cy, radius, cameraMode)
        val ground = projectPoint(obj.azimuthDeg, 0f, 0.90f, cx, cy, radius, cameraMode)

        // Vertical stem linking elevated objects to ear plane
        if (cameraMode != DomeCameraMode.TOP_DOWN && obj.elevationDeg > 10f) {
          drawLine(
            color = orbColor.copy(alpha = 0.40f),
            start = ground,
            end = pos,
            strokeWidth = 1.8f,
          )
          drawCircle(color = orbColor.copy(alpha = 0.30f), radius = 3f, center = ground)
        }

        val energyBoost = (obj.activeRms * 22f).coerceIn(0f, 20f)
        drawCircle(
          brush =
            Brush.radialGradient(
              colors = listOf(orbColor.copy(alpha = 0.58f), orbColor.copy(alpha = 0.0f)),
              center = pos,
              radius = 15f + energyBoost,
            ),
          radius = 15f + energyBoost,
          center = pos,
        )
        val coreRadius = (if (useCompactLabels) 7f else 8.5f) + (obj.activeRms * 4f).coerceIn(0f, 4.5f)
        drawCircle(color = orbColor, radius = coreRadius, center = pos)
        drawCircle(color = Color.White.copy(alpha = 0.92f), radius = 2.6f, center = pos)

        val shortLabel =
          if (useCompactLabels) {
            if (obj.label.startsWith("O") && obj.label.length <= 4) obj.label else obj.label.take(4)
          } else {
            obj.label.take(10)
          }
        val textWidth = objectLabelPaint.measureText(shortLabel)
        val pillW = textWidth + 12f
        val pillH = 24f
        val labelTopY = pos.y + coreRadius + 4f
        drawRoundRect(
          color = Color(0xCC0D1420),
          topLeft = Offset(pos.x - pillW * 0.5f, labelTopY),
          size = Size(pillW, pillH),
          cornerRadius = CornerRadius(6f, 6f),
        )
        drawRoundRect(
          color = orbColor.copy(alpha = 0.55f),
          topLeft = Offset(pos.x - pillW * 0.5f, labelTopY),
          size = Size(pillW, pillH),
          cornerRadius = CornerRadius(6f, 6f),
          style = Stroke(width = 1f),
        )
        objectLabelPaint.color =
          android.graphics.Color.argb(
            245,
            (orbColor.red * 255).toInt().coerceIn(170, 255),
            (orbColor.green * 255).toInt().coerceIn(170, 255),
            (orbColor.blue * 255).toInt().coerceIn(170, 255),
          )
        drawIntoCanvas { canvas ->
          canvas.nativeCanvas.drawText(shortLabel, pos.x, labelTopY + 18f, objectLabelPaint)
        }
      }
    }
  }
}

private fun DrawScope.drawTopDownGrid(
  cx: Float,
  cy: Float,
  radius: Float,
  dash: PathEffect,
  labelPaint: Paint,
) {
  drawCircle(color = StudioHairline, radius = radius, center = Offset(cx, cy), style = Stroke(width = 2f))
  drawCircle(color = StudioHairline.copy(alpha = 0.65f), radius = radius * 0.66f, center = Offset(cx, cy), style = Stroke(width = 1.4f, pathEffect = dash))
  drawCircle(color = StudioHairline.copy(alpha = 0.45f), radius = radius * 0.33f, center = Offset(cx, cy), style = Stroke(width = 1.2f, pathEffect = dash))
  drawLine(color = StudioHairline.copy(alpha = 0.55f), start = Offset(cx - radius, cy), end = Offset(cx + radius, cy), strokeWidth = 1.2f)
  drawLine(color = StudioHairline.copy(alpha = 0.55f), start = Offset(cx, cy - radius), end = Offset(cx, cy + radius), strokeWidth = 1.2f)
  drawIntoCanvas {
    it.nativeCanvas.drawText("FRONT 0°", cx, cy - radius - 14f, labelPaint)
    it.nativeCanvas.drawText("REAR 180°", cx, cy + radius + 28f, labelPaint)
  }
}

private fun DrawScope.drawPerspectiveDomeGrid(
  cx: Float,
  cy: Float,
  radius: Float,
  dash: PathEffect,
  labelPaint: Paint,
) {
  val squashY = 0.50f
  // Floor / ear equator ellipse
  drawOval(
    color = StudioHairline,
    topLeft = Offset(cx - radius, cy - radius * squashY),
    size = Size(radius * 2f, radius * 2f * squashY),
    style = Stroke(width = 2f),
  )
  // Inner room ring
  val rIn = radius * 0.58f
  drawOval(
    color = StudioHairline.copy(alpha = 0.55f),
    topLeft = Offset(cx - rIn, cy - rIn * squashY),
    size = Size(rIn * 2f, rIn * 2f * squashY),
    style = Stroke(width = 1.2f, pathEffect = dash),
  )
  // +45° height ring
  val hR = radius * 0.72f
  val hY = cy - radius * 0.50f
  drawOval(
    color = HeightViolet.copy(alpha = 0.38f),
    topLeft = Offset(cx - hR, hY - hR * squashY * 0.85f),
    size = Size(hR * 2f, hR * 2f * squashY * 0.85f),
    style = Stroke(width = 1.5f, pathEffect = dash),
  )
  // Outer dome arch silhouette
  drawArc(
    color = AtmosCyan.copy(alpha = 0.25f),
    startAngle = 180f,
    sweepAngle = 180f,
    useCenter = false,
    topLeft = Offset(cx - radius, cy - radius * 0.94f),
    size = Size(radius * 2f, radius * 1.88f),
    style = Stroke(width = 2f),
  )
  // Meridian arcs
  drawLine(
    color = StudioHairline.copy(alpha = 0.5f),
    start = Offset(cx - radius, cy),
    end = Offset(cx + radius, cy),
    strokeWidth = 1.2f,
  )
  drawLine(
    color = StudioHairline.copy(alpha = 0.5f),
    start = Offset(cx, cy - radius * squashY),
    end = Offset(cx, cy + radius * squashY),
    strokeWidth = 1.2f,
  )
  drawIntoCanvas {
    it.nativeCanvas.drawText("ZENITH +90°", cx, cy - radius * 0.98f, labelPaint)
  }
}

private fun DrawScope.drawElevationArcGrid(
  cx: Float,
  cy: Float,
  radius: Float,
  dash: PathEffect,
  labelPaint: Paint,
) {
  drawArc(
    color = StudioHairline,
    startAngle = 180f,
    sweepAngle = 180f,
    useCenter = false,
    topLeft = Offset(cx - radius, cy - radius),
    size = Size(radius * 2f, radius * 2f),
    style = Stroke(width = 2f),
  )
  drawArc(
    color = HeightViolet.copy(alpha = 0.45f),
    startAngle = 180f,
    sweepAngle = 180f,
    useCenter = false,
    topLeft = Offset(cx - radius * 0.55f, cy - radius * 0.55f),
    size = Size(radius * 1.1f, radius * 1.1f),
    style = Stroke(width = 1.4f, pathEffect = dash),
  )
  drawLine(
    color = StudioHairline,
    start = Offset(cx - radius, cy),
    end = Offset(cx + radius, cy),
    strokeWidth = 2f,
  )
  drawLine(
    color = StudioHairline.copy(alpha = 0.5f),
    start = Offset(cx, cy),
    end = Offset(cx, cy - radius),
    strokeWidth = 1.2f,
    pathEffect = dash,
  )
  drawIntoCanvas {
    it.nativeCanvas.drawText("L +90°", cx - radius + 24f, cy + 28f, labelPaint)
    it.nativeCanvas.drawText("R -90°", cx + radius - 24f, cy + 28f, labelPaint)
    it.nativeCanvas.drawText("+90° TOP", cx, cy - radius - 14f, labelPaint)
  }
}

private fun DrawScope.drawListenerHead(
  cx: Float,
  cy: Float,
  pose: HeadPose,
  cameraMode: DomeCameraMode,
  isBypassed: Boolean,
) {
  val yawRad = Math.toRadians((-pose.yawDeg).toDouble())
  val headColor = if (isBypassed) Color(0xFF6B7B94) else AtmosCyan
  val headRadius = 19f
  // Subtle ear cups
  val perpX = cos(yawRad).toFloat()
  val perpY = (sin(yawRad) * if (cameraMode == DomeCameraMode.PERSPECTIVE) 0.52f else 1f).toFloat()
  drawCircle(color = headColor.copy(alpha = 0.8f), radius = 5f, center = Offset(cx - perpX * 22f, cy - perpY * 22f))
  drawCircle(color = headColor.copy(alpha = 0.8f), radius = 5f, center = Offset(cx + perpX * 22f, cy + perpY * 22f))

  // Head silhouette
  drawCircle(color = Color(0xFF141D2B), radius = headRadius, center = Offset(cx, cy))
  drawCircle(color = headColor, radius = headRadius, center = Offset(cx, cy), style = Stroke(width = 2.6f))

  // Nose / facing vector
  val fx = sin(yawRad).toFloat()
  val fy = (-cos(yawRad) * if (cameraMode == DomeCameraMode.PERSPECTIVE) 0.52f else 1f).toFloat()
  if (cameraMode != DomeCameraMode.ELEVATION) {
    drawLine(
      color = headColor,
      start = Offset(cx + fx * 10f, cy + fy * 10f),
      end = Offset(cx + fx * 36f, cy + fy * 36f),
      strokeWidth = 3f,
      cap = StrokeCap.Round,
    )
  }
}

private fun projectPoint(
  azimuthDeg: Float,
  elevationDeg: Float,
  distScale: Float,
  cx: Float,
  cy: Float,
  radius: Float,
  mode: DomeCameraMode,
): Offset {
  // Audio convention: 0° front (up on screen), +90° left (left on screen), -90° right (right on screen)
  val azRad = Math.toRadians(azimuthDeg.toDouble())
  val elRad = Math.toRadians(elevationDeg.coerceIn(-45f, 89f).toDouble())
  val r = radius * distScale
  val horiz = cos(elRad).toFloat()
  val x3d = (-sin(azRad) * horiz).toFloat() // screen right = -sin(az)
  val y3d = (-cos(azRad) * horiz).toFloat() // screen down = -cos(az) (front is up)
  val z3d = sin(elRad).toFloat() // up

  return when (mode) {
    DomeCameraMode.TOP_DOWN -> Offset(cx + x3d * r, cy + y3d * r)
    DomeCameraMode.PERSPECTIVE -> Offset(cx + x3d * r, cy + y3d * r * 0.50f - z3d * r * 0.80f)
    DomeCameraMode.ELEVATION -> Offset(cx + x3d * r, cy - z3d * r * 0.94f)
  }
}
