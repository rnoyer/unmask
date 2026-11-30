export type Point = { x: number; y: number };
export type Box = { x1: number; y1: number; x2: number; y2: number };
export const CLASS_NAMES = ['person', 'trash_bag'] as const;
export type DetectionClass = (typeof CLASS_NAMES)[number];
export type Detection = { cls: DetectionClass; score: number; box: Box };
export type DetectionFrame = { t: number; detections: Detection[] };
