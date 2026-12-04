package expo.modules.unmaskpipeline.core.detect

private const val E2E_ROW = 6 // x1, y1, x2, y2, score, classId

/**
 * YOLO26 end-to-end output `(1, rows, 6)`, boxes in letterboxed input pixels → normalised frame
 * detections. Same rules and test vectors as `decodeYolo26` in src/core/detection.
 * @throws IllegalArgumentException when [out] holds fewer than rows × 6 values.
 */
fun decodeEnd2End(
  out: FloatArray, rows: Int, lb: Letterbox, frameW: Int, frameH: Int, minScore: Map<String, Float>,
  classNames: List<String> = CLASS_NAMES,
): List<Detection> {
  require(out.size >= rows * E2E_ROW) { "output has ${out.size} values, expected at least ${rows * E2E_ROW}" }
  val result = ArrayList<Detection>()
  for (r in 0 until rows) {
    val o = r * E2E_ROW
    val classId = out[o + 5]
    if (classId != Math.floor(classId.toDouble()).toFloat() || classId < 0 || classId >= classNames.size) continue
    // [classNames]: the manifest's names (model class id → name); classes that are not app classes are dropped.
    val cls = classNames[classId.toInt()].takeIf { it in CLASS_NAMES } ?: continue
    val score = out[o + 4]
    if (!(score >= (minScore[cls] ?: Float.POSITIVE_INFINITY))) continue
    frameBox(out[o], out[o + 1], out[o + 2], out[o + 3], lb, frameW, frameH)?.let { result.add(Detection(cls, score, it)) }
  }
  return result
}

/**
 * Raw one-to-many head `(1, 4 + nc, anchors)`: channel c of anchor a at `out[c * anchors + a]`,
 * `cx, cy, w, h` then per-class scores (already sigmoided). The best *app* class of each anchor
 * is kept if it reaches its `minScore`, then greedy class-wise NMS at [nmsIou].
 *
 * [classNames] maps model class index → name (the manifest's `names`); classes not in
 * [CLASS_NAMES] are ignored. [normalizedBoxes] is the manifest's `box_units == "normalized"`
 * (0–1 of the input; multiplied by [inputSize]); false means input pixels.
 */
fun decodeRaw(
  out: FloatArray, numClasses: Int, anchors: Int, lb: Letterbox, frameW: Int, frameH: Int,
  minScore: Map<String, Float>, nmsIou: Float = 0.5f,
  inputSize: Int, normalizedBoxes: Boolean = true, classNames: List<String> = CLASS_NAMES,
): List<Detection> {
  require(out.size >= (4 + numClasses) * anchors) {
    "output has ${out.size} values, expected at least ${(4 + numClasses) * anchors}"
  }
  require(classNames.size >= numClasses) { "classNames has ${classNames.size} names for $numClasses classes" }
  val appClasses = (0 until numClasses).filter { classNames[it] in CLASS_NAMES }
  val unit = if (normalizedBoxes) inputSize.toFloat() else 1f
  val candidates = ArrayList<Detection>()
  for (a in 0 until anchors) {
    var best = -1
    var bestScore = Float.NEGATIVE_INFINITY
    for (c in appClasses) {
      val s = out[(4 + c) * anchors + a]
      if (s > bestScore) {
        bestScore = s
        best = c
      }
    }
    if (best < 0) continue
    val cls = classNames[best]
    if (!(bestScore >= (minScore[cls] ?: Float.POSITIVE_INFINITY))) continue
    val cx = out[a] * unit
    val cy = out[anchors + a] * unit
    val hw = out[2 * anchors + a] * unit / 2
    val hh = out[3 * anchors + a] * unit / 2
    frameBox(cx - hw, cy - hh, cx + hw, cy + hh, lb, frameW, frameH)?.let { candidates.add(Detection(cls, bestScore, it)) }
  }
  return nms(candidates, nmsIou)
}

/** Greedy NMS per class, highest score first. IoU in normalised coordinates (per-axis scaling keeps IoU). */
fun nms(detections: List<Detection>, iouThreshold: Float): List<Detection> {
  val kept = ArrayList<Detection>()
  for (d in detections.sortedByDescending { it.score }) {
    if (kept.none { it.cls == d.cls && iou(it.box, d.box) > iouThreshold }) kept.add(d)
  }
  return kept
}

fun iou(a: Box, b: Box): Float {
  val iw = minOf(a.x2, b.x2) - maxOf(a.x1, b.x1)
  val ih = minOf(a.y2, b.y2) - maxOf(a.y1, b.y1)
  if (iw <= 0f || ih <= 0f) return 0f
  val inter = iw * ih
  val union = (a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - inter
  return if (union <= 0f) 0f else inter / union
}

/** Input-pixel xyxy → normalised, clamped frame box; null if empty after clamping (e.g. all padding). */
private fun frameBox(x1: Float, y1: Float, x2: Float, y2: Float, lb: Letterbox, frameW: Int, frameH: Int): Box? {
  val (fx1, fy1) = lb.inputToFrame(x1, y1)
  val (fx2, fy2) = lb.inputToFrame(x2, y2)
  val box = Box(
    (fx1 / frameW).coerceIn(0f, 1f), (fy1 / frameH).coerceIn(0f, 1f),
    (fx2 / frameW).coerceIn(0f, 1f), (fy2 / frameH).coerceIn(0f, 1f),
  )
  return if (box.x2 <= box.x1 || box.y2 <= box.y1) null else box
}
