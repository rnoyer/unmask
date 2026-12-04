package expo.modules.unmaskpipeline.core.detect

/** Normalised 0–1 frame coordinates (post-rotation), as in src/core/types.ts. */
data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/** [cls] is one of [CLASS_NAMES]. */
data class Detection(val cls: String, val score: Float, val box: Box)

/** App classes, same order as src/core/types.ts (spec §6.5: 0 = person, 1 = trash_bag). */
val CLASS_NAMES = listOf("person", "trash_bag")
