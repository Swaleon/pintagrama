"""Runs the same Demucs separation as the phone's separation service on one WAV (run it with the server's venv).

Usage: python separate_demucs.py <mix.wav> <out_dir>
Writes vocals.wav, bass.wav, drums.wav and other.wav (mono, 22.05 kHz) into <out_dir>.
"""
import sys
import time
from pathlib import Path

SERVER = Path(__file__).resolve().parents[2] / "separation-server"
sys.path.insert(0, str(SERVER))

from separator import DemucsSeparator  # noqa: E402


def main(mix: str, out_dir: str) -> None:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    started = time.time()
    DemucsSeparator().separate(Path(mix), out, lambda p, m: None)
    print(f"separado en {time.time() - started:.0f} s")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
