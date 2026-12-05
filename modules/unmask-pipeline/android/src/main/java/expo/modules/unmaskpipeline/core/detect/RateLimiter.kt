package expo.modules.unmaskpipeline.core.detect

/**
 * Gates camera frames to at most [targetHz] runs per second, averaged over frame boundaries.
 *
 * Each run schedules the next one a full period after the previous *due time*, not after the
 * frame that ran: with frames every 62.5 ms (16 fps), "≥ 200 ms since the last run" would fire
 * every 4th frame (4 Hz); this fires on alternating 3rd/4th frames (5 Hz). After a gap longer
 * than one period (no frames, or a slow run) it restarts from now, so there is no catch-up burst.
 */
class RateLimiter(@Volatile var targetHz: Int) {
  private var nextDueMs: Long? = null

  fun shouldRun(nowMs: Long): Boolean {
    val due = nextDueMs
    if (due != null && nowMs < due) return false
    val periodMs = 1000L / targetHz.coerceAtLeast(1)
    nextDueMs = if (due == null || nowMs - due >= periodMs) nowMs + periodMs else due + periodMs
    return true
  }
}
