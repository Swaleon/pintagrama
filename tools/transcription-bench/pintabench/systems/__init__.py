"""Systems under test. A system turns the prepared tracks of the bench into notes; the scoring is the same for all."""
from __future__ import annotations

import json
from pathlib import Path
from typing import Protocol

import numpy as np

from ..config import Config

# label -> (n, 3) array of (onset s, offset s, MIDI pitch).
Output = dict[str, np.ndarray]


class System(Protocol):
    name: str

    def run(self, cfg: Config, track_ids: list[str]) -> dict[str, Output]:
        """Returns the notes the system found for every track, keyed by track id."""


def read_notes_json(path: Path) -> Output:
    """Reads the JSON the Kotlin runner writes: {label: [[onset, offset, midi, velocity], ...]}."""
    raw = json.loads(path.read_text(encoding="utf-8"))
    return {label: np.array(rows, dtype=float).reshape(-1, 4)[:, :3] for label, rows in raw.items()}
