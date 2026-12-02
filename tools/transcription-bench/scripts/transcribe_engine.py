"""Transcribes one WAV with a whole-mix engine of the separation server's models.json (MuScriptor).

Usage: python transcribe_engine.py <models.json> <engine> <mix.wav> <out.json>
Run it with the python that has muscriptor installed. Writes {group: [[start, end, midi, velocity], ...]} exactly as
the service would return it, and prints the time taken. Weights are CC BY-NC 4.0 (personal use only).
"""
import json
import sys
import time
from pathlib import Path

SERVER = Path(__file__).resolve().parents[2] / "separation-server"
sys.path.insert(0, str(SERVER))

from separator import MuscriptorTranscriber, load_model_registry  # noqa: E402


def main(models_json: str, engine: str, mix: str, out: str) -> None:
    spec = load_model_registry(Path(models_json))["engines"][engine]
    started = time.time()
    notes = MuscriptorTranscriber(engine, spec).transcribe(Path(mix), lambda p, m: None)
    Path(out).write_text(json.dumps(notes), encoding="utf-8")
    print(f"transcrito en {time.time() - started:.0f} s: {sum(len(v) for v in notes.values())} notas, {sorted(notes)}", flush=True)


if __name__ == "__main__":
    main(*sys.argv[1:5])
