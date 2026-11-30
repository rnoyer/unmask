import { normalizeBox } from '../geometry';
import { CLASS_NAMES, type Detection, type DetectionClass } from '../types';

export type Letterbox = { scale: number; padX: number; padY: number };

export function computeLetterbox(frameWidth: number, frameHeight: number, inputSize: number): Letterbox {
  const scale = Math.min(inputSize / frameWidth, inputSize / frameHeight);
  return {
    scale,
    padX: (inputSize - frameWidth * scale) / 2,
    padY: (inputSize - frameHeight * scale) / 2,
  };
}

const ROW = 6; // x1, y1, x2, y2, score, classId

/**
 * Decode a YOLO26 end-to-end output (ONNX exported with `nms=False`,
 * shape [1, rows, 6], boxes in letterboxed input pixels) into normalised
 * frame detections.
 * @throws RangeError when `output` holds fewer than `rows × 6` values (a
 *   model/manifest mismatch). Per-frame callers should catch it.
 */
export function decodeYolo26(
  output: Float32Array,
  rows: number,
  opts: { frameWidth: number; frameHeight: number; inputSize: number; minScore: Record<DetectionClass, number> },
): Detection[] {
  if (output.length < rows * ROW) {
    throw new RangeError(`output has ${output.length} values, expected at least ${rows * ROW} (${rows} rows × ${ROW})`);
  }
  const { scale, padX, padY } = computeLetterbox(opts.frameWidth, opts.frameHeight, opts.inputSize);
  const out: Detection[] = [];
  for (let r = 0; r < rows; r++) {
    const o = r * ROW;
    const classId = output[o + 5];
    if (!Number.isInteger(classId) || classId < 0 || classId >= CLASS_NAMES.length) continue;
    const cls = CLASS_NAMES[classId];
    const score = output[o + 4];
    if (!(score >= opts.minScore[cls])) continue;
    const box = normalizeBox(
      {
        x1: (output[o] - padX) / scale,
        y1: (output[o + 1] - padY) / scale,
        x2: (output[o + 2] - padX) / scale,
        y2: (output[o + 3] - padY) / scale,
      },
      opts.frameWidth,
      opts.frameHeight,
    );
    if (box.x2 <= box.x1 || box.y2 <= box.y1) continue;
    out.push({ cls, score, box });
  }
  return out;
}
