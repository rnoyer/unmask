package expo.modules.unmaskpipeline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcStatTest {
  // Fields after "(comm)": state=3, ..., utime=14, stime=15 (1-based in proc(5)).
  private val line =
    "4628 (com.unmask.app) S 1 2 3 4 5 6 7 8 9 10 1234 567 11 12 20 0 40 0 99 0"

  @Test
  fun utimePlusStime() {
    assertEquals(1234L + 567L, cpuTicksFromProcStat(line))
  }

  @Test
  fun commWithSpacesAndParens() {
    val tricky = "1 (a b) c)) R 1 2 3 4 5 6 7 8 9 10 100 50 0 0 20 0 1 0 1 0"
    assertEquals(150L, cpuTicksFromProcStat(tricky))
  }

  @Test
  fun malformedIsNull() {
    assertNull(cpuTicksFromProcStat("garbage"))
    assertNull(cpuTicksFromProcStat("1 (x) S 1 2"))
  }

  @Test
  fun cpuPercentOfOneCore() {
    // 250 ticks at 100 Hz over 10 s = 2.5 s CPU / 10 s = 25 % of one core.
    assertEquals(25.0, cpuPercent(deltaTicks = 250, deltaMs = 10_000, ticksPerSecond = 100), 1e-9)
  }
}
