package expo.modules.unmaskpipeline.core.pipeline

import org.json.JSONArray
import org.json.JSONObject

/** A camera the app can open (Camera2 public id). [facing]: back | front | external. */
data class CameraDescription(val id: String, val facing: String, val focalMm: Double?, val autofocus: Boolean)

/** The setting's camera if the phone exposes it, else the default (null = "default back camera"). */
fun resolveCameraId(wanted: String?, availableIds: List<String>, defaultId: String): String =
  wanted?.takeIf { it in availableIds } ?: defaultId

/** `GET /api/cameras` body (§6.3.1). [activeId]: the camera in use, null when stopped. */
fun camerasJson(cameras: List<CameraDescription>, defaultId: String, activeId: String?): String =
  JSONObject().put(
    "cameras",
    JSONArray(
      cameras.map {
        JSONObject()
          .put("id", it.id)
          .put("facing", it.facing)
          .put("focalMm", it.focalMm ?: JSONObject.NULL)
          .put("autofocus", it.autofocus)
          .put("isDefault", it.id == defaultId)
          .put("active", it.id == activeId)
      },
    ),
  ).toString()
