package expo.modules.unmaskpipeline.core.http

import expo.modules.unmaskpipeline.core.clips.ClipInfo
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.defaultForFilePath
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.writeFully
import io.ktor.websocket.Frame
import org.json.JSONArray
import org.json.JSONObject

private val MJPEG = ContentType.parse("multipart/x-mixed-replace; boundary=frame")

/** The phone's LAN API (spec §6.3, JSON contract §6.3.1). No auth, any origin: LAN only by spec. */
fun Application.unmaskModule(
  status: StatusProvider,
  settings: SettingsGateway,
  clips: ClipStore,
  preview: PreviewSource,
  live: LiveFeed,
  assets: DashboardAssets,
) {
  install(CORS) {
    anyHost()
    allowMethod(HttpMethod.Put)
    allowMethod(HttpMethod.Delete)
    allowHeader(HttpHeaders.ContentType)
  }
  install(WebSockets)

  routing {
    get("/api/status") { call.respondJson(status.statusJson()) }
    get("/api/cameras") { call.respondJson(status.camerasJson()) }

    get("/api/settings") { call.respondJson(settings.currentJson()) }
    put("/api/settings") {
      when (val result = settings.requestPatch(call.receiveText())) {
        is PatchResult.Ok -> call.respondJson(result.settingsJson)
        is PatchResult.Invalid -> call.respondJson(errorsJson(result.errors), HttpStatusCode.BadRequest)
        PatchResult.Timeout -> call.respondJson(errorsJson(listOf("app not responding")), HttpStatusCode.ServiceUnavailable)
      }
    }

    get("/api/clips") {
      val list = JSONArray(clips.list().map(::clipJson))
      call.respondJson(JSONObject().put("clips", list).toString())
    }
    get("/api/clips/{id}") {
      val id = call.parameters["id"]!!
      val file = clips.file(id) ?: return@get call.respond(HttpStatusCode.NotFound)
      // §6.3.1 quotes the name; ids are [0-9-] only (ClipFiles), so no escaping is needed.
      call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"$id.mp4\"")
      call.respondFile(file)
    }
    get("/api/clips/{id}/thumbnail.jpg") {
      val file = clips.thumbnail(call.parameters["id"]!!) ?: return@get call.respond(HttpStatusCode.NotFound)
      call.respondFile(file)
    }
    delete("/api/clips/{id}") {
      call.respond(if (clips.delete(call.parameters["id"]!!)) HttpStatusCode.NoContent else HttpStatusCode.NotFound)
    }

    get("/stream.mjpeg") {
      call.respondBytesWriter(contentType = MJPEG) {
        // Ends with an exception when the client goes away, which cancels this collector only.
        preview.frames.collect { jpeg ->
          writeFully("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".toByteArray())
          writeFully(jpeg)
          writeFully("\r\n".toByteArray())
          flush()
        }
      }
    }

    webSocket("/ws") {
      live.messages.collect { send(Frame.Text(it)) }
    }

    // Dashboard (static web export in the APK assets). /api, /ws and /stream.mjpeg match above.
    get("/{path...}") {
      val segments = call.parameters.getAll("path").orEmpty().filter { it.isNotEmpty() }
      if (segments.firstOrNull() == "api" || segments.any { it == ".." || it == "." || '\\' in it }) {
        return@get call.respond(HttpStatusCode.NotFound)
      }
      val path = segments.joinToString("/")
      val candidates = if (path.isEmpty()) listOf("index.html") else listOf(path, "$path.html", "$path/index.html")
      for (candidate in candidates) {
        val bytes = assets.open(candidate)?.use { it.readBytes() } ?: continue
        return@get call.respondBytes(bytes, ContentType.defaultForFilePath(candidate))
      }
      call.respond(HttpStatusCode.NotFound)
    }
  }
}

/** CIO on 0.0.0.0:[port], not blocking. */
fun startServer(port: Int = 8080, module: Application.() -> Unit): EmbeddedServer<*, *> =
  embeddedServer(CIO, port = port, host = "0.0.0.0", module = module).start(wait = false)

private suspend fun ApplicationCall.respondJson(json: String, status: HttpStatusCode = HttpStatusCode.OK) =
  respondText(json, ContentType.Application.Json, status)

private fun errorsJson(errors: List<String>) = JSONObject().put("errors", JSONArray(errors)).toString()

private fun clipJson(c: ClipInfo) = JSONObject()
  .put("id", c.id)
  .put("startedAt", c.startedAt)
  .put("durationMs", c.durationMs)
  .put("sizeBytes", c.sizeBytes)
  .put("reason", c.reason)
  .put("thumbnailUrl", "/api/clips/${c.id}/thumbnail.jpg")
