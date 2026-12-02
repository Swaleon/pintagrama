"""Metrics of the bench. Notes are arrays with rows (onset s, offset s, MIDI pitch); every tolerance comes from the config."""
from __future__ import annotations

from typing import Any, Mapping

import mir_eval
import numpy as np

EMPTY = np.zeros((0, 3))
MIN_DURATION = 1e-3                  # mir_eval refuses zero-length notes


def _hz(midi: np.ndarray) -> np.ndarray:
    return 440.0 * 2.0 ** ((midi - 69.0) / 12.0)


def _intervals(notes: np.ndarray) -> np.ndarray:
    iv = notes[:, :2].astype(float).copy()
    iv[:, 1] = np.maximum(iv[:, 1], iv[:, 0] + MIN_DURATION)
    return iv


def _prf(matched: int, n_ref: int, n_est: int) -> dict[str, float]:
    p = matched / n_est if n_est else 0.0
    r = matched / n_ref if n_ref else 0.0
    f = 2 * p * r / (p + r) if p + r else 0.0
    return {"p": p, "r": r, "f": f}


def match_pairs(ref: np.ndarray, est: np.ndarray, m: Mapping[str, float], with_offset: bool) -> list[tuple[int, int]]:
    """Matches estimated to reference notes (onset within tolerance, pitch within tolerance, optionally the offset)."""
    if len(ref) == 0 or len(est) == 0:
        return []
    return mir_eval.transcription.match_notes(
        _intervals(ref), _hz(ref[:, 2]), _intervals(est), _hz(est[:, 2]),
        onset_tolerance=m["onset_tolerance_s"],
        pitch_tolerance=m["pitch_tolerance_cents"],
        offset_ratio=m["offset_ratio"] if with_offset else None,
        offset_min_tolerance=m["offset_min_tolerance_s"],
    )


def note_scores(ref: np.ndarray, est: np.ndarray, m: Mapping[str, float]) -> dict[str, Any]:
    """Note-level precision / recall / F1 with the onset only, and with the offset as well."""
    out: dict[str, Any] = {"n_ref": int(len(ref)), "n_est": int(len(est))}
    for tag, with_offset in (("onset", False), ("onset_offset", True)):
        n = len(match_pairs(ref, est, m, with_offset))
        out[tag] = _prf(n, len(ref), len(est))
        out[tag]["matched"] = n
    return out


def onset_scores(ref: np.ndarray, est: np.ndarray, m: Mapping[str, float]) -> dict[str, Any]:
    """Rhythm only (drums): a hit counts when an estimated onset is within the tolerance, pitch ignored."""
    out: dict[str, Any] = {"n_ref": int(len(ref)), "n_est": int(len(est))}
    if len(ref) == 0 or len(est) == 0:
        out["onset"] = _prf(0, len(ref), len(est))
        out["onset"]["matched"] = 0
        return out
    ref_t, est_t = np.sort(ref[:, 0]), np.sort(est[:, 0])
    f, p, r = mir_eval.onset.f_measure(ref_t, est_t, window=m["drum_onset_tolerance_s"])
    matched = len(mir_eval.util.match_events(ref_t, est_t, m["drum_onset_tolerance_s"]))
    out["onset"] = {"p": float(p), "r": float(r), "f": float(f), "matched": matched}
    return out


def leakage(
    est: np.ndarray, own_ref: np.ndarray, other_ref: np.ndarray, m: Mapping[str, float]
) -> dict[str, float]:
    """Share of estimated notes that belong to another instrument: they match a note of the others and none of their own."""
    if len(est) == 0:
        return {"n_est": 0, "leaked": 0, "ratio": 0.0}
    own = {j for _, j in match_pairs(own_ref, est, m, False)}
    other = {j for _, j in match_pairs(other_ref, est, m, False)}
    leaked = len(other - own)
    return {"n_est": int(len(est)), "leaked": leaked, "ratio": leaked / len(est)}


def detection(ref: set[str], est: set[str]) -> dict[str, int]:
    """Counts for instrument detection on one track; pool them over tracks with [detection_prf]."""
    return {"tp": len(ref & est), "fp": len(est - ref), "fn": len(ref - est)}


def detection_prf(counts: list[dict[str, int]]) -> dict[str, float]:
    tp = sum(c["tp"] for c in counts)
    fp = sum(c["fp"] for c in counts)
    fn = sum(c["fn"] for c in counts)
    p = tp / (tp + fp) if tp + fp else 0.0
    r = tp / (tp + fn) if tp + fn else 0.0
    return {"p": p, "r": r, "f": 2 * p * r / (p + r) if p + r else 0.0, "tp": tp, "fp": fp, "fn": fn}


def concat(parts: list[np.ndarray]) -> np.ndarray:
    parts = [p for p in parts if len(p)]
    return np.concatenate(parts) if parts else EMPTY


def mean(values: list[float]) -> float:
    return float(np.mean(values)) if values else 0.0
