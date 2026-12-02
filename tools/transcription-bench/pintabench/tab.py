"""Tablature: how well the app's fingering search (core:music ``Tab``) picks the strings a guitarist used.

GuitarSet (CC BY 4.0) annotates every note with the string it was played on. The notes of a clip are grouped into events
(notes that start together form a chord), the search chooses a string for each note given only the pitches, and the choice
is compared with the player's. Players 00-03 are the tuning split and 04-05 the held-out test split.
"""
from __future__ import annotations

import json
import os
import subprocess
import zipfile
from pathlib import Path

import numpy as np

from .config import Config

RESULTS = Path(__file__).resolve().parents[1] / "results"


def _tab_cfg(cfg: Config) -> dict:
    return cfg.raw["tab"]


def build_events(cfg: Config) -> Path:
    """Writes work/guitarset-events.json (see core/audio/.../bench/TabBench.kt for the format)."""
    t = _tab_cfg(cfg)
    out = cfg.work_dir / "guitarset-events.json"
    if out.exists():
        return out
    folder = Path(t["annotation_dir"])
    if not folder.exists():
        with zipfile.ZipFile(Path(t["annotation_zip"])) as z:
            z.extractall(folder)
    tuning = t["tuning"]
    train_players = set(t["train_players"])
    window = float(t["chord_window_s"])
    clips = []
    for path in sorted(folder.rglob("*.jams")):
        jams = json.loads(path.read_text(encoding="utf-8"))
        notes = []
        for ann in jams["annotations"]:
            if ann["namespace"] != "note_midi":
                continue
            string = int(ann["annotation_metadata"]["data_source"])
            for n in ann["data"]:
                midi = int(round(n["value"]))
                if 0 <= midi - tuning[string] <= 24:
                    notes.append((float(n["time"]), midi, string))
        notes.sort()
        events: list[list[list[int]]] = []
        start = None
        for time, midi, string in notes:
            if start is None or time - start > window:
                events.append([])
                start = time
            if all(s != string for _, s in events[-1]):
                events[-1].append([midi, string])
        player = path.name.split("_")[0]
        clips.append({"clip": path.stem, "train": player in train_players, "events": events})
    out.write_text(json.dumps({"tuning": tuning, "clips": clips}), encoding="utf-8")
    return out


def _kotlin(cfg: Config, *args: str) -> None:
    env = dict(os.environ, JAVA_HOME=cfg.tool("java_home"), GRADLE_USER_HOME=cfg.tool("gradle_user_home"))
    quoted = " ".join(f'"{a}"' for a in args)
    subprocess.run(
        [cfg.tool("gradle"), ":core:audio:bench", f"--args={quoted}", "-q"], cwd=cfg.tool("project_dir"), env=env, check=True
    )


def tune(cfg: Config) -> Path:
    """Tunes the fingering costs on the training players and returns the properties file."""
    out = cfg.work_dir / "tab-tuned-costs.properties"
    _kotlin(cfg, "tab-tune", str(build_events(cfg)), str(out))
    return out


def _span(frets: list[int]) -> int:
    fretted = [f for f in frets if f > 0]
    return max(fretted) - min(fretted) if len(fretted) > 1 else 0


def evaluate(cfg: Config, name: str, costs: Path | None = None) -> dict:
    t = _tab_cfg(cfg)
    tuning = t["tuning"]
    events_path = build_events(cfg)
    chosen_path = cfg.work_dir / f"tab-{name}-chosen.json"
    _kotlin(cfg, "tab", str(events_path), str(costs) if costs else "-", str(chosen_path))
    data = json.loads(events_path.read_text(encoding="utf-8"))
    chosen = json.loads(chosen_path.read_text(encoding="utf-8"))

    stats = {split: {"notes": 0, "right": 0, "chords": 0, "span_sum": 0, "wide": 0, "gt_span_sum": 0, "gt_wide": 0}
             for split in ("train", "test")}
    for clip in data["clips"]:
        s = stats["train" if clip["train"] else "test"]
        for event, strings in zip(clip["events"], chosen[clip["clip"]]):
            s["notes"] += len(event)
            s["right"] += sum(1 for (_, gt), mine in zip(event, strings) if mine == gt)
            if len(event) > 1:
                mine_frets = [m - tuning[x] for (m, _), x in zip(event, strings) if x is not None]
                gt_frets = [m - tuning[g] for m, g in event]
                a, b = _span(mine_frets), _span(gt_frets)
                s["chords"] += 1
                s["span_sum"] += a
                s["gt_span_sum"] += b
                s["wide"] += a > t["playable_span"]
                s["gt_wide"] += b > t["playable_span"]
    result: dict = {"system": f"tab-{name}", "bench": "guitarset", "clips": len(data["clips"]), "splits": {}}
    for split, s in stats.items():
        result["splits"][split] = {
            "notes": s["notes"],
            "string_accuracy": s["right"] / max(s["notes"], 1),
            "chords": s["chords"],
            "mean_span": s["span_sum"] / max(s["chords"], 1),
            "mean_span_player": s["gt_span_sum"] / max(s["chords"], 1),
            "wide_chords": s["wide"] / max(s["chords"], 1),
            "wide_chords_player": s["gt_wide"] / max(s["chords"], 1),
        }
    RESULTS.mkdir(exist_ok=True)
    (RESULTS / f"tab-{name}.json").write_text(json.dumps(result, indent=1), encoding="utf-8")
    (RESULTS / f"tab-{name}.md").write_text(markdown(result), encoding="utf-8")
    return result


def markdown(result: dict) -> str:
    rows = ["| Conjunto | Notas | Acierto de cuerda | Acordes | Extensión media (frets) | Extensión del guitarrista | Acordes anchos | Anchos del guitarrista |",
            "|---|---|---|---|---|---|---|---|"]
    for split, s in result["splits"].items():
        rows.append(
            f"| {'entrenamiento (00-03)' if split == 'train' else 'prueba (04-05)'} | {s['notes']} | {s['string_accuracy'] * 100:.1f}% | {s['chords']} | "
            f"{s['mean_span']:.2f} | {s['mean_span_player']:.2f} | {s['wide_chords'] * 100:.1f}% | {s['wide_chords_player'] * 100:.1f}% |"
        )
    return f"## {result['system']} · GuitarSet ({result['clips']} clips)\n\n" + "\n".join(rows) + "\n"
