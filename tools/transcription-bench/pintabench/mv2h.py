"""MV2H (McLeod & Steedman, MIT) scores of the quantized scores: multi-pitch, voice, meter, note value and harmony.

The reference is built from the Slakh MIDI of the track (its tempo and time-signature map give the tatums, the
metrical hierarchy and the anacrusis of the segment); the system under test is the score the app would write, which
the Kotlin runner exports as MV2H text next to its notes (see BenchCli, mode ``engine``). Two scores are compared:
``beats`` (quantized against the tracked beats) and ``fixed`` (the same notes with a fixed 4/4 and one tempo).
Drums are left out of both: their pitches are not comparable.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
from pathlib import Path

import numpy as np
import pretty_midi

from .config import Config
from .slakh import load_track

METRICS = ("Multi-pitch", "Voice", "Meter", "Value", "Harmony", "MV2H")
SUBDIVISIONS = 4          # tatums per beat: sixteenth notes in x/4


def _hierarchy(numerator: int, denominator: int) -> tuple[int, int, int]:
    """(beats per bar, sub beats per beat, tatums per sub beat) for a time signature, tatum = sixteenth note."""
    if denominator == 8 and numerator % 3 == 0:
        return numerator // 3, 3, 2
    return max(numerator, 1), 2, 2


def reference_text(cfg: Config, track_id: str) -> str:
    """The MV2H ground truth of the segment of [track_id], times in ms from the start of the segment."""
    start, duration = cfg.segment
    end = start + duration
    midi = pretty_midi.PrettyMIDI(str(cfg.dataset_root / track_id / "all_src.mid"))

    beats = list(midi.get_beats())
    tatums: list[float] = []
    for a, b in zip(beats, beats[1:] + [beats[-1] + (beats[-1] - beats[-2])]):
        tatums += [a + (b - a) * k / SUBDIVISIONS for k in range(SUBDIVISIONS)]
    tatums = [t for t in tatums if start <= t <= end]
    if len(tatums) < 2:
        raise ValueError(f"{track_id}: el MIDI no tiene pulsos en el segmento")
    tatum_ms = np.array([round((t - start) * 1000) for t in tatums])

    signatures = sorted(((s.time, s.numerator, s.denominator) for s in midi.time_signature_changes))
    current = (4, 4)
    for time, n, d in signatures:
        if time <= start + 1e-6:
            current = (n, d)
    downbeats = [t for t in midi.get_downbeats() if start <= t <= end]
    anacrusis = int(sum(1 for t in tatums if t < downbeats[0] - 1e-6)) if downbeats else 0
    bpb, sbpb, tpsb = _hierarchy(*current)
    lines = [f"Hierarchy {bpb},{sbpb} {tpsb} a={anacrusis} 0"]
    for time, n, d in signatures:
        if start + 1e-6 < time <= end and (n, d) != current:
            bpb, sbpb, tpsb = _hierarchy(n, d)
            lines.append(f"Hierarchy {bpb},{sbpb} {tpsb} a=0 {round((time - start) * 1000)}")
    lines += [f"Tatum {int(t)}" for t in tatum_ms]

    def nearest(seconds: float) -> int:
        return int(tatum_ms[np.abs(tatum_ms - seconds * 1000).argmin()])

    voice = 0
    for inst in load_track(cfg, track_id).instruments:
        if inst.is_drum:
            continue
        for on, off, pitch in inst.notes:
            on_ms = round(on * 1000)
            lines.append(f"Note {int(pitch)} {on_ms} {nearest(on)} {max(nearest(off), nearest(on))} {voice}")
        voice += 1
    return "\n".join(lines) + "\n"


def run_mv2h(cfg: Config, reference: Path, transcription: Path) -> dict[str, float]:
    java = Path(cfg.tool("java_home")) / "bin" / "java"
    out = subprocess.run(
        [str(java), "-cp", cfg.tool("mv2h_bin"), "mv2h.Main", "-g", str(reference), "-t", str(transcription)],
        capture_output=True, text=True, check=True,
    ).stdout
    scores = {}
    for name in METRICS:
        m = re.search(rf"^{re.escape(name)}: ([0-9.eE+-]+)", out, re.M)
        if m is None:
            raise ValueError(f"MV2H no devolviÃ³ Â«{name}Â»:\n{out}")
        scores[name] = float(m.group(1))
    return scores


def evaluate(cfg: Config, variant: str) -> dict:
    """Scores both quantizations of every track of the engine variant and writes results/mv2h-engine-<variant>.*"""
    result: dict = {"bench": cfg.name, "variant": variant, "tracks": {}, "summary": {}}
    for tid in cfg.tracks:
        d = cfg.work_dir / tid
        ref = d / "mv2h_reference.txt"
        ref.write_text(reference_text(cfg, tid), encoding="utf-8")
        row = {}
        for label, suffix in (("beats", ".mv2h.txt"), ("fixed", ".mv2h-fixed.txt")):
            row[label] = run_mv2h(cfg, ref, d / f"engine-{variant}_raw{suffix}")
        result["tracks"][tid] = row
    for label in ("beats", "fixed"):
        result["summary"][label] = {m: float(np.mean([t[label][m] for t in result["tracks"].values()])) for m in METRICS}
    path = Path(__file__).resolve().parents[1] / "results"
    path.mkdir(parents=True, exist_ok=True)
    (path / f"mv2h-engine-{variant}.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    (path / f"mv2h-engine-{variant}.md").write_text(markdown(result), encoding="utf-8")
    return result


def markdown(result: dict) -> str:
    rows = ["| MÃ©trica | 4/4 fijo | Con pulsos | Diferencia |", "|---|---|---|---|"]
    for m in METRICS:
        a = result["summary"]["fixed"][m]
        b = result["summary"]["beats"][m]
        rows.append(f"| {m} | {a * 100:.1f}% | {b * 100:.1f}% | {(b - a) * 100:+.1f} |")
    per_track = ["", "| Pista | Meter fijo | Meter pulsos | Value fijo | Value pulsos | MV2H fijo | MV2H pulsos |", "|---|---|---|---|---|---|---|"]
    for tid, t in result["tracks"].items():
        per_track.append(
            f"| {tid} | {t['fixed']['Meter'] * 100:.1f}% | {t['beats']['Meter'] * 100:.1f}% | {t['fixed']['Value'] * 100:.1f}% | "
            f"{t['beats']['Value'] * 100:.1f}% | {t['fixed']['MV2H'] * 100:.1f}% | {t['beats']['MV2H'] * 100:.1f}% |"
        )
    return f"## MV2H Â· {result['variant']} Â· {result['bench']}\n\n" + "\n".join(rows + per_track) + "\n"
