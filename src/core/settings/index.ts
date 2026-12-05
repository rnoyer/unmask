import { z } from 'zod';

const unit = z.number().min(0).max(1);
const ms = (max: number, min = 0) => z.number().int().min(min).max(max);

const areaSchema = z
  .strictObject({ x1: unit, y1: unit, x2: unit, y2: unit })
  .refine((a) => a.x1 < a.x2 && a.y1 < a.y2, { message: 'x1 must be < x2 and y1 < y2' });

export const settingsSchema = z
  .strictObject({
    area: areaSchema,
    personConfirmMs: ms(10000),
    personExitMs: ms(30000),
    bagStableMs: ms(30000),
    tailMs: ms(60000),
    maxClipLengthMs: ms(600000, 10000),
    preRollEnabled: z.boolean(),
    preRollMs: ms(30000),
    iouThreshold: z.number().min(0.05).max(0.95),
    minScore: z.strictObject({ person: unit, trash_bag: unit }),
    inferenceRate: z.number().int().min(1).max(15),
    // Phone camera (Camera2 id from GET /api/cameras); null = the default back camera. Missing in
    // settings saved before it existed, hence the default. Ignored by the web test mode.
    cameraId: z
      .string()
      .regex(/^[0-9A-Za-z_]{1,32}$/, 'must be a camera id from /api/cameras')
      .nullable()
      .default(null),
  })
  .superRefine((s, ctx) => {
    // A normal visit (confirm, leave, one bagStable decision) must fit inside
    // the cap. Clips may still overrun it by up to bagStableMs (deciding can
    // last 2 × bagStableMs) plus the tail; that is accepted.
    const floor = (s.preRollEnabled ? s.preRollMs : 0) + s.personConfirmMs + s.personExitMs + s.bagStableMs;
    if (s.maxClipLengthMs <= floor) {
      ctx.addIssue({
        code: 'custom',
        path: ['maxClipLengthMs'],
        message: `must be greater than pre-roll + personConfirm + personExit + bagStable (${floor} ms)`,
      });
    }
  });

export type Settings = z.infer<typeof settingsSchema>;

export const DEFAULT_SETTINGS: Settings = {
  area: { x1: 0, y1: 0, x2: 1, y2: 1 },
  personConfirmMs: 1000,
  personExitMs: 2000,
  bagStableMs: 2000,
  tailMs: 5000,
  maxClipLengthMs: 60000,
  preRollEnabled: true,
  preRollMs: 10000,
  iouThreshold: 0.3,
  minScore: { person: 0.5, trash_bag: 0.4 },
  inferenceRate: 5,
  cameraId: null,
};

/** Errors are formatted as "path: message". */
export type Result<T> = { ok: true; value: T } | { ok: false; errors: string[] };

export function parseSettings(input: unknown): Result<Settings> {
  const r = settingsSchema.safeParse(input);
  if (r.success) return { ok: true, value: r.data };
  return {
    ok: false,
    errors: r.error.issues.map((i) => `${i.path.join('.') || '(root)'}: ${i.message}`),
  };
}

const isPlainObject = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v);

/**
 * Shallow-merge `patch` onto `current` (`minScore` one level deep, `area`
 * replaced whole), then validate. `current` is never mutated.
 */
export function applySettingsPatch(current: Settings, patch: unknown): Result<Settings> {
  if (!isPlainObject(patch)) return { ok: false, errors: ['(root): patch must be an object'] };
  // Spreading an own "__proto__" key would set the prototype instead of a key.
  for (const [path, obj] of [['(root)', patch], ['minScore', patch.minScore], ['area', patch.area]] as const) {
    if (isPlainObject(obj) && Object.hasOwn(obj, '__proto__')) {
      return { ok: false, errors: [`${path}: Unrecognized key: "__proto__"`] };
    }
  }
  const merged: Record<string, unknown> = { ...current, ...patch };
  if ('minScore' in patch) {
    merged.minScore = isPlainObject(patch.minScore)
      ? { ...current.minScore, ...patch.minScore }
      : patch.minScore;
  }
  return parseSettings(merged);
}
