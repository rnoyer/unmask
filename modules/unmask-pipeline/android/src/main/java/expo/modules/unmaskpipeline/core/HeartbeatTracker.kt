package expo.modules.unmaskpipeline.core

/** Spike S3 bookkeeping: heartbeats sent by native, acked by JS. Thread-safe. */
class HeartbeatTracker {
  data class Summary(val sent: Int, val acked: Int, val maxLatencyMs: Long)

  private val pending = HashMap<Int, Long>()
  private var sent = 0
  private var acked = 0
  private var maxLatencyMs = 0L

  @Synchronized
  fun sent(n: Int, sentAt: Long) {
    pending[n] = sentAt
    sent++
  }

  @Synchronized
  fun ack(n: Int, now: Long) {
    val sentAt = pending.remove(n) ?: return
    acked++
    maxLatencyMs = maxOf(maxLatencyMs, now - sentAt)
  }

  @Synchronized
  fun summary() = Summary(sent, acked, maxLatencyMs)
}
