"""Separates one WAV with a model of the separation server's models.json, plus drum pieces if asked.

Usage: python separate_variant.py <models.json> <model> <drum_pieces 0|1> <mix.wav> <out_dir>
Run it with the python that has the model's dependencies. Writes vocals/bass/drums/other.wav and, with drum pieces,
drums_<piece>.wav (mono, 22.05 kHz) into <out_dir>.
"""
import sys
import time
from pathlib import Path

SERVER = Path(__file__).resolve().parents[2] / "separation-server"
sys.path.insert(0, str(SERVER))

from separator import DemucsSeparator, RoformerSeparator, build_drum_splitter, load_model_registry  # noqa: E402


def main(models_json: str, model: str, drum_pieces: str, mix: str, out_dir: str) -> None:
    registry = load_model_registry(Path(models_json))
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    started = time.time()
    if model == "reuse":                                   # the four stems are already in <out_dir>
        stems = {name: out / f"{name}.wav" for name in ("vocals", "bass", "drums", "other")}
    elif model == "htdemucs":
        stems = DemucsSeparator("htdemucs").separate(Path(mix), out, lambda p, m: None)
    else:
        stems = RoformerSeparator(model, registry["separators"][model]).separate(Path(mix), out, lambda p, m: None)
    print(f"separado en {time.time() - started:.0f} s", flush=True)
    if drum_pieces == "1":
        started = time.time()
        build_drum_splitter(registry["drumPieces"]).separate(stems["drums"], out, lambda p, m: None)
        print(f"piezas de batería en {time.time() - started:.0f} s", flush=True)


if __name__ == "__main__":
    main(*sys.argv[1:6])
