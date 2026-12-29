package com.example.binaural

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import com.example.openjoc.HeadPose
import com.example.openjoc.HeadPoseSource
import kotlin.math.abs

/**
 * 3DoF Head-Tracking sensor bridge matching OpenJOC's device-independent head orientation API.
 * Uses Android `TYPE_GAME_ROTATION_VECTOR` (falling back to `TYPE_ROTATION_VECTOR`) with
 * DisplayManager-based axis remapping so portrait/landscape rotation stays accurate.
 */
class HeadTrackerSensorManager(
  private val context: Context,
  private val onPoseChanged: (HeadPose) -> Unit,
) : SensorEventListener {

  private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
  private val displayManager = context.getSystemService(DisplayManager::class.java)
  private val rotationSensor: Sensor? =
    sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
      ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

  val isHardwareAvailable: Boolean
    get() = rotationSensor != null

  private val rotationMatrix = FloatArray(9)
  private val remappedMatrix = FloatArray(9)
  private val orientationAngles = FloatArray(3)

  private var isTracking = false
  private var zeroYaw = 0f
  private var zeroPitch = 0f
  private var zeroRoll = 0f
  private var rawYaw = 0f
  private var rawPitch = 0f
  private var rawRoll = 0f
  private var needsRecenter = false

  fun start() {
    if (isTracking || rotationSensor == null) return
    needsRecenter = true
    isTracking = sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
  }

  fun stop() {
    if (!isTracking) return
    sensorManager.unregisterListener(this)
    isTracking = false
  }

  fun recenter() {
    zeroYaw = rawYaw
    zeroPitch = rawPitch
    zeroRoll = rawRoll
    onPoseChanged(HeadPose(0f, 0f, 0f, HeadPoseSource.GYROSCOPE))
  }

  override fun onSensorChanged(event: SensorEvent) {
    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
    val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    when (rotation) {
      Surface.ROTATION_90 ->
        SensorManager.remapCoordinateSystem(rotationMatrix, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remappedMatrix)
      Surface.ROTATION_180 ->
        SensorManager.remapCoordinateSystem(rotationMatrix, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, remappedMatrix)
      Surface.ROTATION_270 ->
        SensorManager.remapCoordinateSystem(rotationMatrix, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remappedMatrix)
      else -> System.arraycopy(rotationMatrix, 0, remappedMatrix, 0, 9)
    }

    SensorManager.getOrientation(remappedMatrix, orientationAngles)
    rawYaw = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
    rawPitch = Math.toDegrees(orientationAngles[1].toDouble()).toFloat()
    rawRoll = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()

    if (needsRecenter) {
      zeroYaw = rawYaw
      zeroPitch = rawPitch
      zeroRoll = rawRoll
      needsRecenter = false
    }

    val relYaw = wrapAngle(-(rawYaw - zeroYaw)).coerceIn(-180f, 180f)
    val relPitch = (rawPitch - zeroPitch).coerceIn(-65f, 65f)
    val relRoll = (rawRoll - zeroRoll).coerceIn(-45f, 45f)

    if (abs(relYaw) < 180f) {
      onPoseChanged(HeadPose(relYaw, relPitch, relRoll, HeadPoseSource.GYROSCOPE))
    }
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

  private fun wrapAngle(a: Float): Float {
    var d = a % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return d
  }
}
