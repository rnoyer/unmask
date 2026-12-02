package expo.modules.unmaskpipeline.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HeartbeatTrackerTest {
  @Test
  fun countsSentAckedAndMaxLatency() {
    val t = HeartbeatTracker()
    t.sent(1, sentAt = 1000)
    t.sent(2, sentAt = 2000)
    t.sent(3, sentAt = 3000)
    t.ack(1, now = 1010)
    t.ack(3, now = 3500)
    assertEquals(HeartbeatTracker.Summary(sent = 3, acked = 2, maxLatencyMs = 500), t.summary())
  }

  @Test
  fun unknownAndDuplicateAcksAreIgnored() {
    val t = HeartbeatTracker()
    t.sent(1, sentAt = 1000)
    t.ack(1, now = 1100)
    t.ack(1, now = 9000) // duplicate
    t.ack(7, now = 9000) // never sent
    assertEquals(HeartbeatTracker.Summary(sent = 1, acked = 1, maxLatencyMs = 100), t.summary())
  }

  @Test
  fun emptySummaryIsZero() {
    assertEquals(HeartbeatTracker.Summary(0, 0, 0), HeartbeatTracker().summary())
  }
}
