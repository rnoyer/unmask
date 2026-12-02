package expo.modules.unmaskpipeline

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import expo.modules.interfaces.permissions.Permissions
import expo.modules.kotlin.Promise
import expo.modules.kotlin.exception.CodedException
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.unmaskpipeline.android.readDeviceInfo
import expo.modules.unmaskpipeline.android.spike.CameraSpike

class UnmaskPipelineModule : Module() {
  private val capturePermissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

  override fun definition() = ModuleDefinition {
    Name("UnmaskPipeline")

    Function("getDeviceInfo") {
      readDeviceInfo(appContext.reactContext ?: throw Exceptions.ReactContextLost())
    }

    AsyncFunction("requestCapturePermissionsAsync") { promise: Promise ->
      Permissions.askForPermissionsWithPermissionsManager(appContext.permissions, promise, *capturePermissions)
    }

    AsyncFunction("runCameraSpike") Coroutine { durationS: Int ->
      val context = appContext.reactContext ?: throw Exceptions.ReactContextLost()
      val missing = capturePermissions.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
      }
      if (missing.isNotEmpty()) throw CodedException("ERR_PERMISSIONS", "Missing permissions: $missing", null)
      val owner = appContext.currentActivity as? LifecycleOwner
        ?: throw CodedException("ERR_NO_ACTIVITY", "No current activity to bind the camera to", null)
      CameraSpike(context, owner).run(durationS).toMap()
    }
  }
}
