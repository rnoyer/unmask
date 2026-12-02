package expo.modules.unmaskpipeline.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InFlightGuardTest {
  @Test
  fun runReturnsBlockResultWhileOpen() {
    val guard = InFlightGuard()
    assertEquals(42, guard.run { 42 })
  }

  @Test
  fun runAfterCloseIsSkipped() {
    val guard = InFlightGuard()
    guard.close {}
    assertNull(guard.run { 42 })
  }

  @Test
  fun closeWaitsForInFlightRunBeforeReleasing() {
    val guard = InFlightGuard()
    val inside = CountDownLatch(1)
    val finish = CountDownLatch(1)
    val released = AtomicBoolean(false)
    val runStillUsingResource = AtomicBoolean(false)
    val worker = Thread {
      guard.run {
        inside.countDown()
        finish.await(5, TimeUnit.SECONDS)
        // The resource must not have been released while this block runs.
        runStillUsingResource.set(released.get())
      }
    }.apply { start() }
    assertTrue(inside.await(5, TimeUnit.SECONDS))

    val closer = Thread { guard.close { released.set(true) } }.apply { start() }
    closer.join(200)
    assertTrue("close() must block while a run is in flight", closer.isAlive)
    assertFalse(released.get())

    finish.countDown()
    worker.join(5000)
    closer.join(5000)
    assertTrue(released.get())
    assertFalse("resource was released during the run", runStillUsingResource.get())
  }

  @Test
  fun closeTwiceReleasesOnce() {
    val guard = InFlightGuard()
    var releases = 0
    guard.close { releases++ }
    guard.close { releases++ }
    assertEquals(1, releases)
  }
}
