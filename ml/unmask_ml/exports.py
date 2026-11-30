"""Export bookkeeping: read real tensor shapes back from exported files and record them.

The Kotlin and TypeScript decoders never guess a model's output layout: they read it from the
manifest this module writes, and every shape in it comes from loading the exported file itself.

Manifest format (``manifest.json``)::

    {"entries": [ExportEntry as a JSON object, ...]}   # sorted by "file"

``names`` keys are class ids; JSON object keys are strings, so ``"0": "person"``.
"""

from __future__ import annotations

import hashlib
import json
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Literal

Layout = Literal["end2end", "raw"]
Format = Literal["onnx", "litert"]
BoxUnits = Literal["pixels", "normalized"]

# Box coordinates in "normalized" outputs stay near 0–1 (anchors spill slightly past the edge);
# "pixels" outputs reach the input size. Anything at or below this is normalized.
_NORMALIZED_MAX = 4.0


def classify_layout(output_shape: tuple[int, ...]) -> Layout:
    """Tell a YOLO26 output head apart from its shape.

    ``(1, N, 6)``: end-to-end rows ``[x1, y1, x2, y2, score, class]``, no NMS needed.
    ``(1, 4 + nc, A)`` with ``A > 6``: raw one-to-many head (cx, cy, w, h + class scores), NMS
    needed. Anything else is a model the decoders cannot handle.
    """
    shape = tuple(int(d) for d in output_shape)
    if len(shape) == 3 and shape[0] == 1:
        _, rows, cols = shape
        if cols == 6 and rows >= 1:
            return "end2end"
        if rows >= 5 and cols > 6:
            return "raw"
    raise ValueError(f"unrecognised YOLO output shape {shape}")


@dataclass(frozen=True)
class ExportEntry:
    file: str
    format: Format
    imgsz: int
    quantize: str | None
    input_shape: list[int]
    output_shape: list[int]
    layout: Layout
    box_units: BoxUnits  # measured: pixels of the letterboxed input, or 0–1 of it
    names: dict[int, str]
    sha256: str


def box_units(coord_max: float) -> BoxUnits:
    """Units of a model's box coordinates, from the largest coordinate it output."""
    if not coord_max >= 0:  # also rejects NaN
        raise ValueError(f"box coordinate max {coord_max} is not a non-negative number")
    return "normalized" if coord_max <= _NORMALIZED_MAX else "pixels"


def require_float32_io(in_dtype, out_dtype, name: str) -> None:
    """The decoders feed and read float32; a quantised I/O tensor would be misread silently."""
    import numpy as np

    for which, dt in (("input", in_dtype), ("output", out_dtype)):
        if np.dtype(dt) != np.float32:
            raise ValueError(f"{name}: {which} tensor is {np.dtype(dt)}, decoders need float32")


def check_head_matches_names(output_shape: list[int], layout: Layout, names: dict[int, str]) -> None:
    """A raw head carries 4 box rows plus one score row per class in ``names``."""
    if layout == "raw" and output_shape[1] != 4 + len(names):
        raise ValueError(
            f"raw head has {output_shape[1]} rows, expected 4 + {len(names)} classes"
        )


def _coord_max(output, layout: Layout) -> float:
    import numpy as np

    y = np.asarray(output)[0]
    coords = y[:4] if layout == "raw" else y[:, :4]
    return float(np.abs(coords).max())


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _single(kind: str, items: list, path: Path) -> object:
    if len(items) != 1:
        raise ValueError(f"{path.name}: expected 1 {kind} tensor, found {len(items)}")
    return items[0]


def read_onnx_shapes(path: Path) -> tuple[list[int], list[int]]:
    """(input shape, output shape) of a single-input, single-output float32 ONNX model."""
    sess = _onnx_session(path)
    inp = _single("input", sess.get_inputs(), path)
    out = _single("output", sess.get_outputs(), path)
    dims = [*inp.shape, *out.shape]
    if not all(isinstance(d, int) for d in dims):
        raise ValueError(f"{path.name}: dynamic dimension in {inp.shape} / {out.shape}")
    if inp.type != "tensor(float)" or out.type != "tensor(float)":
        raise ValueError(f"{path.name}: I/O is {inp.type} / {out.type}, decoders need float32")
    return list(inp.shape), list(out.shape)


def _onnx_session(path: Path):
    import onnxruntime as ort

    return ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])


def _gray(shape: list[int]):
    import numpy as np

    return np.full(shape, 114 / 255, dtype=np.float32)  # the letterbox pad colour


def run_onnx(path: Path, x):
    sess = _onnx_session(path)
    return sess.run(None, {sess.get_inputs()[0].name: x})[0]


def run_tflite(path: Path, x):
    from ai_edge_litert.interpreter import Interpreter

    interp = Interpreter(model_path=str(path))
    interp.allocate_tensors()
    interp.set_tensor(interp.get_input_details()[0]["index"], x)
    interp.invoke()
    return interp.get_tensor(interp.get_output_details()[0]["index"])


def measure_box_units(path: Path, fmt: Format, layout: Layout, input_shape: list[int]) -> BoxUnits:
    """Run the file once on a gray frame and read the units off its box coordinates."""
    run = run_onnx if fmt == "onnx" else run_tflite
    return box_units(_coord_max(run(path, _gray(input_shape)), layout))


def read_tflite_shapes(path: Path) -> tuple[list[int], list[int]]:
    """(input shape, output shape) of a single-input, single-output float32 LiteRT model."""
    from ai_edge_litert.interpreter import Interpreter

    interp = Interpreter(model_path=str(path))
    inp = _single("input", interp.get_input_details(), path)
    out = _single("output", interp.get_output_details(), path)
    require_float32_io(inp["dtype"], out["dtype"], path.name)
    return [int(d) for d in inp["shape"]], [int(d) for d in out["shape"]]


def write_manifest(entries: list[ExportEntry], out: Path) -> None:
    data = {"entries": [asdict(e) for e in sorted(entries, key=lambda e: e.file)]}
    out.write_text(json.dumps(data, indent=2) + "\n")


def read_manifest(path: Path) -> list[ExportEntry]:
    raw = json.loads(path.read_text())
    return [
        ExportEntry(**{**e, "names": {int(k): v for k, v in e["names"].items()}})
        for e in raw["entries"]
    ]


def _dims(shape: list[int]) -> str:
    return "×".join(str(d) for d in shape)


def render_exports_md(manifests: dict[str, list[ExportEntry]]) -> str:
    """EXPORTS.md: one table per export tag, generated from the manifests (never hand-edited)."""
    lines = [
        "# Exports",
        "",
        "Generated by `scripts/export_models.py` from `exports/<tag>/manifest.json`. Do not edit.",
        "Every shape is read back from the exported file. Inputs are NCHW float32 RGB 0–1.",
        "`end2end`: `(1, N, 6)` rows `[x1, y1, x2, y2, score, class]`; needs no NMS.",
        "`raw`: `(1, 4 + nc, A)` rows cx, cy, w, h, then one score per class (already sigmoided),",
        "per anchor; needs class-wise NMS.",
        "`box units` (measured from each file): `pixels` of the letterboxed input, or `normalized`",
        "0–1 of it (multiply by imgsz before unmapping the letterbox).",
    ]
    for tag in sorted(manifests):
        lines += [
            "",
            f"## {tag}",
            "",
            "| file | format | imgsz | quantize | input shape | output shape | layout | box units |",
            "|---|---|---|---|---|---|---|---|",
        ]
        for e in sorted(manifests[tag], key=lambda e: e.file):
            q = e.quantize or "fp32"
            lines.append(
                f"| {e.file} | {e.format} | {e.imgsz} | {q} | {_dims(e.input_shape)} "
                f"| {_dims(e.output_shape)} | {e.layout} | {e.box_units} |"
            )
    return "\n".join(lines) + "\n"
