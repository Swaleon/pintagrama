"""Times one separator of models.json on a WAV, to know how long a song takes on this computer.

    python measure.py models.json roformer-4stem ruta/cancion.wav [--seconds 30]

Writes the stems next to a temporary folder and prints seconds of processing per second of audio.
"""
from __future__ import annotations

import argparse
import tempfile
import time
from pathlib import Path

from separator import DemucsSeparator, RoformerSeparator, load_model_registry, read_wav, write_wav_mono16


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("models_json")
    parser.add_argument("model", help="htdemucs o un nombre de models.json")
    parser.add_argument("wav")
    parser.add_argument("--seconds", type=float, default=30.0, help="cuánto audio medir (desde el principio)")
    parser.add_argument("--device", default=None)
    args = parser.parse_args()

    registry = load_model_registry(Path(args.models_json))
    if args.model == "htdemucs":
        separator = DemucsSeparator("htdemucs", args.device)
    else:
        separator = RoformerSeparator(args.model, registry["separators"][args.model], args.device)

    samples, rate = read_wav(Path(args.wav))
    work = Path(tempfile.mkdtemp(prefix="pintagrama-measure-"))
    clip = work / "clip.wav"
    frames = int(args.seconds * rate)
    write_wav_mono16(clip, samples[:frames].mean(axis=1), rate)
    seconds = min(args.seconds, len(samples) / rate)

    started = time.time()
    separator.separate(clip, work, lambda value, message: None)
    took = time.time() - started
    print(f"{args.model}: {seconds:.0f} s de audio en {took:.0f} s -> {took / seconds:.1f}x la duración (dispositivo: {separator.device})")
    print(f"Pistas en {work}")


if __name__ == "__main__":
    main()
