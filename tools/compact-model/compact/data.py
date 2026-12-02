"""Audio features and training targets of the compact bass + drums model. All numbers come from the config."""
from __future__ import annotations

import json
import wave
from pathlib import Path
from typing import Any

import numpy as np
import torch
import torchaudio


def load_config(path: str | Path | None = None) -> dict[str, Any]:
    path = Path(path) if path else Path(__file__).resolve().parents[1] / "config" / "compact.json"
    return json.loads(path.read_text(encoding="utf-8"))


def read_wav(path: Path, rate: int) -> torch.Tensor:
    with wave.open(str(path)) as w:
        sr, ch, width = w.getframerate(), w.getnchannels(), w.getsampwidth()
        if width != 2:
            raise ValueError(f"{path.name}: solo WAV de 16 bits")
        x = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768
    x = x.reshape(-1, ch).mean(1) if ch > 1 else x
    t = torch.from_numpy(np.ascontiguousarray(x))
    return torchaudio.functional.resample(t, sr, rate) if sr != rate else t


class Features:
    def __init__(self, cfg: dict[str, Any]):
        a = cfg["audio"]
        self.rate, self.hop = a["sampleRate"], a["hop"]
        self.mel = torchaudio.transforms.MelSpectrogram(
            a["sampleRate"], n_fft=a["fft"], hop_length=a["hop"], n_mels=a["mels"], f_min=a["fmin"], f_max=a["fmax"], power=2.0,
        )

    @property
    def frames_per_second(self) -> float:
        return self.rate / self.hop

    def __call__(self, wave_: torch.Tensor) -> torch.Tensor:
        """[samples] -> [frames, mels], log-compressed."""
        return torch.log1p(self.mel(wave_)).T.contiguous()


class Targets:
    """What the network must say for every frame: bass onsets and frames per pitch, drum onsets per class."""

    def __init__(self, cfg: dict[str, Any]):
        b, d = cfg["bass"], cfg["drums"]
        self.low, self.high = b["lowMidi"], b["highMidi"]
        self.bass_key, self.drum_key = b["nameContains"], d["nameContains"]
        self.classes = list(d["classes"])
        self.class_of = {m: c for c, ms in d["classes"].items() for m in ms}
        self.pitches = self.high - self.low + 1

    def build(self, notes: dict[str, list[list[float]]], frames: int, fps: float) -> dict[str, torch.Tensor]:
        onset = torch.zeros(frames, self.pitches)
        frame = torch.zeros(frames, self.pitches)
        drums = torch.zeros(frames, len(self.classes))
        for name, rows in notes.items():
            n = name.lower()
            for on, off, midi, _ in rows:
                a = min(frames - 1, int(round(on * fps)))
                if self.drum_key in n:
                    c = self.class_of.get(int(midi))
                    if c is not None:
                        drums[a, self.classes.index(c)] = 1
                elif self.bass_key in n and self.low <= midi <= self.high:
                    p = int(midi) - self.low
                    z = min(frames, max(a + 1, int(round(off * fps))))
                    onset[a, p] = 1
                    frame[a:z, p] = 1
        return {"onset": onset, "frame": frame, "drums": drums}


def find_examples(*roots: str | Path) -> list[Path]:
    """Folders with `mix.wav` and `notes.json` (tools/synthetic-data and tools/pseudo-label produce exactly this)."""
    out: list[Path] = []
    for r in roots:
        out += sorted(p.parent for p in Path(r).glob("*/mix.wav") if (p.parent / "notes.json").exists())
    return out


class Example:
    """One recording: features and targets in memory (the compact model is trained on a few hours at most)."""

    def __init__(self, folder: Path, cfg: dict[str, Any], features: Features, targets: Targets):
        self.folder = folder
        self.x = features(read_wav(folder / "mix.wav", cfg["audio"]["sampleRate"]))
        notes = json.loads((folder / "notes.json").read_text(encoding="utf-8"))
        self.y = targets.build(notes, len(self.x), features.frames_per_second)

    def crop(self, frames: int, rng: np.random.Generator) -> tuple[torch.Tensor, dict[str, torch.Tensor]]:
        n = len(self.x)
        s = 0 if n <= frames else int(rng.integers(0, n - frames + 1))
        e = min(n, s + frames)
        x = self.x[s:e]
        y = {k: v[s:e] for k, v in self.y.items()}
        if len(x) < frames:
            pad = frames - len(x)
            x = torch.nn.functional.pad(x, (0, 0, 0, pad))
            y = {k: torch.nn.functional.pad(v, (0, 0, 0, pad)) for k, v in y.items()}
        return x, y
