package expo.modules.unmaskpipeline.core

/**
 * utime + stime (clock ticks) from a `/proc/<pid>/stat` line, or null if malformed. The comm
 * field may contain spaces and ')', so fields are counted from the last ')'.
 */
fun cpuTicksFromProcStat(line: String): Long? {
  val close = line.lastIndexOf(')')
  if (close < 0) return null
  // After ")" come fields 3.. (state is field 3); utime is field 14, stime field 15.
  val rest = line.substring(close + 1).trim().split(' ').filter { it.isNotEmpty() }
  val utime = rest.getOrNull(14 - 3)?.toLongOrNull() ?: return null
  val stime = rest.getOrNull(15 - 3)?.toLongOrNull() ?: return null
  return utime + stime
}

/** CPU use as a percentage of one core (can exceed 100 on several cores). */
fun cpuPercent(deltaTicks: Long, deltaMs: Long, ticksPerSecond: Long): Double =
  if (deltaMs <= 0) Double.NaN else deltaTicks.toDouble() / ticksPerSecond / (deltaMs / 1000.0) * 100.0
