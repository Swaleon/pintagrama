"""Bench configuration: every path, tolerance and mapping lives in config/bench.json, none in the code."""
from __future__ import annotations

import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Any

DEFAULT_PATH = Path(__file__).resolve().parents[1] / "config" / "bench.json"


@dataclass(frozen=True)
class Config:
    raw: dict[str, Any]

    @classmethod
    def load(cls, path: Path | str | None = None) -> "Config":
        with open(path or DEFAULT_PATH, encoding="utf-8") as f:
            return cls(json.load(f))

    @property
    def name(self) -> str:
        return self.raw["name"]

    @property
    def dataset_root(self) -> Path:
        return Path(self.raw["dataset"]["root"])

    @property
    def tracks(self) -> list[str]:
        return list(self.raw["dataset"]["tracks"])

    @property
    def segment(self) -> tuple[float, float]:
        s = self.raw["dataset"]["segment"]
        return float(s["start_s"]), float(s["duration_s"])

    @property
    def work_dir(self) -> Path:
        return Path(self.raw["work_dir"])

    def variant(self, name: str) -> dict[str, Any]:
        variants = {k: v for k, v in self.raw.get("variants", {}).items() if not k.startswith("_")}
        if name not in variants:
            raise KeyError(f"Variante desconocida: {name} (disponibles: {', '.join(variants) or 'ninguna'})")
        return {k: (os.path.expandvars(v) if isinstance(v, str) else v) for k, v in variants[name].items()}

    def tool(self, key: str) -> str:
        return os.path.expandvars(self.raw["tools"][key])

    @property
    def metrics(self) -> dict[str, float]:
        return self.raw["metrics"]

    def coarse_class(self, inst_class: str) -> str:
        t = self.raw["taxonomy"]
        return t["class_map"].get(inst_class, t["default_class"])

    def pitch_offset(self, coarse: str) -> int:
        return int(self.raw["taxonomy"].get("pitch_offset_by_class", {}).get(coarse, 0))

    def stem_of(self, coarse: str) -> str:
        t = self.raw["taxonomy"]
        return t["stem_of_class"].get(coarse, t["default_stem"])

    def baseline_class(self, instrument_id: str) -> str:
        return self.raw["baseline"]["instrument_to_class"].get(instrument_id, instrument_id)
