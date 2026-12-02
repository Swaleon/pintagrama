import csv
import json
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import pseudolabel as pl  # noqa: E402


def make_wav(path: Path, seconds: float = 2.0, rate: int = 8000) -> None:
    pl.write_wav(path, 0.3 * np.sin(2 * np.pi * 220 * np.arange(int(seconds * rate)) / rate).astype(np.float32), rate)


def test_a_folder_is_labelled_with_files_manifest_and_licence(tmp_path):
    src, out = tmp_path / "in", tmp_path / "out"
    src.mkdir()
    make_wav(src / "a.wav")
    make_wav(src / "b.wav", seconds=3.0)
    calls = []

    def fake(wav: Path) -> dict:
        calls.append(wav)
        return {"instruments": {"electric_bass": [[0.1, 0.4, 40, 90]]}, "beats": {}}

    rows = pl.label_folder(src, out, "muscriptor-small", fake, limit_seconds=1.0)
    assert len(rows) == 2 and len(calls) == 2
    for r in rows:
        d = out / r["id"]
        assert json.loads((d / "notes.json").read_text()) == {"electric_bass": [[0.1, 0.4, 40, 90]]}
        assert r["seconds"] == 1.0, "cortado al límite"
    manifest = list(csv.DictReader((out / "manifest.csv").open(encoding="utf-8")))
    assert len(manifest) == 2 and all("CC BY-NC" in m["label_licence"] for m in manifest)


def test_finished_files_are_not_labelled_again(tmp_path):
    src, out = tmp_path / "in", tmp_path / "out"
    src.mkdir()
    make_wav(src / "a.wav")
    count = []
    fake = lambda wav: (count.append(1), {"x": []})[1]  # noqa: E731
    pl.label_folder(src, out, "e", fake)
    pl.label_folder(src, out, "e", fake)
    assert len(count) == 1


def test_only_16_bit_wav_is_accepted(tmp_path):
    import wave
    p = tmp_path / "x.wav"
    with wave.open(str(p), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(1)
        w.setframerate(8000)
        w.writeframes(b"\x80" * 100)
    try:
        pl.read_mono(p, 0)
        raise AssertionError("debía rechazar 8 bits")
    except ValueError as e:
        assert "16 bits" in str(e)
