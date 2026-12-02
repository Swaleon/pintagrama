"""Pseudo-labels your own recordings with a whole-mix engine (MuScriptor) so they can train the compact model.

  python pseudolabel.py <folder with .wav files> <out dir> <python with muscriptor> <models.json> <engine> [--limit-seconds 60]

For every file: `<out>/<id>/mix.wav` (a copy, mono, cut to the limit), `<out>/<id>/notes.json` (the engine's notes by
instrument, `{name: [[on, off, midi, velocity]...]}`, the same layout as tools/synthetic-data) and one row in
`<out>/manifest.csv` with the origin and the licence of the labels. Resumable: finished files are skipped.

Licence: the MuScriptor weights are CC BY-NC 4.0. Labels made with them, and any model trained on those labels, are for
personal use and only for music you have the rights to; the manifest says so on every row (rule 6 of the project).
"""
from __future__ import annotations

import csv
import hashlib
import json
import subprocess
import sys
import wave
from datetime import date
from pathlib import Path
from typing import Callable

import numpy as np

SCRIPT = Path(__file__).resolve().parents[1] / "transcription-bench" / "scripts" / "transcribe_engine.py"
LABEL_LICENCE = "personal use only: labels from MuScriptor weights (CC BY-NC 4.0); audio must be music you hold rights to"
FIELDS = ["id", "source_file", "source_sha256_12", "seconds", "engine", "notes", "label_licence", "date"]


def read_mono(path: Path, limit_seconds: float) -> tuple[np.ndarray, int]:
    with wave.open(str(path)) as w:
        rate, channels, width = w.getframerate(), w.getnchannels(), w.getsampwidth()
        if width != 2:
            raise ValueError(f"{path.name}: solo WAV de 16 bits ({width * 8} bits)")
        frames = w.readframes(min(w.getnframes(), int(limit_seconds * rate)) if limit_seconds > 0 else w.getnframes())
    x = np.frombuffer(frames, dtype=np.int16).astype(np.float32) / 32768
    return (x.reshape(-1, channels).mean(1) if channels > 1 else x), rate


def write_wav(path: Path, x: np.ndarray, rate: int) -> None:
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes((np.clip(x, -1, 1) * 32767).astype(np.int16).tobytes())


def file_id(path: Path) -> str:
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    return f"pl_{digest[:12]}"


def label_folder(
    folder: Path, out: Path, engine_name: str,
    transcribe: Callable[[Path], dict], limit_seconds: float = 60.0,
) -> list[dict]:
    """[transcribe] gets the path of a mono WAV and returns the engine's `{"instruments": {...}}` (or the bare dict)."""
    out.mkdir(parents=True, exist_ok=True)
    rows = []
    for src in sorted(folder.glob("*.wav")):
        fid = file_id(src)
        d = out / fid
        notes_path = d / "notes.json"
        if not notes_path.exists():
            d.mkdir(parents=True, exist_ok=True)
            x, rate = read_mono(src, limit_seconds)
            write_wav(d / "mix.wav", x, rate)
            result = transcribe(d / "mix.wav")
            notes_path.write_text(json.dumps(result.get("instruments", result)), encoding="utf-8")
        notes = json.loads(notes_path.read_text(encoding="utf-8"))
        with wave.open(str(d / "mix.wav")) as w:
            seconds = round(w.getnframes() / w.getframerate(), 1)
        rows.append({
            "id": fid, "source_file": src.name, "source_sha256_12": fid[3:], "seconds": seconds, "engine": engine_name,
            "notes": sum(len(v) for v in notes.values()), "label_licence": LABEL_LICENCE, "date": date.today().isoformat(),
        })
    with (out / "manifest.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, FIELDS)
        w.writeheader()
        w.writerows(rows)
    return rows


def engine_transcriber(python: str, models: str, engine: str) -> Callable[[Path], dict]:
    def run(wav: Path) -> dict:
        tmp = wav.with_name("engine.json")
        subprocess.run([python, str(SCRIPT), models, engine, str(wav), str(tmp)], check=True)
        result = json.loads(tmp.read_text(encoding="utf-8"))
        tmp.unlink()
        return result
    return run


def main(argv: list[str]) -> int:
    limit = 60.0
    if "--limit-seconds" in argv:
        i = argv.index("--limit-seconds")
        limit = float(argv[i + 1])
        argv = argv[:i] + argv[i + 2:]
    folder, out, python, models, engine = argv[:5]
    rows = label_folder(Path(folder), Path(out), engine, engine_transcriber(python, models, engine), limit)
    print(f"{len(rows)} archivos etiquetados en {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
