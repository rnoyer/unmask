package expo.modules.unmaskpipeline.android

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import expo.modules.unmaskpipeline.core.hardwareLevelName

/** Model, API level and the back camera's Camera2 hardware level. */
fun readDeviceInfo(context: Context): Map<String, Any> {
  val cameras = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
  val backLevel = cameras.cameraIdList
    .map { cameras.getCameraCharacteristics(it) }
    .firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
    ?.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
  return mapOf(
    "model" to Build.MODEL,
    "sdkInt" to Build.VERSION.SDK_INT,
    "cameraHardwareLevel" to hardwareLevelName(backLevel),
  )
}
