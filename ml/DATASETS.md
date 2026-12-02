# Datasets and licences

Unmask is a personal, non-commercial project. Ultralytics is AGPL-3.0.
One row per source in `datasets.yaml`. Image counts and class maps are filled in by plan Task 4
(after download) and Task 5 (curation decisions).

Classes, fixed project-wide: `0 = person`, `1 = trash_bag`.

| Source | Kind | URL | Licence | Images downloaded | Class map | Notes |
|---|---|---|---|---|---|---|
| Roboflow bag set(s) | roboflow | _chosen in Task 4_ | _confirm on the Universe page_ | — | — | Only CC BY 4.0, public-domain or similarly permissive sets. |
| Open Images V7 "Plastic bag" | openimages | https://storage.googleapis.com/openimages/web/index.html | Annotations CC BY 4.0; images CC BY 2.0 | — | — | Check contact sheets: shopping bags are not bin bags. |
| COCO 2017 "person" | coco | https://cocodataset.org | Annotations CC BY 4.0; images under their Flickr licences (confirm in Task 4) | — | — | |
| VisDrone2019-DET | visdrone | https://github.com/VisDrone/VisDrone-Dataset | Academic use (VisDrone site); the GitHub repo has no licence file | — | `{0: 0, 1: 0, 2..9: null}` | Boxes < 16 px at train size dropped. |
| MOT17 (MOT17-04-FRCNN) | mot | https://motchallenge.net/data/MOT17/ | CC BY-NC-SA 3.0 | — | — | Elevated viewpoint, night street. Temporal test split (frames > 900). |
| MOT20 (MOT20-03) | mot | https://motchallenge.net/data/MOT20/ | CC BY-NC-SA 3.0 | — | — | Elevated viewpoint, stadium exit. Temporal test split (frames > 2000). |
