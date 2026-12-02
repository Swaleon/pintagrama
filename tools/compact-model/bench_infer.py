"""Runs a trained compact model over the mixes of the transcription bench: python bench_infer.py <best.pt> <name> [<bench-work dir>]"""
from __future__ import annotations

import json
import sys
from pathlib import Path

from infer import transcribe


def main(checkpoint: str, name: str, work: str = "C:/pintagrama-tools/bench-work") -> int:
    for d in sorted(Path(work).glob("Track*")):
        if (d / "mix.wav").exists():
            (d / f"compact_{name}.json").write_text(json.dumps(transcribe(Path(checkpoint), d / "mix.wav")), encoding="utf-8")
            print("hecho", d.name, flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main(*sys.argv[1:4]))
