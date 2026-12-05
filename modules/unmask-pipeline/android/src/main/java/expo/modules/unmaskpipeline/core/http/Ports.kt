package expo.modules.unmaskpipeline.core.http

import expo.modules.unmaskpipeline.core.clips.ClipInfo
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.flow.SharedFlow

/** What the LAN server needs from the pipeline (spec §6.3, §6.3.1). Implemented in Task 11. */
interface StatusProvider {
  /** §6.3.1 status object. */
  fun statusJson(): String

  /** §6.3.1 `GET /api/cameras` body. */
  fun camerasJson(): String
}

interface SettingsGateway {
  fun currentJson(): String

  /** Forwards a partial patch to JS for validation; the 2 s timeout lives in the implementation. */
  suspend fun requestPatch(patchJson: String): PatchResult
}

sealed interface PatchResult {
  data class Ok(val settingsJson: String) : PatchResult

  data class Invalid(val errors: List<String>) : PatchResult

  object Timeout : PatchResult
}

interface ClipStore {
  /** Newest first. */
  fun list(): List<ClipInfo>

  fun file(id: String): File?

  fun thumbnail(id: String): File?

  fun delete(id: String): Boolean
}

interface PreviewSource {
  /** JPEG frames; producers should only encode while `subscriptionCount > 0`. */
  val frames: SharedFlow<ByteArray>
}

interface LiveFeed {
  /** §6.3.1 WebSocket text frames. */
  val messages: SharedFlow<String>
}

interface DashboardAssets {
  /** [path] is relative to "dashboard/"; null if missing. */
  fun open(path: String): InputStream?
}
