package expo.modules.unmaskpipeline.android

import android.content.res.AssetManager
import expo.modules.unmaskpipeline.core.http.DashboardAssets
import java.io.IOException
import java.io.InputStream

/** The dashboard's static web export, packaged under the module's `assets/dashboard/` (Task 13). */
class AssetDashboard(private val assets: AssetManager) : DashboardAssets {
  override fun open(path: String): InputStream? =
    try {
      assets.open("dashboard/$path")
    } catch (e: IOException) {
      null // missing file, or a directory
    }
}
