"""From network outputs (probabilities per frame) to notes in the bench layout, and a plain onset F1 for validation."""
from __future__ import annotations

from typing import Any

import numpy as np


def _peaks(p: np.ndarray, threshold: float, min_gap: int) -> list[int]:
    out: list[int] = []
    for t in range(len(p)):
        if p[t] >= threshold and (t == 0 or p[t] >= p[t - 1]) and (t == len(p) - 1 or p[t] > p[t + 1]):
            if not out or t - out[-1] >= min_gap:
                out.append(t)
            elif p[t] > p[out[-1]]:
                out[-1] = t
    return out


def decode(prob: dict[str, np.ndarray], cfg: dict[str, Any], fps: float, velocity: int = 90) -> dict[str, list[list[float]]]:
    d, b, dr = cfg["decode"], cfg["bass"], cfg["drums"]
    gap = max(1, int(round(d["minGapSec"] * fps)))
    bass: list[list[float]] = []
    on_p, fr_p = prob["onset"], prob["frame"]
    for p in range(on_p.shape[1]):
        starts = _peaks(on_p[:, p], d["onsetThreshold"], gap)
        for k, t in enumerate(starts):
            limit = starts[k + 1] if k + 1 < len(starts) else len(fr_p)       # a note ends where the next one of its pitch begins
            e = t + 1
            while e < limit and fr_p[e, p] >= d["frameThreshold"]:
                e += 1
            if (e - t) / fps >= b["minNoteSec"]:
                bass.append([round(t / fps, 4), round(e / fps, 4), b["lowMidi"] + p, velocity])
    drums: list[list[float]] = []
    for c, name in enumerate(dr["classes"]):
        for t in _peaks(prob["drums"][:, c], d["drumThreshold"], gap):
            drums.append([round(t / fps, 4), round(t / fps + 0.03, 4), dr["outputMidi"][name], velocity])
    return {"bass": sorted(bass), "drums": sorted(drums)}


def onset_f1(ref: list[list[float]], est: list[list[float]], tolerance: float, match_pitch: bool) -> float:
    """Greedy one-to-one matching of onsets (and of the midi number, when [match_pitch]) within [tolerance] seconds."""
    if not ref and not est:
        return float("nan")
    used = [False] * len(est)
    tp = 0
    for r in sorted(ref):
        best, best_d = -1, tolerance + 1e-9
        for i, e in enumerate(est):
            if used[i] or (match_pitch and int(e[2]) != int(r[2])):
                continue
            dist = abs(e[0] - r[0])
            if dist <= best_d:
                best, best_d = i, dist
        if best >= 0:
            used[best] = True
            tp += 1
    p = tp / len(est) if est else 0.0
    r = tp / len(ref) if ref else 0.0
    return 0.0 if p + r == 0 else 2 * p * r / (p + r)
