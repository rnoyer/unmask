import json

import pytest

from unmask_ml.exports import ExportEntry, classify_layout, read_manifest, write_manifest


def test_classify_layout():
    assert classify_layout((1, 300, 6)) == "end2end"
    assert classify_layout((1, 6, 3549)) == "raw"  # 2 classes, imgsz 416
    assert classify_layout((1, 84, 8400)) == "raw"
    with pytest.raises(ValueError):
        classify_layout((1, 300))


def _entry(file: str) -> ExportEntry:
    return ExportEntry(
        file=file,
        format="litert",
        imgsz=416,
        quantize="w8a32",
        input_shape=[1, 3, 416, 416],
        output_shape=[1, 84, 3549],
        layout="raw",
        names={0: "person", 1: "bicycle"},
        sha256="ab" * 32,
    )


def test_manifest_roundtrip(tmp_path):
    entries = [_entry("z.tflite"), _entry("a.onnx")]
    out = tmp_path / "manifest.json"
    write_manifest(entries, out)

    raw = json.loads(out.read_text())
    assert [e["file"] for e in raw["entries"]] == ["a.onnx", "z.tflite"]
    assert read_manifest(out) == sorted(entries, key=lambda e: e.file)


def test_render_exports_md():
    from unmask_ml.exports import render_exports_md

    a = _entry("probe-416-w8a32.tflite")
    b = ExportEntry(**{**a.__dict__, "file": "probe-416.onnx", "format": "onnx", "quantize": None,
                       "output_shape": [1, 300, 6], "layout": "end2end"})
    md = render_exports_md({"probe": [a, b]})
    assert md.splitlines()[0] == "# Exports"
    assert "## probe" in md
    assert "| file | format | imgsz | quantize | input shape | output shape | layout |" in md
    assert "| probe-416.onnx | onnx | 416 | fp32 | 1×3×416×416 | 1×300×6 | end2end |" in md
    assert "| probe-416-w8a32.tflite | litert | 416 | w8a32 | 1×3×416×416 | 1×84×3549 | raw |" in md
    assert md.index("probe-416-w8a32.tflite") < md.index("probe-416.onnx")  # sorted by file
