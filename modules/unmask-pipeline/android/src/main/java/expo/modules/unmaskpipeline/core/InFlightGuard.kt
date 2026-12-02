package expo.modules.unmaskpipeline.core

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Protects a resource that one thread uses (e.g. a model run on the camera analysis thread) while
 * another closes it. [run] executes only while open; [close] waits for in-flight runs to finish,
 * then releases exactly once. Runs started after close are skipped (return null).
 */
class InFlightGuard {
  private val lock = ReentrantReadWriteLock()
  private var closed = false

  fun <T> run(block: () -> T): T? = lock.read {
    if (closed) null else block()
  }

  fun close(release: () -> Unit) = lock.write {
    if (closed) return@write
    closed = true
    release()
  }
}
