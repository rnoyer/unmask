package expo.modules.unmaskpipeline.core.pipeline

import expo.modules.unmaskpipeline.core.http.PatchResult
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRequestsTest {
  private val sent = mutableListOf<Pair<String, String>>()
  private val gateway = JsSettingsGateway(timeoutMs = 2000, current = { """{"inferenceRate":5}""" }) { id, patch -> sent += id to patch }

  @Test
  fun okResponseResolvesWithSettings() = runTest {
    val r = async { gateway.requestPatch("""{"inferenceRate":6}""") }
    runCurrent()
    val (id, patch) = sent.single()
    assertEquals("""{"inferenceRate":6}""", patch)
    gateway.resolve(id, """{"ok":true,"settings":{"inferenceRate":6}}""")
    assertEquals(PatchResult.Ok("""{"inferenceRate":6}"""), r.await())
  }

  @Test
  fun errorResponseIsInvalid() = runTest {
    val r = async { gateway.requestPatch("{}") }
    runCurrent()
    gateway.resolve(sent.single().first, """{"ok":false,"errors":["inferenceRate: too big"]}""")
    assertEquals(PatchResult.Invalid(listOf("inferenceRate: too big")), r.await())
  }

  @Test
  fun noAnswerTimesOut() = runTest {
    val r = async { gateway.requestPatch("{}") }
    advanceTimeBy(2001)
    assertEquals(PatchResult.Timeout, r.await())
    // A late answer is ignored.
    gateway.resolve(sent.single().first, """{"ok":true,"settings":{}}""")
  }

  @Test
  fun malformedResponseIsInvalid() = runTest {
    val r = async { gateway.requestPatch("{}") }
    runCurrent()
    gateway.resolve(sent.single().first, "{")
    assertTrue(r.await() is PatchResult.Invalid)
  }

  @Test
  fun idsAreDistinctAndCurrentIsForwarded() = runTest {
    val a = async { gateway.requestPatch("1") }
    val b = async { gateway.requestPatch("2") }
    runCurrent()
    assertEquals(2, sent.map { it.first }.toSet().size)
    sent.forEach { (id, _) -> gateway.resolve(id, """{"ok":true,"settings":{}}""") }
    a.await(); b.await()
    assertEquals("""{"inferenceRate":5}""", gateway.currentJson())
  }
}
