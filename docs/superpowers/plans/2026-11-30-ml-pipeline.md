# Unmask ML Pipeline: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fine-tune YOLO26n to detect `person` and `trash_bag` from a first-floor, high-angle viewpoint, and export it for Android (LiteRT `.tflite`) and the browser (ONNX).

**Architecture:** A uv-managed Python project in `ml/`. It downloads public datasets, then remaps and curates them into one YOLO dataset with a held-out high-angle test split. It trains with Ultralytics on the RTX 3050 Ti (4 GB), evaluates per class, and exports with a manifest. Every exported file's real input and output shapes are read back from the file and recorded, so the Kotlin and TypeScript decoders never guess.

**Tech Stack:** Python 3.12 (uv), Ultralytics 8.4.222, PyTorch 2.14.1+cu130, litert-torch, onnxruntime, FiftyOne, roboflow, pytest.

**Spec:** `docs/architecture.md` §6.5. **Feature map:** `docs/features/feature-map.md` (feature "Model training").

**Plan sequence (plan 4 of 4):**
- **Run Tasks 1–2 first, before plan 1 Task 3 and plan 2 Task 3 (S2).** They produce the export probe those tasks rely on.
- Tasks 3–8 can run any time after that.

## Global Constraints

- Every command runs from `ml/` with `uv run …`. Python is pinned to **3.12** with `uv python pin 3.12`.
- Pinned versions, verified 2026-11-30:

  | Package | Version | Notes |
  |---|---|---|
  | ultralytics | 8.4.222 | |
  | torch | 2.14.1+cu130 | `litert-torch 0.10.0` requires `torch<2.15`. Driver 580 = CUDA 13.0, and torch 2.14.1 has cp312 cu130 wheels. |
  | torchvision | 0.29.1+cu130 | |
  | litert-torch | 0.10.0 | Pulls `ai-edge-litert>=2.3.0,<2.4`; 2.3.0 has cp312 wheels. |
  | onnx | 1.23.2 | |
  | onnxslim | 0.1.99 | |
  | onnxruntime | 1.32.0 | |
  | fiftyone | 1.22.1 | |
  | roboflow | 1.7.4 | |
  | pytest | — | |

  torch and torchvision come from the explicit uv index `https://download.pytorch.org/whl/cu130`. Pre-install every exporter dependency, so Ultralytics never auto-installs packages at export time.
- **Classes, fixed across the whole project:** `0 = person`, `1 = trash_bag`.
- **Exports:**
  - ONNX always with `nms=False`. The default `nms=None` gives the raw `(1, 84, 8400)` head.
  - LiteRT has no `nms` argument. Its variants are `quantize` unset (FP32), `"w8a32"` (dynamic INT8, no calibration), and `8` (static INT8, needs `data`). There is no FP16 LiteRT export.
  - Ultralytics docs say LiteRT INT8 and `w8a16` fall back to the one-to-many (raw) head. Inputs are **NCHW** float32 RGB 0–1.
- **Git:** these paths are git-ignored: `ml/data/`, `ml/runs/`, `ml/exports/**` (except `manifest.json`), `ml/.env`, `*.pt`. These are committed: `ml/DATASETS.md`, `ml/EXPORTS.md`, `ml/REPORT.md`.
- **Licences:** the project is personal and non-commercial. Ultralytics is AGPL-3.0. Each dataset's licence is recorded in `ml/DATASETS.md`, with the verified facts below:
  - Open Images V7: annotations CC BY 4.0, images CC BY 2.0.
  - MOT17 / MOT20: CC BY-NC-SA 3.0.
  - VisDrone: the GitHub repo has no licence file. Record it as "academic use (VisDrone site)".
  - Roboflow Universe: listed per dataset. It must be confirmed on the page in Task 4.
- **High-angle sequences:** MOT17-04 is "Pedestrian street at night, elevated viewpoint". MOT20-03 is "People leaving entrance of stadium by night time, elevated viewpoint". Both are training sequences.
- **Every task:** `uv run pytest -m "not slow"` passes, and `uv run ruff check` is clean (ruff is added in Task 1).

## Review Focus

1. **Export layout differs from the docs** (for example, the LiteRT FP32 export is raw rather than end-to-end). The manifest records the real shape and layout, so the decoders pick the right path. Test: Task 2 (`test_classify_layout`), plus a slow test reading the real files.
2. **A source class map silently drops or mislabels a class** (for example, a Roboflow dataset whose class is "garbage" rather than "bag"). Curation fails loudly on any class id missing from that source's map, unless the map sets it to `null` explicitly. Test: Task 3 (`test_remap_unknown_class_raises`).
3. **Near-duplicate video frames leak between train and test** (MOT sequences). The split is temporal per sequence, and frames are subsampled. Test: Task 5 (`test_mot_temporal_split_no_overlap`).
4. **Tiny VisDrone people** that never look like our viewpoint. Boxes under 16 px at train size are dropped, and images left empty are dropped. Test: Task 3 (`test_visdrone_min_box`).
5. **The export doesn't match the trained `.pt`** (a quantisation or export bug). The parity test compares export and `.pt` detections on 5 test images. Test: Task 8 (`test_export_parity`, slow).

---

### Task 1: Python project, GPU check, lint

**Files:**
- Create: `ml/pyproject.toml`, `ml/.python-version` (via `uv python pin`), `ml/unmask_ml/__init__.py`, `ml/tests/test_smoke.py`
- Create: `ml/DATASETS.md` (licence table skeleton, one row per source in Task 3's `datasets.yaml`)
- Modify: `.gitignore` (the ml paths above)

**Interfaces:**
- Produces: the package `unmask_ml`; the pytest marker `slow` (registered in `pyproject.toml`); the command convention `uv run …`.

- [x] **Step 1: Create the project.** Run `cd ml && uv init --package --name unmask-ml --no-readme . && uv python pin 3.12`. Then add the `[tool.uv]` index:
  ```toml
  [[tool.uv.index]]
  name = "pytorch-cu130"
  url = "https://download.pytorch.org/whl/cu130"
  explicit = true
  [tool.uv.sources]
  torch = { index = "pytorch-cu130" }
  torchvision = { index = "pytorch-cu130" }
  ```
- [x] **Step 2: Add the pinned deps** (Global Constraints table) with `uv add …`, and the dev deps with `uv add --dev pytest ruff`. Register the marker `slow: needs GPU, network or exported files`.
- [x] **Step 3: Write `tests/test_smoke.py`:**
  ```python
  import pytest
  @pytest.mark.slow
  def test_cuda_available():
      import torch
      assert torch.cuda.is_available()
      assert "3050" in torch.cuda.get_device_name(0)
  def test_ultralytics_version():
      import ultralytics
      assert ultralytics.__version__ == "8.4.222"
  ```
- [x] **Step 4: Run** `uv sync && uv run pytest -v`. Expected: 2 passed. If `test_cuda_available` fails, run `nvidia-smi` and `uv run python -c "import torch; print(torch.version.cuda)"`, and report it as BLOCKED with that output. Do not switch the CUDA build silently.
- [x] **Step 5: Run** `uv run ruff check`. Expected: clean.
- [x] **Step 6: Commit** with `git add ml .gitignore && git commit -m "feat(ml): uv project with pinned CUDA torch and ultralytics"`

---

### Task 2: Export probe (pretrained weights): real shapes and the manifest

This produces the first `.tflite` and `.onnx` files. Plan 2 S2 benchmarks them, and their manifest confirms the output layouts the decoders handle.

**Files:**
- Create: `ml/unmask_ml/exports.py`, `ml/scripts/export_models.py`
- Create: `ml/tests/test_exports_unit.py`, `ml/tests/test_exports_files.py`
- Create: `ml/EXPORTS.md`, written from the manifest by the script

**Interfaces:**
- Produces:
  ```python
  Layout = Literal["end2end", "raw"]
  def classify_layout(output_shape: tuple[int, ...]) -> Layout
      # (1, N, 6) → "end2end"; (1, 4+nc, A) with A > 6 → "raw"; else ValueError
  @dataclass class ExportEntry: file: str; format: Literal["onnx","litert"]; imgsz: int;
      quantize: str | None; input_shape: list[int]; output_shape: list[int]; layout: Layout;
      names: dict[int, str]; sha256: str
  def read_onnx_shapes(path: Path) -> tuple[list[int], list[int]]   # via onnxruntime.InferenceSession
  def read_tflite_shapes(path: Path) -> tuple[list[int], list[int]] # via ai_edge_litert.interpreter.Interpreter
  def write_manifest(entries: list[ExportEntry], out: Path) -> None  # JSON, sorted by file
  ```
- CLI: `uv run python scripts/export_models.py --weights <pt> --tag <name> --imgsz 320 416 --calib <data.yaml>`. It writes into `exports/<tag>/` and `exports/<tag>/manifest.json`.
- Matrix per imgsz: ONNX FP32 `nms=False`; LiteRT FP32; LiteRT `w8a32`; LiteRT `quantize=8` with `data=<calib>`.

- [x] **Step 1: Write failing unit tests.**
  - `test_classify_layout`: `(1,300,6)` → `"end2end"`; `(1,6,3549)` → `"raw"` (2 classes, imgsz 416); `(1,84,8400)` → `"raw"`; `(1,300)` raises `ValueError`.
  - `test_manifest_roundtrip`: write 2 entries, read the JSON back, and check the entries are equal and sorted by `file`.
- [x] **Step 2: Run** `uv run pytest tests/test_exports_unit.py -v`. Expected: FAIL (import error).
- [x] **Step 3: Implement `unmask_ml/exports.py`.** Before relying on it, verify the import path `from ai_edge_litert.interpreter import Interpreter` with `uv run python -c "from ai_edge_litert.interpreter import Interpreter"`. If it fails, find the class in the installed `ai_edge_litert` package (`uv run python -c "import ai_edge_litert, pkgutil; print([m.name for m in pkgutil.iter_modules(ai_edge_litert.__path__)])"`), use that, and note it in the report.
- [x] **Step 4: Run** the unit tests. Expected: PASS.
- [x] **Step 5: Implement `scripts/export_models.py`** for the matrix above. LiteRT export runs on CPU (`device="cpu"`).
- [x] **Step 6: Run the probe** with `uv run python scripts/export_models.py --weights yolo26n.pt --tag probe --imgsz 320 416 --calib coco8.yaml`. Expected: 8 files plus `exports/probe/manifest.json`. Ultralytics downloads `yolo26n.pt` and `coco8` on first use.
- [x] **Step 7: Write the slow test `test_exports_files.py::test_probe_detects_person`.** For each manifest entry, run it on `ultralytics/assets/bus.jpg` through `YOLO(<file>)` (Ultralytics loads `.onnx` and `.tflite`). Assert at least one class-0 box with conf ≥ 0.5. Run it with `uv run pytest -m slow tests/test_exports_files.py -v`. Expected: PASS.
- [x] **Step 8: Write `EXPORTS.md`.** It is generated: a table of file, imgsz, quantize, input shape, output shape and layout.
- [x] **Step 9: Copy the probe files to `docs/spikes/S2.md`.** Under "Inputs", list the `.tflite` file names and their layouts.
- [x] **Step 10: Commit** with `git add ml/unmask_ml ml/scripts ml/tests ml/EXPORTS.md ml/exports/probe/manifest.json docs/spikes/S2.md && git commit -m "feat(ml): export probe with recorded real shapes"`

---

### Task 3: Label remapping and filters (pure)

**Files:**
- Create: `ml/unmask_ml/labels.py`, `ml/datasets.yaml`
- Test: `ml/tests/test_labels.py`

**Interfaces:**
- Produces:
  ```python
  ClassMap = dict[int, int | None]   # source class id → 0/1, or None = drop explicitly
  def remap_yolo_lines(lines: list[str], class_map: ClassMap) -> list[str]
      # "c cx cy w h" → mapped; None → removed; id missing from map → KeyError(naming the id)
  def keep_box(h_norm: float, imgsz: int, min_px: int = 16) -> bool       # h_norm * imgsz >= min_px
  def mot_gt_to_yolo(rows: list[str], img_w: int, img_h: int,
                     keep_classes: frozenset[int] = frozenset({1, 7}),
                     min_visibility: float = 0.3) -> dict[int, list[str]]
      # MOT gt row: frame,id,x,y,w,h,flag,class,visibility; keep flag==1, class∈keep, vis>=min.
      # Output: frame → ["0 cx cy w h", …] (class 0 = person), boxes clipped to the image
  def subsample(frames: list[int], every: int = 10) -> list[int]          # frames where (f-1) % every == 0
  ```
- `datasets.yaml` holds one entry per source: `name`, `kind` (`roboflow|openimages|coco|visdrone|mot`), `enabled`, `class_map`, plus source-specific keys:
  - `roboflow`: `workspace`, `project`, `version`. The user fills these in during Task 4.
  - `openimages`: `classes: ["Plastic bag"]`, `max_samples: 3000`.
  - `coco`: `classes: ["person"]`, `max_train: 3000`, `max_val: 500`.
  - `visdrone`: class map `{0: 0, 1: 0, 2..9: null}`.
  - `mot`: `sequences: ["MOT17-04-FRCNN", "MOT20-03"]`, `every: 10`.

- [ ] **Step 1: Write failing tests:**
  - `test_remap_maps_and_drops`: `["0 .5 .5 .1 .1", "3 .2 .2 .1 .1"]` with `{0: 1, 3: None}` gives `["1 .5 .5 .1 .1"]`.
  - `test_remap_unknown_class_raises`: id 4 with no map entry raises `KeyError`.
  - `test_visdrone_min_box`: `keep_box(16/416, 416)` is True; `keep_box(15/416, 416)` is False.
  - `test_mot_row_parsing`: given the rows `"1,1,100,200,50,100,1,1,0.9"`, `"1,2,0,0,10,10,0,1,1.0"` (flag 0), `"1,3,0,0,10,10,1,3,1.0"` (car) and `"2,1,100,200,50,100,1,7,0.2"` (low visibility), at 1920×1080 the result is `{1: ["0 0.065104 0.231481 0.026042 0.092593"]}`. Values are 6 decimals.
  - `test_mot_clips_box`: a box at x=1900, w=100, img_w=1920 is clipped to the image edge.
  - `test_subsample`: `subsample(list(range(1, 31)), 10)` is `[1, 11, 21]`.
- [ ] **Step 2: Run** `uv run pytest tests/test_labels.py -v`. Expected: FAIL.
- [ ] **Step 3: Implement `labels.py`** and write `datasets.yaml`, with Roboflow fields `null` and `enabled: false` until Task 4.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** with `git commit -am "feat(ml): label remapping, MOT parsing, box filters"` (after `git add` of the new files).

---

### Task 4: Download scripts and dataset licences

**Files:**
- Create: `ml/scripts/fetch.py` (one subcommand per kind), `ml/unmask_ml/sources.py`
- Modify: `ml/datasets.yaml` (Roboflow entries), `ml/DATASETS.md`
- Test: `ml/tests/test_sources.py`

**Interfaces:**
- Produces: raw data under `data/raw/<name>/`, laid out per kind:
  - `roboflow`: the Roboflow YOLO export via `version.download("yolov8", location=...)`.
  - FiftyOne kinds: exported with `fo.types.YOLOv5Dataset`.
  - `visdrone`: the Ultralytics `VisDrone.yaml` conversion.
  - `mot`: unzipped `MOT17/train/<seq>/` and `MOT20/train/<seq>/`.
- Also produces `def suggest_class_map(names: dict[int, str]) -> ClassMap`, which matches `bag|garbage|trash|rubbish` → 1, `person|pedestrian|people` → 0, and anything else → None.
- URLs (verified):
  - `https://motchallenge.net/data/MOT17.zip` (5.5 GB) and `https://motchallenge.net/data/MOT20.zip` (5.0 GB).
  - VisDrone through Ultralytics' `ASSETS_URL` zips, as in its `VisDrone.yaml` (`VisDrone2019-DET-{train,val}.zip`).
  - Open Images and COCO through `fiftyone.zoo.load_zoo_dataset("open-images-v7" | "coco-2017", split=…, label_types=["detections"], classes=…, max_samples=…)`.

- [ ] **Step 1: Write failing tests:**
  - `test_suggest_class_map`: `{0:"garbage bag", 1:"bottle", 2:"Person"}` gives `{0:1, 1:None, 2:0}`.
  - `test_fetch_cli_lists_sources`: `fetch.py --list` prints every `enabled` source name from `datasets.yaml`.
- [ ] **Step 2: Run** `uv run pytest tests/test_sources.py -v`. Expected: FAIL.
- [ ] **Step 3: Implement `sources.py` and `fetch.py`.** The Roboflow key is read from `ml/.env` (`ROBOFLOW_API_KEY`); if it's missing, exit with a clear message. Each subcommand skips a source whose `data/raw/<name>/.done` marker exists.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: USER STEP, choose the Roboflow bag dataset(s).** Roboflow pages can't be fetched automatically, so the user:
  1. Creates a free Roboflow account, and puts `ROBOFLOW_API_KEY=…` in `ml/.env`.
  2. Opens `https://universe.roboflow.com/research-txzhb/garbage-bag` and searches Universe for other "garbage bag" / "trash bag" detection sets.
  3. Writes workspace, project, version, licence and image count for each chosen set into `datasets.yaml` and `DATASETS.md`. Only CC BY 4.0, public-domain or similarly permissive sets.

  The implementer pauses here with status NEEDS_CONTEXT if no set has been recorded yet.
- [ ] **Step 6: Run** `uv run python scripts/fetch.py all`. For each Roboflow set, run `uv run python scripts/fetch.py roboflow --show-classes`, which prints `suggest_class_map` from that set's `data.yaml`. Copy the confirmed map into `datasets.yaml`.
- [ ] **Step 7: Fill `DATASETS.md`** for every source: name, URL, licence (exact wording), image count actually downloaded, and class map.
- [ ] **Step 8: Commit** with `git add ml/scripts ml/unmask_ml ml/tests ml/datasets.yaml ml/DATASETS.md && git commit -m "feat(ml): dataset fetchers and licence record"`

---

### Task 5: Curation into one dataset with a high-angle test split

**Files:**
- Create: `ml/unmask_ml/curate.py`, `ml/scripts/curate.py`
- Test: `ml/tests/test_curate.py`

**Interfaces:**
- Consumes: `remap_yolo_lines`, `keep_box`, `mot_gt_to_yolo`, `subsample`, and `datasets.yaml`.
- Produces:
  - `data/curated/{images,labels}/{train,val,test}/`
  - `data/unmask.yaml`, with `path` set to the absolute curated dir and `names: {0: person, 1: trash_bag}`
  - `data/curated/preview/<source>.jpg`: a 6×6 contact sheet with boxes drawn
  - `data/curated/stats.json`: images and boxes per source, split and class
  ```python
  Split = Literal["train", "val", "test"]
  def assign_split(source: str, item_key: str, frame: int | None, source_split: str | None) -> Split
  def is_duplicate(path: Path, seen: set[str]) -> bool     # sha1 of bytes
  ```
  Split rules, in order:
  1. MOT17-04 frames > 900 → test; MOT20-03 frames > 2000 → test. This split is temporal.
  2. VisDrone val and COCO val → test.
  3. A Roboflow set's `test` (or `valid` when there is no `test`) → test.
  4. Otherwise val if `int(sha1(item_key), 16) % 10 == 0`, else train. This is deterministic and needs no RNG.

- [ ] **Step 1: Write failing tests:**
  - `test_mot_temporal_split_no_overlap`: frames 1–1050 of MOT17-04 put every test frame above 900 and every train/val frame at or below 900.
  - `test_val_assignment_deterministic`: the same key twice gives the same split, and about 10% of 1000 synthetic keys land in val (±3%).
  - `test_duplicate_detection`: two identical files are flagged on the second sighting.
  - `test_yaml_names`: the written `unmask.yaml` has `names == {0: "person", 1: "trash_bag"}`.
- [ ] **Step 2: Run** `uv run pytest tests/test_curate.py -v`. Expected: FAIL.
- [ ] **Step 3: Implement** `curate.py` and the script. Images are copied as-is, not resized.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Run** `uv run python scripts/curate.py`. Expected: the curated tree, `stats.json`, and the preview sheets.
- [ ] **Step 6: USER STEP, review the contact sheets.** Look especially at Open Images "Plastic bag": shopping bags are not bin bags. Set `enabled: false` for any source that doesn't fit, re-run Step 5, and record the decision in `DATASETS.md`.
- [ ] **Step 7: Commit** with `git add ml && git commit -m "feat(ml): curation with temporal high-angle test split"`

---

### Task 6: Training

**Files:**
- Create: `ml/scripts/train.py`
- Test: `ml/tests/test_train_args.py`

**Interfaces:**
- Produces: `runs/unmask-416/weights/best.pt` and `runs/unmask-416/results.csv`.
  ```python
  def train_args(data: Path, smoke: bool) -> dict   # kwargs for YOLO.train
  ```
  Full run: `data=str(data), imgsz=416, epochs=100, patience=20, batch=0.7, amp=True, workers=4, seed=0, deterministic=True, project="runs", name="unmask-416", exist_ok=True`. Here `batch=0.7` is a fraction of GPU memory (Ultralytics AutoBatch).
  Smoke run: the same with `epochs=1, fraction=0.02, name="smoke"`.

- [ ] **Step 1: Write a failing test.** `test_train_args` asserts the exact full and smoke dicts above.
- [ ] **Step 2: Run** it. Expected: FAIL. Then implement, and run again. Expected: PASS.
- [ ] **Step 3: Run the smoke training** with `uv run python scripts/train.py --smoke`. Expected: it finishes without CUDA OOM, and `runs/smoke/weights/best.pt` exists. On OOM, lower to `batch=0.5`, write the change into `train_args` and its test, and note it.
- [ ] **Step 4: Run the full training** in the background: `uv run python scripts/train.py`. Expected: `runs/unmask-416/weights/best.pt`.
- [ ] **Step 5: Commit** with `git add ml/scripts/train.py ml/tests/test_train_args.py && git commit -m "feat(ml): training script"`

---

### Task 7: Evaluation report

**Files:**
- Create: `ml/scripts/evaluate.py`, `ml/REPORT.md` (generated)
- Test: `ml/tests/test_report.py`

**Interfaces:**
- Produces: `def render_report(rows: list[dict]) -> str`. It renders a Markdown table with the columns `model | class | images | instances | P | R | mAP50 | mAP50-95`, with numbers to 3 decimals.
- The script runs `YOLO(w).val(data="data/unmask.yaml", split="test", imgsz=416)` for two models:
  - `runs/unmask-416/weights/best.pt`
  - pretrained `yolo26n.pt`, on the `person` class only (its class 0 is also person)

  It writes `REPORT.md` with both, plus the date and the dataset `stats.json` summary.

- [ ] **Step 1: Write a failing test.** `test_render_report` turns two rows into exactly the expected Markdown string (fixed in the test).
- [ ] **Step 2: Run** it. Expected: FAIL. Then implement, and run again. Expected: PASS.
- [ ] **Step 3: Run** `uv run python scripts/evaluate.py`. Expected: `REPORT.md` is written.
- [ ] **Step 4: USER STEP.** Read the trash_bag mAP50. The plan sets no threshold. If it is weak, the follow-up (more bag data, own footage) is recorded as a new feature-map row and nothing is changed here.
- [ ] **Step 5: Commit** with `git add ml/scripts/evaluate.py ml/tests/test_report.py ml/REPORT.md && git commit -m "feat(ml): evaluation report on the high-angle test split"`

---

### Task 8: Export the trained model, check parity, publish to the apps

**Files:**
- Create: `ml/scripts/publish_models.py`
- Modify: `ml/tests/test_exports_files.py` (add the parity test), `ml/EXPORTS.md`, `.gitignore`
- Test: `ml/tests/test_publish.py`

**Interfaces:**
- Consumes: `export_models.py` from Task 2.
- Produces:
  - `exports/unmask/*` plus its manifest.
  - Published files:
    - `modules/unmask-pipeline/android/src/main/assets/models/unmask-<imgsz>-<fp32|w8a32|int8>.tflite`
    - `modules/unmask-pipeline/android/src/main/assets/models/manifest.json`
    - `public/models/unmask-416.onnx`
    - `public/models/manifest.json`

    All of these are git-ignored. Plan 2 Task 1 creates the module directory; if it is missing, `publish_models.py` exits with a clear message.
  - `def published_name(entry: ExportEntry) -> str`. For example, an entry with imgsz=416, quantize="w8a32" gives `"unmask-416-w8a32.tflite"`, and the ONNX FP32 entry gives `"unmask-416.onnx"`.

- [ ] **Step 1: Write a failing test.** `test_published_name` covers the 4 quantize cases and ONNX.
- [ ] **Step 2: Run** it. Expected: FAIL. Then implement `publish_models.py`, and run again. Expected: PASS.
- [ ] **Step 3: Export** with `uv run python scripts/export_models.py --weights runs/unmask-416/weights/best.pt --tag unmask --imgsz 320 416 --calib data/unmask.yaml`.
- [ ] **Step 4: Write the slow test `test_export_parity`.** For the first 5 test-split images, run `best.pt` and each export through `YOLO(...)` at conf 0.5. Assert the same number of boxes per class, with each `.pt` box matched by an export box at IoU ≥ 0.9.
  - INT8 entries: count tolerance ±1 and IoU ≥ 0.8.
  - Run: `uv run pytest -m slow tests/test_exports_files.py -v`. Expected: PASS.
- [ ] **Step 5: Publish** with `uv run python scripts/publish_models.py`, then regenerate `EXPORTS.md`.
- [ ] **Step 6:** Update the feature map ("Model training" → done) and `docs/architecture.md` §6.5 if anything differs from it.
- [ ] **Step 7: Commit** with `git add ml .gitignore docs && git commit -m "feat(ml): export trained model, parity test, publish to apps"`
