package expo.modules.unmaskpipeline.core.detect

/** Frame → square model input: `input = frame * scale + pad`. Same formula as src/core/detection. */
data class Letterbox(val scale: Float, val padX: Float, val padY: Float) {
  fun frameToInput(x: Float, y: Float): Pair<Float, Float> = (x * scale + padX) to (y * scale + padY)

  fun inputToFrame(x: Float, y: Float): Pair<Float, Float> = ((x - padX) / scale) to ((y - padY) / scale)
}

/** [frameW]/[frameH] are post-rotation. */
fun computeLetterbox(frameW: Int, frameH: Int, inputSize: Int): Letterbox {
  val scale = minOf(inputSize.toFloat() / frameW, inputSize.toFloat() / frameH)
  return Letterbox(scale, (inputSize - frameW * scale) / 2, (inputSize - frameH * scale) / 2)
}
