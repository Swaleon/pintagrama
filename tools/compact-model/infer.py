"""Transcribes a WAV with a trained compact model into the bench layout.

  python infer.py <best.pt> <mix.wav> <out.json>      ->  {"bass": [[on, off, midi, velocity]...], "drums": [...]}
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

import torch

from compact.data import Features, read_wav
from compact.decode import decode
from compact.model import CompactNet
from train import predict


def transcribe(checkpoint: Path, wav: Path) -> dict:
    ck = torch.load(checkpoint, weights_only=False)
    cfg = ck["cfg"]
    model = CompactNet(cfg)
    model.load_state_dict(ck["model"])
    features = Features(cfg)
    x = features(read_wav(wav, cfg["audio"]["sampleRate"]))
    return decode(predict(model, x), cfg, features.frames_per_second)


if __name__ == "__main__":
    Path(sys.argv[3]).write_text(json.dumps(transcribe(Path(sys.argv[1]), Path(sys.argv[2]))), encoding="utf-8")
