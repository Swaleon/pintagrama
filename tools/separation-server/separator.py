"""Splits a song into stems. The real work is done by Demucs; the interface lets the rest of the server be tested
without installing PyTorch."""
from __future__ import annotations

import bisect
import wave
import json
from pathlib import Path
from typing import Callable, Protocol

import numpy as np

STEMS = ("vocals", "bass", "drums", "other")

# What the phone needs: mono, 22.05 kHz, 16 bit. Pitch detection does not benefit from more.
OUTPUT_RATE = 22050

Progress = Callable[[float, str], None]


class Separator(Protocol):
    name: str
    device: str

    def separate(self, audio_path: Path, out_dir: Path, progress: Progress) -> dict[str, Path]:
        """Writes one WAV per stem into [out_dir] and returns their paths keyed by stem name."""


def write_wav_mono16(path: Path, samples: np.ndarray, rate: int) -> None:
    """Writes float samples in -1..1 as a 16 bit mono WAV."""
    pcm = (np.clip(samples, -1.0, 1.0) * 32767.0).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm.tobytes())


def read_wav(path: Path) -> tuple[np.ndarray, int]:
    """Reads a PCM WAV into a float array of shape (frames, channels)."""
    with wave.open(str(path), "rb") as w:
        rate = w.getframerate()
        channels = w.getnchannels()
        width = w.getsampwidth()
        raw = w.readframes(w.getnframes())
    if width == 2:
        data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    elif width == 4:
        data = np.frombuffer(raw, dtype="<i4").astype(np.float32) / 2147483648.0
    elif width == 1:
        data = (np.frombuffer(raw, dtype=np.uint8).astype(np.float32) - 128.0) / 128.0
    else:
        raise ValueError(f"Formato de WAV no admitido ({width * 8} bits)")
    return data.reshape(-1, channels), rate


class DemucsSeparator:
    """Hybrid Transformer Demucs (htdemucs): vocals, bass, drums and other. Heavy imports happen on first use."""

    name = "demucs"

    def __init__(self, model: str = "htdemucs", device: str | None = None):
        self.model_name = model
        self._model = None
        self.device = device or "auto"

    def _load(self):
        if self._model is not None:
            return
        import torch
        from demucs.pretrained import get_model

        if self.device == "auto":
            self.device = "cuda" if torch.cuda.is_available() else "cpu"
        self._model = get_model(self.model_name)
        self._model.to(self.device)
        self._model.eval()

    def separate(self, audio_path: Path, out_dir: Path, progress: Progress) -> dict[str, Path]:
        import torch
        import torchaudio
        from demucs.apply import apply_model

        progress(0.02, "Cargando el modelo de separación…")
        self._load()
        model = self._model
        samples, rate = read_wav(audio_path)
        wav = torch.from_numpy(samples.T.copy())                     # (channels, frames)
        if wav.shape[0] == 1:
            wav = wav.repeat(2, 1)                                   # Demucs wants stereo
        elif wav.shape[0] > 2:
            wav = wav[:2]
        if rate != model.samplerate:
            wav = torchaudio.functional.resample(wav, rate, model.samplerate)
        reference = wav.mean(0)
        wav = (wav - reference.mean()) / (reference.std() + 1e-8)

        progress(0.10, "Separando las pistas (en CPU puede tardar varios minutos)…")
        with torch.no_grad():
            sources = apply_model(model, wav[None], device=self.device, split=True, overlap=0.25, progress=False)[0]
        sources = sources * (reference.std() + 1e-8) + reference.mean()

        progress(0.90, "Preparando las pistas…")
        out: dict[str, Path] = {}
        for index, name in enumerate(model.sources):
            mono = sources[index].mean(0, keepdim=True)
            mono = torchaudio.functional.resample(mono, model.samplerate, OUTPUT_RATE)[0].cpu().numpy()
            path = out_dir / f"{name}.wav"
            write_wav_mono16(path, mono, OUTPUT_RATE)
            out[name] = path
        missing = [s for s in STEMS if s not in out]
        if missing:
            raise RuntimeError(f"El modelo no devolvió las pistas: {', '.join(missing)}")
        return out


# ---------------------------------------------------------------------------------------------- RoFormer models

def overlap_add(audio: np.ndarray, chunk: int, hop: int, apply: Callable[[np.ndarray], np.ndarray],
                progress: Progress | None = None) -> np.ndarray:
    """Runs [apply] over overlapping windows of [audio] (channels, frames) and blends the results.

    [apply] maps a (channels, chunk) block to (outputs, channels, chunk). Blocks are cross-faded with a Hann window,
    so a model that only accepts a fixed length can process any duration and the seams do not click.
    """
    if hop <= 0 or hop > chunk:
        raise ValueError("hop debe estar entre 1 y chunk")
    channels, frames = audio.shape
    padded = frames + max(0, chunk - frames)
    steps = max(1, -(-(padded - chunk) // hop) + 1)
    total = (steps - 1) * hop + chunk
    padded_audio = np.zeros((channels, total), dtype=np.float32)
    padded_audio[:, :frames] = audio
    window = np.hanning(chunk + 2)[1:-1].astype(np.float32)
    out = None
    weight = np.zeros(total, dtype=np.float32)
    for i in range(steps):
        start = i * hop
        block = apply(padded_audio[:, start:start + chunk])
        if out is None:
            out = np.zeros((block.shape[0], channels, total), dtype=np.float32)
        out[:, :, start:start + chunk] += block * window
        weight[start:start + chunk] += window
        if progress:
            progress((i + 1) / steps, "")
    return (out / np.maximum(weight, 1e-8))[:, :, :frames]


def load_model_registry(path: Path | None) -> dict:
    """Reads the separation models the server may offer. No file means only the built-in Demucs."""
    if path is None:
        return {}
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if data.get("version") != 1:
        raise ValueError(f"Versión de models.json no admitida: {data.get('version')}")
    return data


def beat_grid_json(grid) -> dict:
    """A muscriptor BeatGrid as the JSON the phone reads (see BeatGrid.kt)."""
    import numpy as np

    beats = grid.beats
    if beats is None:                                  # hand-built grid: lay the beats on the straight line
        step = 60.0 / grid.bpm
        beats = np.arange(grid.first_downbeat, grid.first_downbeat + 600 * step, step)
    return {
        "bpm": float(grid.bpm),
        "beatsPerBar": None if grid.beats_per_bar is None else int(grid.beats_per_bar),
        "firstDownbeat": float(grid.first_downbeat),
        "beats": [round(float(b), 4) for b in beats],
        "steady": bool(grid.steady),
        "onsetDelay": None if grid.onset_delay is None else float(grid.onset_delay),
    }


class BeatTracker:
    """Finds the beats, downbeats and meter of a recording with Beat This! (MIT), through muscriptor's wrapper."""

    name = "beat-this"

    def __init__(self, checkpoint: str = "final0", device: str = "cpu"):
        self.checkpoint = checkpoint
        self.device = device

    def track(self, audio_path: Path) -> dict | None:
        import torch
        from muscriptor.utils.beats import BeatDetectionError, detect_grid

        samples, rate = read_wav(audio_path)
        try:
            grid = detect_grid(torch.from_numpy(samples.T.copy()), rate, self.checkpoint, self.device)
        except BeatDetectionError:
            return None
        return beat_grid_json(grid)


class MuscriptorTranscriber:
    """Whole-mix, multi-instrument transcription with MuScriptor (code MIT, weights CC BY-NC 4.0: personal use only).

    Returns the notes of every instrument it hears, as {instrument group: [[start s, end s, midi, velocity], ...]}.
    The weights are gated on Hugging Face: accept the licence there and log in (`hf auth login`) before the first run.
    """

    def __init__(self, name: str, spec: dict, device: str | None = None):
        self.name = name
        self.spec = spec
        self.device = device or "cpu"
        self._model = None

    def _load(self):
        if self._model is not None:
            return
        from muscriptor import TranscriptionModel

        self._model = TranscriptionModel.load_model(self.spec.get("weights", "small"), device=self.device)

    def transcribe(self, audio_path: Path, progress: Progress) -> dict:
        """{"instruments": {group: [[start, end, midi, velocity], ...]}, "beats": {...} or None}."""
        from muscriptor.events import NoteEndEvent, NoteStartEvent, ProgressEvent

        progress(0.02, "Cargando el modelo de transcripción…")
        self._load()
        velocity = int(self.spec.get("velocity", 90))
        starts = {}
        notes: dict[str, list[list[float]]] = {}
        for event in self._model.transcribe(
            audio_path,
            cfg_coef=float(self.spec.get("cfgCoef", 1.0)),
            beam_size=int(self.spec.get("beamSize", 1)),
        ):
            if isinstance(event, NoteStartEvent):
                starts[event.index] = event
            elif isinstance(event, NoteEndEvent):
                start = starts.pop(event.start_event_index, event.start_event)
                notes.setdefault(start.instrument, []).append(
                    [round(start.start_time, 4), round(max(event.end_time, start.start_time + 0.03), 4), int(start.pitch), velocity]
                )
            elif isinstance(event, ProgressEvent) and event.total:
                progress(0.05 + 0.9 * event.completed / event.total, "Transcribiendo…")
        for rows in notes.values():
            rows.sort()
        beats = None
        if self.spec.get("beats", True):
            grid = self._model.detect_beat_grid_for(audio_path, "best-effort")
            if grid is not None:
                onsets = [row[0] for rows in notes.values() for row in rows]
                beats = beat_grid_json(grid.with_onset_delay(onsets))
        return {"instruments": notes, "beats": beats}


def merge_hits(existing: list, extra: list, tolerance: float) -> list:
    """Adds the hits of [extra] that no hit of [existing] already has within [tolerance] seconds; sorted by start."""
    starts = sorted(row[0] for row in existing)
    merged = [list(row) for row in existing]
    for row in sorted(extra):
        i = bisect.bisect_left(starts, row[0])
        near = [abs(starts[j] - row[0]) for j in (i - 1, i) if 0 <= j < len(starts)]
        if not near or min(near) > tolerance:
            merged.append(list(row))
    merged.sort()
    return merged


class CompactDrums:
    """Drum hits from the small model trained in tools/compact-model (own synthetic data, no licence restriction).

    The spec names the checkpoint and the folder with the model code; the hits are united with the engine's own drums.
    """

    def __init__(self, spec: dict):
        self.spec = spec
        self.tolerance = float(spec.get("toleranceSec", 0.05))
        self._code = Path(spec.get("code", Path(__file__).resolve().parent.parent / "compact-model"))
        self._checkpoint = Path(spec["checkpoint"])

    def hits(self, audio_path: Path) -> list:
        import sys

        if str(self._code) not in sys.path:
            sys.path.insert(0, str(self._code))
        from infer import transcribe

        return transcribe(self._checkpoint, audio_path)["drums"]

    def merge_into(self, notes: dict, audio_path: Path) -> dict:
        instruments = notes.setdefault("instruments", {})
        instruments["drums"] = merge_hits(instruments.get("drums", []), self.hits(audio_path), self.tolerance)
        return notes


def resolve_spec(spec: dict) -> dict:
    """Fills a models.json entry from the training config (YAML) published with its checkpoint, when it names one.

    The YAML gives the architecture arguments, sample rate, chunk size, overlap and stem order exactly as the
    checkpoint was trained; anything written in the entry itself wins over the YAML.
    """
    if "config" not in spec:
        return spec
    import yaml

    class Loader(yaml.SafeLoader):
        pass

    Loader.add_constructor("tag:yaml.org,2002:python/tuple", lambda loader, node: tuple(loader.construct_sequence(node)))
    cfg = yaml.load(Path(spec["config"]).read_text(encoding="utf-8"), Loader=Loader)
    model = dict(cfg["model"])
    for training_only in ("multi_stft_resolution_loss_weight", "multi_stft_resolutions_window_sizes", "multi_stft_hop_size",
                          "multi_stft_normalized", "use_torch_checkpoint"):
        model.pop(training_only, None)
    filled = {
        "model": model,
        "sampleRate": cfg["audio"]["sample_rate"],
        "chunkSize": cfg["audio"]["chunk_size"],
        "overlap": 1.0 - 1.0 / cfg["inference"]["num_overlap"],
        "stems": list(cfg["training"]["instruments"]),
    }
    filled.update({k: v for k, v in spec.items() if k != "config"})
    return filled


def build_roformer(cls, kwargs: dict):
    """Builds a RoFormer from checkpoint arguments, adapting the ones the installed bs-roformer no longer takes.

    ZFTurbo's framework trains with options that lucidrains' package does not expose: the hidden width of the mask
    MLP (`mlp_expansion_factor`, applied here by wrapping MaskEstimator), linear transformers and skip connections
    (only the "off" values can be reproduced; anything else is refused instead of loading wrong weights).
    """
    import inspect
    from functools import partial

    kwargs = dict(kwargs)
    accepted = inspect.signature(cls.__init__).parameters
    expansion = kwargs.pop("mlp_expansion_factor", None) if "mlp_expansion_factor" not in accepted else None
    for name, off in (("linear_transformer_depth", 0), ("skip_connection", False)):
        if name not in accepted and name in kwargs:
            if kwargs.pop(name) != off:
                raise ValueError(f"Este checkpoint usa «{name}», que la versión instalada de bs-roformer no admite")
    unknown = [k for k in kwargs if k not in accepted]
    if unknown:
        raise ValueError(f"Argumentos no admitidos por bs-roformer: {', '.join(unknown)}")
    if expansion is None:
        return cls(**kwargs)
    import importlib

    module = importlib.import_module(cls.__module__)
    original = module.MaskEstimator
    module.MaskEstimator = partial(original, mlp_expansion_factor=expansion)
    try:
        return cls(**kwargs)
    finally:
        module.MaskEstimator = original


class RoformerSeparator:
    """Band-split / Mel-band RoFormer checkpoints (the lucidrains architecture, as trained with ZFTurbo's framework).

    Everything that depends on the checkpoint (architecture, sizes, stem names, chunking) comes from its entry in
    models.json, so a different checkpoint is a different entry and not a code change. Heavy imports happen on use.
    """

    def __init__(self, name: str, spec: dict, device: str | None = None):
        self.name = name
        self.spec = resolve_spec(spec)
        self.device = device or "auto"
        self._model = None
        self.stems = list(self.spec["stems"])

    def _load(self):
        if self._model is not None:
            return
        import torch
        import bs_roformer

        if self.device == "auto":
            self.device = "cuda" if torch.cuda.is_available() else "cpu"
        classes = {"bs_roformer": bs_roformer.BSRoformer, "mel_band_roformer": bs_roformer.MelBandRoformer}
        arch = self.spec["architecture"]
        if arch not in classes:
            raise ValueError(f"Arquitectura no admitida: {arch} (admitidas: {', '.join(classes)})")
        model = build_roformer(classes[arch], self.spec["model"])
        state = torch.load(self.spec["checkpoint"], map_location="cpu", weights_only=True)
        model.load_state_dict(state)
        self._model = model.to(self.device).eval()

    def _run(self, wav: np.ndarray, progress: Progress, lo: float, hi: float) -> np.ndarray:
        """wav (channels, frames) at the model rate -> (stems, channels, frames)."""
        import torch

        chunk = int(self.spec["chunkSize"])
        hop = max(1, int(chunk * (1.0 - float(self.spec["overlap"]))))

        def apply(block: np.ndarray) -> np.ndarray:
            with torch.no_grad():
                y = self._model(torch.from_numpy(block[None]).to(self.device))
            y = y.cpu().numpy()[0]
            return y[None] if y.ndim == 2 else y

        return overlap_add(wav, chunk, hop, apply, lambda f, _m: progress(lo + (hi - lo) * f, "Separando las pistas…"))

    def separate(self, audio_path: Path, out_dir: Path, progress: Progress) -> dict[str, Path]:
        import torch
        import torchaudio

        progress(0.02, "Cargando el modelo de separación…")
        self._load()
        samples, rate = read_wav(audio_path)
        wav = torch.from_numpy(samples.T.copy())
        if wav.shape[0] == 1:
            wav = wav.repeat(2, 1)
        elif wav.shape[0] > 2:
            wav = wav[:2]
        model_rate = int(self.spec["sampleRate"])
        if rate != model_rate:
            wav = torchaudio.functional.resample(wav, rate, model_rate)
        sources = self._run(wav.numpy().astype(np.float32), progress, 0.10, 0.90)

        progress(0.90, "Preparando las pistas…")
        out: dict[str, Path] = {}
        for index, stem in enumerate(self.stems):
            mono = torch.from_numpy(sources[index].mean(0, keepdims=True))
            mono = torchaudio.functional.resample(mono, model_rate, OUTPUT_RATE)[0].numpy()
            path = out_dir / f"{stem}.wav"
            write_wav_mono16(path, mono, OUTPUT_RATE)
            out[stem] = path
        missing = [s for s in STEMS if s not in out]
        if missing:
            raise RuntimeError(f"El modelo no devolvió las pistas: {', '.join(missing)}")
        return out


class DemucsDrumSplitter:
    """Drum pieces with a Demucs-type checkpoint (the DrumSep model of inagoy: kick, snare, cymbals, toms).

    The checkpoint is a Python pickle: it can run code when loaded, so only load files you downloaded from a source
    you trust. Piece names come from the model itself (the DrumSep one names them in Spanish: bombo, redoblante,
    platillos, toms); the entry's "pieceNames" renames them to the ones the app's configuration knows.
    """

    def __init__(self, name: str, spec: dict, device: str | None = None):
        self.name = name
        self.spec = spec
        self.device = device or "auto"
        self._model = None

    def _load(self):
        if self._model is not None:
            return
        import torch
        from demucs.states import load_model

        if self.device == "auto":
            self.device = "cuda" if torch.cuda.is_available() else "cpu"
        package = torch.load(self.spec["checkpoint"], map_location="cpu", weights_only=False)
        self._model = load_model(package).to(self.device).eval()

    def separate(self, audio_path: Path, out_dir: Path, progress: Progress) -> dict[str, Path]:
        import torch
        import torchaudio
        from demucs.apply import apply_model

        self._load()
        model = self._model
        samples, rate = read_wav(audio_path)
        wav = torch.from_numpy(samples.T.copy())
        if wav.shape[0] == 1:
            wav = wav.repeat(2, 1)
        elif wav.shape[0] > 2:
            wav = wav[:2]
        if rate != model.samplerate:
            wav = torchaudio.functional.resample(wav, rate, model.samplerate)
        reference = wav.mean(0)
        wav = (wav - reference.mean()) / (reference.std() + 1e-8)
        with torch.no_grad():
            sources = apply_model(model, wav[None], device=self.device, split=True, overlap=0.25, progress=False)[0]
        sources = sources * (reference.std() + 1e-8) + reference.mean()
        out: dict[str, Path] = {}
        names = self.spec.get("pieceNames", {})
        for index, piece in enumerate(model.sources):
            piece = names.get(piece, piece)
            mono = torchaudio.functional.resample(sources[index].mean(0, keepdim=True), model.samplerate, OUTPUT_RATE)[0]
            path = out_dir / f"drums_{piece}.wav"
            write_wav_mono16(path, mono.cpu().numpy(), OUTPUT_RATE)
            out[f"drums_{piece}"] = path
        return out


def build_drum_splitter(spec: dict, device: str | None = None):
    """The splitter for the architecture a models.json entry names."""
    kinds = {"demucs": DemucsDrumSplitter, "bs_roformer": DrumPieceSplitter, "mel_band_roformer": DrumPieceSplitter}
    architecture = spec.get("architecture")
    if architecture not in kinds:
        raise ValueError(f"Arquitectura de piezas de batería no admitida: {architecture} (admitidas: {', '.join(kinds)})")
    return kinds[architecture]("drum-pieces", spec, device)


class DrumPieceSplitter(RoformerSeparator):
    """Splits the drum stem into kick, snare, toms, hi-hat and cymbals (or whatever pieces its entry names)."""

    def separate(self, audio_path: Path, out_dir: Path, progress: Progress) -> dict[str, Path]:
        import torch
        import torchaudio

        self._load()
        samples, rate = read_wav(audio_path)
        wav = torch.from_numpy(samples.T.copy())
        if wav.shape[0] == 1:
            wav = wav.repeat(2, 1)
        model_rate = int(self.spec["sampleRate"])
        if rate != model_rate:
            wav = torchaudio.functional.resample(wav, rate, model_rate)
        sources = self._run(wav.numpy().astype(np.float32), progress, 0.0, 1.0)
        out: dict[str, Path] = {}
        for index, piece in enumerate(self.stems):
            mono = torch.from_numpy(sources[index].mean(0, keepdims=True))
            mono = torchaudio.functional.resample(mono, model_rate, OUTPUT_RATE)[0].numpy()
            path = out_dir / f"drums_{piece}.wav"
            write_wav_mono16(path, mono, OUTPUT_RATE)
            out[f"drums_{piece}"] = path
        return out
