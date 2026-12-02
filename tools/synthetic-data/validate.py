"""Does the synthetic data behave like the real bench? python validate.py <dataset dir> <python with muscriptor> <models.json> <engine>

Runs a whole-mix engine (the bench's scripts/transcribe_engine.py) on every mix of the dataset and scores it against the
known notes with mir_eval: note onsets within 50 ms and a quarter tone, per class (bass, other pitched, drums = onsets only).
A crude check, not the bench score: it only says whether the synthetic pieces are as hard as the real ones.
"""
from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

import mir_eval
import numpy as np

SCRIPT = Path(__file__).resolve().parents[1] / "transcription-bench" / "scripts" / "transcribe_engine.py"


def klass(name: str) -> str:
    n = name.lower()
    return "drums" if "drum" in n else "bass" if "bass" in n else "other"


def arrays(rows: list[list[float]]) -> tuple[np.ndarray, np.ndarray]:
    a = np.array(rows, dtype=float).reshape(-1, 4)
    return a[:, :2], 440.0 * 2 ** ((a[:, 2] - 69) / 12)


def f1(ref_rows: list, est_rows: list, drums: bool) -> float:
    if not ref_rows and not est_rows:
        return float("nan")
    if not ref_rows or not est_rows:
        return 0.0
    ri, rp = arrays(ref_rows)
    ei, ep = arrays(est_rows)
    if drums:
        return float(mir_eval.onset.f_measure(np.sort(ri[:, 0]), np.sort(ei[:, 0]), window=0.05)[0])
    return float(mir_eval.transcription.precision_recall_f1_overlap(ri, rp, ei, ep, onset_tolerance=0.05, offset_ratio=None)[2])


def main(dataset: str, python: str, models: str, engine: str) -> int:
    root = Path(dataset)
    scores: dict[str, list[float]] = {"bass": [], "other": [], "drums": []}
    for d in sorted(p for p in root.iterdir() if (p / "mix.wav").exists()):
        raw = d / f"engine-{engine}_raw.json"
        if not raw.exists():
            subprocess.run([python, str(SCRIPT), models, engine, str(d / "mix.wav"), str(raw)], check=True)
        est = json.loads(raw.read_text(encoding="utf-8"))["instruments"]
        ref = json.loads((d / "notes.json").read_text(encoding="utf-8"))
        for c in scores:
            r = [n for k, v in ref.items() if klass(k) == c for n in v]
            e = [n for k, v in est.items() if klass(k) == c for n in v]
            s = f1(r, e, c == "drums")
            if s == s:
                scores[c].append(s)
        print(d.name, {c: round(v[-1] * 100, 1) for c, v in scores.items() if v}, flush=True)
    out = {c: round(float(np.mean(v)) * 100, 1) for c, v in scores.items() if v}
    out["multi_instrument"] = round(float(np.mean(list(out.values()))), 1)
    print("media:", out)
    (root / f"validation-{engine}.json").write_text(json.dumps(out), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(*sys.argv[1:5]))
