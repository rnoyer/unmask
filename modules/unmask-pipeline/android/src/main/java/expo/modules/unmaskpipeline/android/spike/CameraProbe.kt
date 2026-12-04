package expo.modules.unmaskpipeline.android.spike

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Spike: which camera ids can this app read and open? The A50 lists 3 public ids (0, 1, 2) but
 * its HAL also has 20, 23, 50, 52 (ultra-wide/depth are among them). Stop the pipeline first.
 */
@SuppressLint("MissingPermission")
fun probeCameras(context: Context, extraIds: List<String>): List<Map<String, Any?>> {
  val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
  val publicIds = manager.cameraIdList.toList()
  val thread = HandlerThread("CameraProbe").apply { start() }
  val handler = Handler(thread.looper)
  try {
    return (publicIds + extraIds).distinct().map { id ->
      val row = linkedMapOf<String, Any?>("id" to id, "public" to (id in publicIds))
      try {
        val c = manager.getCameraCharacteristics(id)
        row["facing"] = when (c.get(CameraCharacteristics.LENS_FACING)) {
          CameraCharacteristics.LENS_FACING_BACK -> "back"
          CameraCharacteristics.LENS_FACING_FRONT -> "front"
          else -> "external"
        }
        row["focalMm"] = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()?.toDouble()
        row["minFocusDiopters"] = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)?.toDouble()
      } catch (e: Exception) {
        row["characteristics"] = "${e.javaClass.simpleName}: ${e.message}"
      }
      val latch = CountDownLatch(1)
      var result = "timeout"
      try {
        manager.openCamera(id, object : CameraDevice.StateCallback() {
          override fun onOpened(camera: CameraDevice) { result = "opened"; camera.close(); latch.countDown() }
          override fun onDisconnected(camera: CameraDevice) { result = "disconnected"; camera.close(); latch.countDown() }
          override fun onError(camera: CameraDevice, error: Int) { result = "error $error"; camera.close(); latch.countDown() }
        }, handler)
        latch.await(5, TimeUnit.SECONDS)
      } catch (e: Exception) {
        result = "${e.javaClass.simpleName}: ${e.message}"
      }
      row["open"] = result
      row
    }
  } finally {
    thread.quitSafely()
  }
}
