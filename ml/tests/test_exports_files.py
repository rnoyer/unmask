"""Slow tests on real exported files: run with `uv run pytest -m slow tests/test_exports_files.py`."""

from pathlib import Path

import pytest

from unmask_ml.exports import read_manifest

ML_DIR = Path(__file__).resolve().parent.parent
PROBE = ML_DIR / "exports" / "probe"


def _probe_entries():
    manifest = PROBE / "manifest.json"
    if not manifest.exists():
        return []
    return read_manifest(manifest)


@pytest.mark.slow
def test_probe_manifest_present():
    assert len(_probe_entries()) == 8


@pytest.mark.slow
@pytest.mark.parametrize("entry", _probe_entries(), ids=lambda e: e.file)
def test_probe_detects_person(entry):
    from ultralytics import YOLO
    from ultralytics.utils import ASSETS

    model = YOLO(str(PROBE / entry.file), task="detect")
    result = model.predict(ASSETS / "bus.jpg", imgsz=entry.imgsz, device="cpu", verbose=False)[0]
    persons = [
        float(c) for c, k in zip(result.boxes.conf, result.boxes.cls, strict=True) if int(k) == 0
    ]
    assert persons and max(persons) >= 0.5, f"{entry.file}: person confs {persons}"


@pytest.mark.slow
@pytest.mark.parametrize("entry", _probe_entries(), ids=lambda e: e.file)
def test_probe_box_units_match_raw_output(entry):
    """Decoders read the file directly, not through YOLO(); check the recorded units that way."""
    import numpy as np
    from PIL import Image
    from ultralytics.utils import ASSETS

    from unmask_ml.exports import run_onnx, run_tflite

    img = Image.open(ASSETS / "bus.jpg").convert("RGB").resize((entry.imgsz, entry.imgsz))
    x = (np.asarray(img, dtype=np.float32) / 255).transpose(2, 0, 1)[None].copy()
    y = (run_onnx if entry.format == "onnx" else run_tflite)(PROBE / entry.file, x)[0]
    if entry.layout == "raw":
        best = y[:, y[4:].max(axis=0).argmax()]  # most confident anchor
        coords, score = best[:4], best[4:].max()
    else:
        coords, score = y[0, :4], y[0, 4]
    assert score >= 0.5
    if entry.box_units == "normalized":
        assert coords.max() <= 1.5, f"{entry.file}: {coords}"
    else:
        assert coords.max() > 1.5 * 4, f"{entry.file}: {coords}"
