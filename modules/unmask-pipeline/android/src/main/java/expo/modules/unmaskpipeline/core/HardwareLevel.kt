package expo.modules.unmaskpipeline.core

/**
 * Name of a Camera2 `INFO_SUPPORTED_HARDWARE_LEVEL` value. The integers are the stable
 * `CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_*` constants, inlined so this stays JVM-testable.
 */
fun hardwareLevelName(level: Int?): String = when (level) {
  0 -> "LIMITED"
  1 -> "FULL"
  2 -> "LEGACY"
  3 -> "LEVEL_3"
  4 -> "EXTERNAL"
  else -> "UNKNOWN"
}
