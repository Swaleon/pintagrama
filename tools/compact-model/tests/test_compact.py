import json
import sys
from pathlib import Path

import numpy as np
import torch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from compact.data import Example, Features, Targets, find_examples, load_config  # noqa: E402
from compact.decode import decode, onset_f1  # noqa: E402
from compact.model import CompactNet  # noqa: E402
from train import loss_fn, main as train_main  # noqa: E402

CFG = load_config()
SMALL = json.loads(json.dumps(CFG))
SMALL["model"].update({"convChannels": [4, 8], "recurrent": 16, "layers": 1})
SMALL["training"].update({"cropSeconds": 2.0, "batchSize": 2, "stepsPerEpoch": 4, "epochs": 2})


def write_example(folder: Path, seconds: float = 4.0) -> None:
    folder.mkdir(parents=True)
    import wave
    rate = CFG["audio"]["sampleRate"]
    t = np.arange(int(seconds * rate)) / rate
    x = 0.3 * np.sin(2 * np.pi * 55 * t) * (t % 0.5 < 0.25)
    with wave.open(str(folder / "mix.wav"), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes((x * 32767).astype(np.int16).tobytes())
    notes = {"electric_bass": [[k * 0.5, k * 0.5 + 0.25, 33, 90] for k in range(int(seconds / 0.5))],
             "drums": [[k * 0.5, k * 0.5 + 0.03, 36, 100] for k in range(int(seconds / 0.5))]}
    (folder / "notes.json").write_text(json.dumps(notes), encoding="utf-8")


def test_targets_mark_onsets_frames_and_drum_classes():
    tg = Targets(CFG)
    y = tg.build({"bass": [[0.5, 1.0, 40, 90]], "drums": [[0.2, 0.25, 38, 90], [0.4, 0.45, 99, 90]]}, 100, 10.0)
    p = 40 - CFG["bass"]["lowMidi"]
    assert y["onset"][5, p] == 1 and y["onset"].sum() == 1
    assert y["frame"][5:10, p].sum() == 5 and y["frame"].sum() == 5
    assert y["drums"][2, tg.classes.index("snare")] == 1 and y["drums"].sum() == 1, "la nota 99 no es de ninguna clase"


def test_decode_recovers_the_notes_that_the_targets_describe():
    tg, fps = Targets(CFG), 20.0
    notes = {"bass": [[0.5, 1.5, 36, 90], [2.0, 2.5, 43, 90]], "drums": [[1.0, 1.03, 36, 90], [1.5, 1.53, 38, 90]]}
    y = tg.build(notes, 80, fps)
    got = decode({k: v.numpy() for k, v in y.items()}, CFG, fps)
    assert [(round(a, 2), n) for a, _, n, _ in got["bass"]] == [(0.5, 36), (2.0, 43)]
    assert [(round(a, 2), n) for a, _, n, _ in got["drums"]] == [(1.0, 36), (1.5, 38)]


def test_onset_f1_counts_matches_within_the_tolerance_once():
    ref = [[1.0, 1.2, 40, 90], [2.0, 2.2, 43, 90]]
    assert onset_f1(ref, [[1.03, 1.2, 40, 90], [2.0, 2.2, 43, 90]], 0.05, True) == 1.0
    assert onset_f1(ref, [[1.03, 1.2, 41, 90]], 0.05, True) == 0.0            # wrong pitch
    assert onset_f1(ref, [[1.03, 1.2, 41, 90]], 0.05, False) > 0.0           # onsets only
    assert onset_f1(ref, [[1.0, 1.2, 40, 90], [1.01, 1.2, 40, 90]], 0.05, True) < 1.0   # one reference matches once


def test_the_network_has_the_shapes_of_the_targets():
    net = CompactNet(SMALL)
    out = net(torch.zeros(2, 50, SMALL["audio"]["mels"]))
    pitches = SMALL["bass"]["highMidi"] - SMALL["bass"]["lowMidi"] + 1
    assert out["onset"].shape == (2, 50, pitches) == out["frame"].shape
    assert out["drums"].shape == (2, 50, len(SMALL["drums"]["classes"]))


def test_a_batch_can_be_overfitted(tmp_path):
    write_example(tmp_path / "a")
    ft, tg = Features(SMALL), Targets(SMALL)
    ex = Example(tmp_path / "a", SMALL, ft, tg)
    x, y = ex.crop(int(2.0 * ft.frames_per_second), np.random.default_rng(0))
    x, y = x.unsqueeze(0), {k: v.unsqueeze(0) for k, v in y.items()}
    torch.manual_seed(0)
    net = CompactNet(SMALL)
    opt = torch.optim.AdamW(net.parameters(), lr=0.01)
    first = last = 0.0
    for i in range(40):
        opt.zero_grad()
        loss = loss_fn(net(x), y, 8.0)
        loss.backward()
        opt.step()
        first = float(loss) if i == 0 else first
        last = float(loss)
    assert last < 0.5 * first, (first, last)


def test_training_runs_and_resumes(tmp_path):
    for n in ("a", "b", "c"):
        write_example(tmp_path / "data" / n)
    cfg_path = tmp_path / "small.json"
    cfg_path.write_text(json.dumps(SMALL), encoding="utf-8")
    assert len(find_examples(tmp_path / "data")) == 3
    args = ["--data", str(tmp_path / "data"), "--out", str(tmp_path / "run"), "--config", str(cfg_path)]
    assert train_main(args) == 0
    assert (tmp_path / "run" / "best.pt").exists() and (tmp_path / "run" / "last.pt").exists()
    assert train_main(args + ["--epochs", "3"]) == 0                        # resumes at epoch 3 of 3: one more epoch
    from infer import transcribe
    out = transcribe(tmp_path / "run" / "best.pt", tmp_path / "data" / "a" / "mix.wav")
    assert set(out) == {"bass", "drums"}
