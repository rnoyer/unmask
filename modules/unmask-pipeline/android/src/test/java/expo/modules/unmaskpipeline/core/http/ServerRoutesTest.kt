package expo.modules.unmaskpipeline.core.http

import expo.modules.unmaskpipeline.core.clips.ClipInfo
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readByte
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerRoutesTest {
  @get:Rule val tmp = TemporaryFolder()

  private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

  private inner class Fakes {
    var patchResult: PatchResult = PatchResult.Ok("""{"minScore":0.5}""")
    var lastPatch: String? = null
    val dir: File = tmp.newFolder()
    val clipInfos = mutableListOf(
      ClipInfo("20261130-142501", 2_000, 15_000, 4, "new_bag"),
      ClipInfo("20261130-140000", 1_000, 9_000, 4, "no_new_bag"),
    )
    val previewFlow = MutableSharedFlow<ByteArray>(replay = 1)
    val liveFlow = MutableSharedFlow<String>(replay = 2)

    val status = object : StatusProvider {
      override fun statusJson() = """{"state":"running","fps":14.7}"""
      override fun camerasJson() = """{"cameras":[{"id":"0"}]}"""
    }
    val settings = object : SettingsGateway {
      override fun currentJson() = """{"minScore":0.4}"""
      override suspend fun requestPatch(patchJson: String): PatchResult {
        lastPatch = patchJson
        return patchResult
      }
    }
    val clips = object : ClipStore {
      override fun list() = clipInfos.sortedByDescending { it.startedAt }
      override fun file(id: String) = File(dir, "$id.mp4").takeIf { it.exists() }
      override fun thumbnail(id: String) = File(dir, "$id.jpg").takeIf { it.exists() }
      override fun delete(id: String) = File(dir, "$id.mp4").delete().also { File(dir, "$id.jpg").delete() }
    }
    val preview = object : PreviewSource {
      override val frames: SharedFlow<ByteArray> = previewFlow
    }
    val live = object : LiveFeed {
      override val messages: SharedFlow<String> = liveFlow
    }
    val assetFiles = mapOf(
      "index.html" to "<html>index</html>",
      "live.html" to "<html>live</html>",
      "_expo/static/js/a.js" to "console.log(1)",
    )
    val assets = object : DashboardAssets {
      override fun open(path: String): InputStream? = assetFiles[path]?.let { ByteArrayInputStream(it.toByteArray()) }
    }
  }

  private fun withServer(block: suspend ApplicationTestBuilder.(Fakes) -> Unit) {
    val f = Fakes()
    testApplication {
      application { unmaskModule(f.status, f.settings, f.clips, f.preview, f.live, f.assets) }
      block(f)
    }
  }

  @Test
  fun statusReturnsProviderJson() = withServer {
    val r = client.get("/api/status")
    assertEquals(HttpStatusCode.OK, r.status)
    assertTrue(r.contentType()!!.match(ContentType.Application.Json))
    assertEquals("""{"state":"running","fps":14.7}""", r.bodyAsText())
  }

  @Test
  fun camerasReturnsProviderJson() = withServer {
    val r = client.get("/api/cameras")
    assertEquals(HttpStatusCode.OK, r.status)
    assertTrue(r.contentType()!!.match(ContentType.Application.Json))
    assertEquals("""{"cameras":[{"id":"0"}]}""", r.bodyAsText())
  }

  @Test
  fun settingsGetReturnsCurrent() = withServer {
    assertEquals("""{"minScore":0.4}""", client.get("/api/settings").bodyAsText())
  }

  @Test
  fun settingsPutOkReturns200() = withServer { f ->
    val r = client.put("/api/settings") { setBody("""{"minScore":0.5}""") }
    assertEquals(HttpStatusCode.OK, r.status)
    assertEquals("""{"minScore":0.5}""", r.bodyAsText())
    assertEquals("""{"minScore":0.5}""", f.lastPatch)
  }

  @Test
  fun settingsPutInvalidReturns400WithErrors() = withServer { f ->
    f.patchResult = PatchResult.Invalid(listOf("minScore: too big", "say \"hi\""))
    val r = client.put("/api/settings") { setBody("""{"minScore":7}""") }
    assertEquals(HttpStatusCode.BadRequest, r.status)
    val errors = JSONObject(r.bodyAsText()).getJSONArray("errors")
    assertEquals(listOf("minScore: too big", "say \"hi\""), (0 until errors.length()).map { errors.getString(it) })
  }

  @Test
  fun settingsPutTimesOutWith503() = withServer { f ->
    f.patchResult = PatchResult.Timeout
    val r = client.put("/api/settings") { setBody("{}") }
    assertEquals(HttpStatusCode.ServiceUnavailable, r.status)
    assertEquals("""{"errors":["app not responding"]}""", r.bodyAsText())
  }

  @Test
  fun clipsListNewestFirst() = withServer {
    val clips = JSONObject(client.get("/api/clips").bodyAsText()).getJSONArray("clips")
    assertEquals(2, clips.length())
    val first = clips.getJSONObject(0)
    assertEquals("20261130-142501", first.getString("id"))
    assertEquals(2_000L, first.getLong("startedAt"))
    assertEquals(15_000L, first.getLong("durationMs"))
    assertEquals(4L, first.getLong("sizeBytes"))
    assertEquals("new_bag", first.getString("reason"))
    assertEquals("/api/clips/20261130-142501/thumbnail.jpg", first.getString("thumbnailUrl"))
    assertEquals("20261130-140000", clips.getJSONObject(1).getString("id"))
  }

  @Test
  fun clipDownloadHasAttachmentHeader() = withServer { f ->
    File(f.dir, "20261130-142501.mp4").writeBytes(byteArrayOf(1, 2, 3, 4))
    val r = client.get("/api/clips/20261130-142501")
    assertEquals(HttpStatusCode.OK, r.status)
    assertEquals("attachment; filename=\"20261130-142501.mp4\"", r.headers[HttpHeaders.ContentDisposition])
    assertTrue(r.contentType()!!.match(ContentType.Video.MP4))
    assertArrayEquals(byteArrayOf(1, 2, 3, 4), r.bodyAsBytes())
  }

  @Test
  fun clipMissingIs404() = withServer {
    assertEquals(HttpStatusCode.NotFound, client.get("/api/clips/20261130-000000").status)
    assertEquals(HttpStatusCode.NotFound, client.get("/api/clips/20261130-000000/thumbnail.jpg").status)
    assertEquals(HttpStatusCode.NotFound, client.delete("/api/clips/20261130-000000").status)
  }

  @Test
  fun clipDeleteIs204ThenGetIs404() = withServer { f ->
    File(f.dir, "20261130-142501.mp4").writeBytes(byteArrayOf(1))
    assertEquals(HttpStatusCode.NoContent, client.delete("/api/clips/20261130-142501").status)
    assertEquals(HttpStatusCode.NotFound, client.get("/api/clips/20261130-142501").status)
  }

  @Test
  fun thumbnailServed() = withServer { f ->
    File(f.dir, "20261130-142501.jpg").writeBytes(jpeg)
    val r = client.get("/api/clips/20261130-142501/thumbnail.jpg")
    assertEquals(HttpStatusCode.OK, r.status)
    assertTrue(r.contentType()!!.match(ContentType.Image.JPEG))
    assertArrayEquals(jpeg, r.bodyAsBytes())
  }

  @Test
  fun dashboardServesIndexAndHtmlFallback() = withServer {
    assertEquals("<html>index</html>", client.get("/").bodyAsText())
    assertTrue(client.get("/").contentType()!!.match(ContentType.Text.Html))
    assertEquals("<html>live</html>", client.get("/live").bodyAsText())
    val js = client.get("/_expo/static/js/a.js")
    assertEquals(HttpStatusCode.OK, js.status)
    assertTrue(js.contentType().toString(), js.contentType()!!.contentSubtype.contains("javascript"))
    assertEquals(HttpStatusCode.NotFound, client.get("/nope").status)
    assertEquals(HttpStatusCode.NotFound, client.get("/../secret").status)
    // /api/* is never answered by the dashboard route.
    assertEquals(HttpStatusCode.NotFound, client.get("/api/unknown").status)
  }

  @Test
  fun corsAllowsAnyOrigin() = withServer {
    val r = client.get("/api/status") { header(HttpHeaders.Origin, "http://192.168.1.10:8081") }
    assertTrue(r.headers[HttpHeaders.AccessControlAllowOrigin] in setOf("*", "http://192.168.1.10:8081"))
  }

  @Test
  fun wsForwardsLiveMessages() = withServer { f ->
    f.liveFlow.emit("""{"type":"engine","t":1,"phase":"idle"}""")
    f.liveFlow.emit("""{"type":"engine","t":2,"phase":"recording"}""")
    val ws = createClient { install(WebSockets) }
    val received = mutableListOf<String>()
    ws.webSocket("/ws") {
      withTimeout(5_000) {
        repeat(2) { received += (incoming.receive() as Frame.Text).readText() }
      }
    }
    assertEquals(
      listOf("""{"type":"engine","t":1,"phase":"idle"}""", """{"type":"engine","t":2,"phase":"recording"}"""),
      received,
    )
  }

  private suspend fun ByteReadChannel.readLineCrLf(): String {
    val sb = StringBuilder()
    while (true) {
      val b = readByte().toInt().toChar()
      if (b == '\n') return sb.toString().removeSuffix("\r")
      sb.append(b)
    }
  }

  /** Reads one multipart part: boundary line, headers, body; returns headers and body. */
  private suspend fun ByteReadChannel.readPart(): Pair<Map<String, String>, ByteArray> {
    assertEquals("--frame", readLineCrLf())
    val headers = buildMap {
      while (true) {
        val line = readLineCrLf()
        if (line.isEmpty()) break
        val (k, v) = line.split(":", limit = 2)
        put(k.trim().lowercase(), v.trim())
      }
    }
    val body = ByteArray(headers.getValue("content-length").toInt()) { readByte() }
    assertEquals("", readLineCrLf())
    return headers to body
  }

  @Test
  fun mjpegFirstPartWellFormed() = withServer { f ->
    f.previewFlow.emit(jpeg)
    client.prepareGet("/stream.mjpeg").execute { r ->
      assertEquals("multipart/x-mixed-replace; boundary=frame", r.headers[HttpHeaders.ContentType])
      val channel = r.bodyAsChannel()
      withTimeout(5_000) {
        val (headers, body) = channel.readPart()
        assertEquals("image/jpeg", headers["content-type"])
        assertEquals(0xFF.toByte(), body[0])
        assertEquals(0xD8.toByte(), body[1])
        f.previewFlow.emit(jpeg)
        assertEquals("--frame", channel.readLineCrLf()) // the second boundary
      }
    }
  }

  @Test
  fun mjpegClientDisconnectDoesNotBreakNextClient() = withServer { f ->
    f.previewFlow.emit(jpeg)
    client.prepareGet("/stream.mjpeg").execute { r ->
      withTimeout(5_000) { r.bodyAsChannel().readPart() }
    } // client 1 leaves after one part
    client.prepareGet("/stream.mjpeg").execute { r ->
      val (_, body) = withTimeout(5_000) { r.bodyAsChannel().readPart() }
      assertArrayEquals(jpeg, body)
    }
  }
}
