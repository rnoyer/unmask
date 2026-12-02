package expo.modules.unmaskpipeline

import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.unmaskpipeline.android.readDeviceInfo

class UnmaskPipelineModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("UnmaskPipeline")

    Function("getDeviceInfo") {
      readDeviceInfo(appContext.reactContext ?: throw Exceptions.ReactContextLost())
    }
  }
}
