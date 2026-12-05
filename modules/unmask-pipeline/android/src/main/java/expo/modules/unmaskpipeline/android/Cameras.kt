package expo.modules.unmaskpipeline.android

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import expo.modules.unmaskpipeline.core.pipeline.CameraDescription

/**
 * The cameras this app can open (Camera2 public ids). Vendors may hide some lenses: the A50's
 * ultra-wide and depth cameras are not in the list (2026-12-04 probe).
 */
fun listCameras(context: Context): List<CameraDescription> {
  val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
  return manager.cameraIdList.mapNotNull { id ->
    runCatching {
      val c = manager.getCameraCharacteristics(id)
      CameraDescription(
        id = id,
        facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
          CameraCharacteristics.LENS_FACING_BACK -> "back"
          CameraCharacteristics.LENS_FACING_FRONT -> "front"
          else -> "external"
        },
        focalMm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()?.toDouble(),
        // Fixed-focus lenses report a minimum focus distance of 0.
        autofocus = (c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f,
      )
    }.getOrNull()
  }
}

/** The camera a null `cameraId` setting means: the first back camera, else the first one. */
fun defaultCameraId(cameras: List<CameraDescription>): String =
  (cameras.firstOrNull { it.facing == "back" } ?: cameras.first()).id
