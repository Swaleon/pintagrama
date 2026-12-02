"""Reads a Slakh2100 / BabySlakh track: the mix and, per instrument, the ground-truth notes from its MIDI file."""
from __future__ import annotations

import wave
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import pretty_midi
import yaml

from .config import Config

# A note array has one row per note: onset (s), offset (s), MIDI pitch.
NOTE_COLUMNS = 3


@dataclass
class RefInstrument:
    stem_id: str
    inst_class: str
    coarse: str
    is_drum: bool
    program: int
    notes: np.ndarray            # (n, 3) in segment time


@dataclass
class Track:
    track_id: str
    sample_rate: int
    mix: np.ndarray              # mono float32 segment
    instruments: list[RefInstrument] = field(default_factory=list)

    @property
    def duration(self) -> float:
        return len(self.mix) / self.sample_rate


def _read_wav_segment(path: Path, start: float, duration: float) -> tuple[np.ndarray, int]:
    with wave.open(str(path), "rb") as w:
        rate = w.getframerate()
        width = w.getsampwidth()
        channels = w.getnchannels()
        w.setpos(min(int(start * rate), w.getnframes()))
        raw = w.readframes(int(duration * rate))
    if width != 2:
        raise ValueError(f"{path}: se esperaba un WAV de 16 bits")
    data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    return data.reshape(-1, channels).mean(axis=1), rate


def clip_notes(notes: np.ndarray, start: float, duration: float) -> np.ndarray:
    """Keeps the notes that begin inside [start, start + duration), cut at the end and moved to segment time."""
    if len(notes) == 0:
        return np.zeros((0, NOTE_COLUMNS))
    keep = (notes[:, 0] >= start) & (notes[:, 0] < start + duration)
    out = notes[keep].copy()
    out[:, 1] = np.minimum(out[:, 1], start + duration)
    out[:, :2] -= start
    return out


def load_track(cfg: Config, track_id: str) -> Track:
    start, duration = cfg.segment
    folder = cfg.dataset_root / track_id
    mix, rate = _read_wav_segment(folder / "mix.wav", start, duration)
    meta = yaml.safe_load((folder / "metadata.yaml").read_text(encoding="utf-8"))
    track = Track(track_id, rate, mix)
    for stem_id, info in sorted(meta["stems"].items()):
        midi_path = folder / "MIDI" / f"{stem_id}.mid"
        if not midi_path.exists():
            continue
        pm = pretty_midi.PrettyMIDI(str(midi_path))
        rows = [(n.start, n.end, n.pitch) for inst in pm.instruments for n in inst.notes]
        notes = clip_notes(np.array(rows, dtype=float).reshape(-1, NOTE_COLUMNS), start, duration)
        if len(notes) == 0:
            continue
        coarse = cfg.coarse_class(info["inst_class"])
        notes[:, 2] += cfg.pitch_offset(coarse)
        track.instruments.append(
            RefInstrument(
                stem_id=stem_id,
                inst_class=info["inst_class"],
                coarse=cfg.coarse_class(info["inst_class"]),
                is_drum=bool(info["is_drum"]),
                program=int(info["program_num"]),
                notes=notes,
            )
        )
    return track
