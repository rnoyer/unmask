package expo.modules.unmaskpipeline.core.pipeline

import expo.modules.unmaskpipeline.core.http.PatchResult
import expo.modules.unmaskpipeline.core.http.SettingsGateway
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Spec §6.1 settings flow: `PUT /api/settings` → [emit] (the module sends `onSettingsRequest`)
 * → JS validates with the shared Zod schema → `resolveSettingsRequest` → [resolve]. No answer
 * within [timeoutMs] → [PatchResult.Timeout] (503). Persisting/applying the result is JS's
 * `applySettingsJson` call, not this class.
 */
class JsSettingsGateway(
  private val timeoutMs: Long = 2000,
  private val current: () -> String,
  private val emit: (requestId: String, patchJson: String) -> Unit,
) : SettingsGateway {
  private val pending = ConcurrentHashMap<String, CompletableDeferred<PatchResult>>()
  private val ids = AtomicLong()

  override fun currentJson(): String = current()

  override suspend fun requestPatch(patchJson: String): PatchResult {
    val id = "s${ids.incrementAndGet()}"
    val answer = CompletableDeferred<PatchResult>()
    pending[id] = answer
    try {
      emit(id, patchJson)
      return withTimeoutOrNull(timeoutMs) { answer.await() } ?: PatchResult.Timeout
    } finally {
      pending.remove(id)
    }
  }

  /** `responseJson`: `{"ok":true,"settings":{…}}` or `{"ok":false,"errors":[…]}`. Unknown ids are ignored. */
  fun resolve(requestId: String, responseJson: String) {
    val answer = pending[requestId] ?: return
    val result = runCatching {
      val o = JSONObject(responseJson)
      if (o.getBoolean("ok")) {
        PatchResult.Ok(o.getJSONObject("settings").toString())
      } else {
        val errors = o.getJSONArray("errors")
        PatchResult.Invalid((0 until errors.length()).map { errors.getString(it) })
      }
    }.getOrElse { PatchResult.Invalid(listOf("(root): invalid response from the app")) }
    answer.complete(result)
  }
}
