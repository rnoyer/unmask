"""Export YOLO weights to ONNX and LiteRT at several input sizes, and record the real shapes.

    uv run python scripts/export_models.py --weights yolo26n.pt --tag probe \
        --imgsz 320 416 --calib coco8.yaml

Per imgsz: ONNX FP32 (nms=False), LiteRT FP32, LiteRT w8a32 (dynamic INT8), LiteRT static INT8
(calibrated on --calib). Files land in exports/<tag>/ as <tag>-<imgsz>[-<quant>].<ext>, with
exports/<tag>/manifest.json. EXPORTS.md is regenerated from every exports/*/manifest.json.
"""

from __future__ import annotations

import argparse
import shutil
from dataclasses import dataclass
from pathlib import Path

from ultralytics import YOLO

from unmask_ml.exports import (
    ExportEntry,
    check_head_matches_names,
    classify_layout,
    measure_box_units,
    read_manifest,
    read_onnx_shapes,
    read_tflite_shapes,
    render_exports_md,
    sha256_file,
    write_manifest,
)

ML_DIR = Path(__file__).resolve().parent.parent


@dataclass(frozen=True)
class Variant:
    format: str  # Ultralytics export format
    quantize: int | str | None  # Ultralytics quantize argument
    label: str | None  # manifest quantize value and file-name suffix; None = FP32
    calibrated: bool = False


# ONNX always nms=False (end-to-end head). LiteRT takes no nms argument at all.
VARIANTS = [
    Variant("onnx", None, None),
    Variant("litert", None, None),
    Variant("litert", "w8a32", "w8a32"),
    Variant("litert", 8, "int8", calibrated=True),
]


def export_one(weights: str, v: Variant, imgsz: int, calib: str, out_dir: Path, tag: str):
    model = YOLO(weights)
    kwargs: dict = {"format": v.format, "imgsz": imgsz, "device": "cpu"}
    if v.format == "onnx":
        kwargs["nms"] = False
    if v.quantize is not None:
        kwargs["quantize"] = v.quantize
    if v.calibrated:
        kwargs["data"] = calib
    produced = Path(model.export(**kwargs))

    ext = ".onnx" if v.format == "onnx" else ".tflite"
    name = f"{tag}-{imgsz}{'-' + v.label if v.label else ''}{ext}"
    dest = out_dir / name
    shutil.move(produced, dest)

    read = read_onnx_shapes if v.format == "onnx" else read_tflite_shapes
    in_shape, out_shape = read(dest)
    fmt = "onnx" if v.format == "onnx" else "litert"
    layout = classify_layout(tuple(out_shape))
    names = {int(k): str(n) for k, n in model.names.items()}
    check_head_matches_names(out_shape, layout, names)
    return ExportEntry(
        file=name,
        format=fmt,
        imgsz=imgsz,
        quantize=v.label,
        input_shape=in_shape,
        output_shape=out_shape,
        layout=layout,
        box_units=measure_box_units(dest, fmt, layout, in_shape),
        names=names,
        sha256=sha256_file(dest),
    )


def regenerate_exports_md(exports_root: Path, md_path: Path) -> None:
    manifests = {p.parent.name: read_manifest(p) for p in exports_root.glob("*/manifest.json")}
    md_path.write_text(render_exports_md(manifests))


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--weights", required=True)
    ap.add_argument("--tag", required=True)
    ap.add_argument("--imgsz", type=int, nargs="+", required=True)
    ap.add_argument("--calib", required=True, help="dataset yaml for static INT8 calibration")
    args = ap.parse_args()

    exports_root = ML_DIR / "exports"
    out_dir = exports_root / args.tag
    out_dir.mkdir(parents=True, exist_ok=True)

    entries = [
        export_one(args.weights, v, imgsz, args.calib, out_dir, args.tag)
        for imgsz in args.imgsz
        for v in VARIANTS
    ]
    write_manifest(entries, out_dir / "manifest.json")
    regenerate_exports_md(exports_root, ML_DIR / "EXPORTS.md")
    for e in sorted(entries, key=lambda e: e.file):
        print(f"{e.file}: in {e.input_shape} out {e.output_shape} → {e.layout}")


if __name__ == "__main__":
    main()
