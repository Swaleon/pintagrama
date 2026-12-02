"""The current app pipeline (Kotlin), measured as it ships. Two variants:

* ``baseline-mix``: Basic Pitch on the whole mix, one list of notes with no instrument labels.
* ``baseline-stems``: Demucs separation, then the song pipeline (pYIN for voice and bass, Basic Pitch for the rest,
  energy-based drum hits). The labels are the instruments the app would create.
"""
from __future__ import annotations

import os
import shutil
import subprocess
import wave
from pathlib import Path

import numpy as np

from ..config import Config
from ..slakh import load_track
from . import Output, read_notes_json

STEM_NAMES = ("vocals", "bass", "drums", "other")


def track_dir(cfg: Config, track_id: str) -> Path:
    return cfg.work_dir / track_id


def write_mix(path: Path, samples: np.ndarray, rate: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    pcm = (np.clip(samples, -1.0, 1.0) * 32767.0).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm.tobytes())


def prepare(cfg: Config) -> None:
    """Cuts the segment of every track out of the dataset and stores it as a mono WAV."""
    for tid in cfg.tracks:
        out = track_dir(cfg, tid) / "mix.wav"
        if out.exists():
            continue
        track = load_track(cfg, tid)
        write_mix(out, track.mix, track.sample_rate)
        print(f"preparado {tid} ({track.duration:.0f} s)")


def separate(cfg: Config) -> None:
    """Splits every mix with Demucs (slow on CPU: about 8 times the audio length). Skips finished tracks."""
    script = Path(__file__).resolve().parents[2] / "scripts" / "separate_demucs.py"
    for tid in cfg.tracks:
        d = track_dir(cfg, tid)
        stems = d / "stems"
        if all((stems / f"{s}.wav").exists() for s in STEM_NAMES):
            continue
        print(f"separando {tid}…", flush=True)
        subprocess.run([cfg.tool("separation_python"), str(script), str(d / "mix.wav"), str(stems)], check=True)


def separate_variant(cfg: Config, name: str) -> None:
    """Splits every mix with an alternative setup (cfg 'variants'); output in stems-<name>/. Skips finished tracks."""
    v = cfg.variant(name)
    script = Path(__file__).resolve().parents[2] / "scripts" / "separate_variant.py"
    for tid in cfg.tracks:
        d = track_dir(cfg, tid)
        out = d / f"stems-{name}"
        if all((out / f"{s}.wav").exists() for s in STEM_NAMES):
            continue
        source = v.get("reuse_stems_from")
        if source:
            out.mkdir(parents=True, exist_ok=True)
            for s in STEM_NAMES:
                shutil.copyfile(d / source / f"{s}.wav", out / f"{s}.wav")
        print(f"separando {tid} con {name}…", flush=True)
        subprocess.run(
            [v["python"], str(script), v["models_json"], v["model"], "1" if v.get("drum_pieces") else "0", str(d / "mix.wav"), str(out)],
            check=True,
        )


def transcribe_engine(cfg: Config, name: str) -> None:
    """Runs a whole-mix engine (cfg 'variants') on every mix; output engine-<name>_raw.json. Skips finished tracks."""
    v = cfg.variant(name)
    script = Path(__file__).resolve().parents[2] / "scripts" / "transcribe_engine.py"
    for tid in cfg.tracks:
        d = track_dir(cfg, tid)
        raw = d / f"engine-{name}_raw.json"
        if raw.exists() and '"beats"' in raw.read_text(encoding="utf-8"):       # older files lack the beat grid
            continue
        print(f"transcribiendo {tid} con {name}…", flush=True)
        subprocess.run([v["python"], str(script), v["models_json"], v["engine"], str(d / "mix.wav"), str(raw)], check=True)


class Baseline:
    """Runs the Kotlin pipeline through ``gradle :core:audio:bench`` for all tracks in one go."""

    def __init__(self, variant: str):
        """[variant] is "mix", "stems" or "stems-<name>" for a separation setup from the config's 'variants'."""
        assert variant in ("mix", "stems") or variant.startswith(("stems-", "engine-", "fusion-"))
        self.variant = variant
        self.name = f"baseline-{variant}"

    def output_path(self, cfg: Config, tid: str) -> Path:
        return track_dir(cfg, tid) / f"baseline_{self.variant}.json"

    def run(self, cfg: Config, track_ids: list[str]) -> dict[str, Output]:
        todo = [t for t in track_ids if not self.output_path(cfg, t).exists()]
        if todo:
            self._kotlin(cfg, todo)
        return {t: read_notes_json(self.output_path(cfg, t)) for t in track_ids}

    def _kotlin(self, cfg: Config, tracks: list[str]) -> None:
        worker = Path(__file__).resolve().parents[2] / "scripts" / "bp_worker.py"
        jobs: list[str] = [cfg.tool("bench_python"), str(worker), cfg.tool("basic_pitch_model")]
        for tid in tracks:
            d = track_dir(cfg, tid)
            if self.variant.startswith("fusion-"):
                f = cfg.variant(self.variant[len("fusion-"):])["fusion"]
                rules = str(Path(__file__).resolve().parents[2] / f["rules"]) if f.get("rules") else ""
                src = "@@".join([str(d / f"engine-{f['engine']}_raw.json"), str(d / f["candidates"]), rules])
            else:
                src = d / "mix.wav" if self.variant == "mix" else d / (self.variant + "_raw.json" if self.variant.startswith("engine-") else self.variant)
            jobs += [self.variant.split("-")[0], str(src), str(self.output_path(cfg, tid))]
        env = dict(os.environ, JAVA_HOME=cfg.tool("java_home"), GRADLE_USER_HOME=cfg.tool("gradle_user_home"))
        args = " ".join(f'"{a}"' for a in jobs)
        subprocess.run(
            [cfg.tool("gradle"), ":core:audio:bench", f"--args={args}", "-q", *os.environ.get("PINTABENCH_GRADLE_ARGS", "").split()],
            cwd=cfg.tool("project_dir"), env=env, check=True,
        )
