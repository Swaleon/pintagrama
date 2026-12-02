"""Builds a synthetic dataset: python make_dataset.py --count 20 --out C:/pintagrama-tools/synthetic/v1 [--start-seed 0]

For every seed: a piece (pintasynth.generate), its MIDI, its notes in the layout of the transcription bench
(`notes.json`: {instrument: [[on, off, midi, velocity]...]}) and `mix.wav`, rendered by the app's own SoundFont engine
through `gradle :core:audio:bench render`. Resumable: finished mixes are skipped. Also writes `manifest.csv` with the
origin and licence of every piece (rule 6 of the project).
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import random
import subprocess
from datetime import date
from pathlib import Path

from pintasynth.generate import generate_piece
from pintasynth.midi import piece_to_midi

HERE = Path(__file__).resolve().parent


def load_config(path: Path | None = None) -> dict:
    return json.loads((path or HERE / "config" / "synth.json").read_text(encoding="utf-8"))


def render_spec(cfg: dict, pieces: list[dict]) -> dict:
    r = cfg["render"]
    out = []
    for piece in pieces:
        rng = random.Random(piece["seed"] * 7919 + 1)          # the sound varies with the seed, never with the run
        out.append({
            "id": piece["id"], "seed": piece["seed"],
            "tuningHz": round(rng.uniform(*r["tuningHz"]), 2),
            "noiseDb": round(rng.uniform(*r["noiseDb"]), 1),
            "tracks": [
                {"name": t["name"], "program": t["program"], "gainDb": round(rng.uniform(*r["trackGainDb"]), 2), "notes": t["notes"]}
                for t in piece["tracks"]
            ],
        })
    sf = (HERE / r["soundfont"]).resolve()
    return {"soundfont": str(sf), "sampleRate": r["sampleRate"], "pieces": out}


def write_piece_files(out: Path, piece: dict) -> None:
    d = out / piece["id"]
    d.mkdir(parents=True, exist_ok=True)
    (d / "piece.json").write_text(json.dumps(piece), encoding="utf-8")
    (d / "piece.mid").write_bytes(piece_to_midi(piece))
    (d / "notes.json").write_text(json.dumps({t["name"]: t["notes"] for t in piece["tracks"]}), encoding="utf-8")


def write_manifest(out: Path, cfg: dict, pieces: list[dict]) -> None:
    lic = cfg["licence"]
    with (out / "manifest.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["id", "seed", "duration_s", "instruments", "music_origin", "sound_origin", "licence", "date"])
        for p in pieces:
            w.writerow([p["id"], p["seed"], p["duration"], "+".join(t["name"] for t in p["tracks"]), lic["music"], lic["sound"], lic["output"], date.today().isoformat()])


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--count", type=int, required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--start-seed", type=int, default=0)
    ap.add_argument("--config", default=None)
    ap.add_argument("--no-render", action="store_true", help="only the MIDI and the notes (fast, for tests)")
    args = ap.parse_args()
    cfg = load_config(Path(args.config) if args.config else None)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    pieces = [generate_piece(cfg, s) for s in range(args.start_seed, args.start_seed + args.count)]
    for p in pieces:
        write_piece_files(out, p)
    write_manifest(out, cfg, pieces)
    if args.no_render:
        return 0
    spec = out / "render-spec.json"
    spec.write_text(json.dumps(render_spec(cfg, pieces)), encoding="utf-8")
    gradle = os.environ.get("PINTASYNTH_GRADLE", "gradle")
    extra = os.environ.get("PINTABENCH_GRADLE_ARGS", "").split()
    subprocess.run(
        [gradle, ":core:audio:bench", f"--args=render {spec} {out}", "-q", *extra],
        cwd=os.environ.get("PINTASYNTH_PROJECT", str(HERE.parents[1])), check=True,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
