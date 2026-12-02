"""Scores a system's notes against the ground truth, track by track, and summarises them."""
from __future__ import annotations

from typing import Any

import numpy as np

from . import metrics
from .config import Config
from .slakh import Track, load_track
from .systems import Output

PITCHED_STEMS = ("bass", "other")


def reference_by_stem(cfg: Config, track: Track) -> dict[str, np.ndarray]:
    """Ground-truth notes grouped like the four-stem separation: bass, drums and everything else."""
    groups: dict[str, list[np.ndarray]] = {}
    for inst in track.instruments:
        stem = "drums" if inst.is_drum else cfg.stem_of(inst.coarse)
        groups.setdefault(stem, []).append(inst.notes)
    return {stem: metrics.concat(parts) for stem, parts in groups.items()}


def reference_classes(cfg: Config, track: Track) -> set[str]:
    """Coarse instrument classes with enough notes to be expected from a detector."""
    need = int(cfg.metrics["detection_min_notes"])
    count: dict[str, int] = {}
    for inst in track.instruments:
        count["drums" if inst.is_drum else inst.coarse] = count.get("drums" if inst.is_drum else inst.coarse, 0) + len(inst.notes)
    return {c for c, n in count.items() if n >= need}


def estimated_classes(cfg: Config, output: Output) -> set[str]:
    need = int(cfg.metrics["detection_min_notes"])
    return {cfg.baseline_class(label) for label, notes in output.items() if len(notes) >= need and label != "mix"}


def stem_of_label(label: str) -> str | None:
    """Which separation stem an app instrument comes from (only meaningful for the four-stem pipeline)."""
    return {"bass-electric": "bass", "drums": "drums", "piano": "other", "voice": "vocals"}.get(label)


def score_track(cfg: Config, track: Track, output: Output) -> dict[str, Any]:
    m = cfg.metrics
    ref = reference_by_stem(cfg, track)
    result: dict[str, Any] = {}

    if "mix" in output:                                  # no labels: compare with every pitched note at once
        pitched = metrics.concat([ref.get(s, metrics.EMPTY) for s in PITCHED_STEMS])
        result["any_pitched"] = metrics.note_scores(pitched, output["mix"], m)
        per_class: dict[str, Any] = {}
        for inst_class in sorted({i.coarse for i in track.instruments if not i.is_drum}):
            cls = metrics.concat([i.notes for i in track.instruments if i.coarse == inst_class and not i.is_drum])
            per_class[inst_class] = {
                "n_ref": int(len(cls)),
                "recall_onset": metrics.note_scores(cls, output["mix"], m)["onset"]["r"],
            }
        result["recall_by_class"] = per_class
    else:                                                # labelled by instrument: score each separation stem
        est_by_stem: dict[str, np.ndarray] = {}
        for label, notes in output.items():
            stem = stem_of_label(label)
            if stem:
                est_by_stem[stem] = notes
        stems: dict[str, Any] = {}
        for stem in ("bass", "other"):
            stems[stem] = metrics.note_scores(ref.get(stem, metrics.EMPTY), est_by_stem.get(stem, metrics.EMPTY), m)
        # Diagnostic only: how much of the loss is timing (a stem with the right notes but a late start).
        loose = dict(m, onset_tolerance_s=m["loose_onset_tolerance_s"])
        for stem in ("bass", "other"):
            stems[stem]["onset_loose"] = metrics.note_scores(ref.get(stem, metrics.EMPTY), est_by_stem.get(stem, metrics.EMPTY), loose)["onset"]
        stems["drums"] = metrics.onset_scores(ref.get("drums", metrics.EMPTY), est_by_stem.get("drums", metrics.EMPTY), m)
        result["stems"] = stems
        result["multi_instrument_f1"] = metrics.mean([stems[s]["onset"]["f"] for s in ("bass", "other", "drums")])
        result["leakage"] = {
            stem: metrics.leakage(
                est_by_stem.get(stem, metrics.EMPTY), ref.get(stem, metrics.EMPTY),
                metrics.concat([ref.get(o, metrics.EMPTY) for o in PITCHED_STEMS if o != stem]), m,
            )
            for stem in PITCHED_STEMS
        }
        result["vocals_notes_invented"] = int(len(est_by_stem.get("vocals", metrics.EMPTY)))
        result["detection"] = metrics.detection(reference_classes(cfg, track), estimated_classes(cfg, output))
    return result


def score_system(cfg: Config, name: str, outputs: dict[str, Output]) -> dict[str, Any]:
    tracks: dict[str, Any] = {}
    for tid in cfg.tracks:
        tracks[tid] = score_track(cfg, load_track(cfg, tid), outputs[tid])
    return {"system": name, "bench": cfg.name, "tracks": tracks, "summary": summarise(tracks)}


def summarise(tracks: dict[str, Any]) -> dict[str, Any]:
    rows = list(tracks.values())
    out: dict[str, Any] = {}
    if "any_pitched" in rows[0]:
        for key in ("onset", "onset_offset"):
            out[f"any_pitched_{key}_f1"] = metrics.mean([r["any_pitched"][key]["f"] for r in rows])
            out[f"any_pitched_{key}_precision"] = metrics.mean([r["any_pitched"][key]["p"] for r in rows])
            out[f"any_pitched_{key}_recall"] = metrics.mean([r["any_pitched"][key]["r"] for r in rows])
    else:
        for stem in ("bass", "other", "drums"):
            out[f"{stem}_onset_f1"] = metrics.mean([r["stems"][stem]["onset"]["f"] for r in rows])
            if stem != "drums":
                out[f"{stem}_onset_loose_f1"] = metrics.mean([r["stems"][stem]["onset_loose"]["f"] for r in rows])
                out[f"{stem}_onset_offset_f1"] = metrics.mean([r["stems"][stem]["onset_offset"]["f"] for r in rows])
        out["multi_instrument_f1"] = metrics.mean([r["multi_instrument_f1"] for r in rows])
        for stem in PITCHED_STEMS:
            out[f"{stem}_leakage"] = metrics.mean([r["leakage"][stem]["ratio"] for r in rows])
        out["vocals_notes_invented"] = sum(r["vocals_notes_invented"] for r in rows)
        out["instrument_detection"] = metrics.detection_prf([r["detection"] for r in rows])
    return out
