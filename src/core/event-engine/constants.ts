// Builder calls, not user settings.

/**
 * Min gap between sightings still counted as "continuously seen". The
 * effective gap grows with the frame interval (see GAP_FRAMES), so slow or
 * throttled inference doesn't break every run.
 */
export const TRACK_GAP_MS = 1000;

/** The effective gap is at least this many frame intervals. */
export const GAP_FRAMES = 2.5;

/** A snapshot bag unseen this long while IDLE is forgotten. */
export const SNAPSHOT_FORGET_MS = 5000;
