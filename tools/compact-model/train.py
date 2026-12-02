"""Trains the compact bass + drums model.

  python train.py --data <dir> [<dir> ...] --out <run dir> [--config config/compact.json] [--epochs N]

Every `--data` folder holds examples (`<id>/mix.wav` + `<id>/notes.json`): tools/synthetic-data and tools/pseudo-label
produce exactly that. The last `validationShare` of the examples (by sorted name) is held out and scored every epoch with an
onset F1 (bass: with pitch; drums: onsets only). Checkpoints go to `<out>/last.pt` and `<out>/best.pt`; relaunching with the
same `--out` resumes. Estimated cost on the development machine (CPU, no GPU): see README.md.
"""
from __future__ import annotations

import argparse
import json
import time
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F

from compact.data import Example, Features, Targets, find_examples, load_config
from compact.decode import decode, onset_f1
from compact.model import CompactNet


def loss_fn(out: dict[str, torch.Tensor], y: dict[str, torch.Tensor], pos_weight: float) -> torch.Tensor:
    w = torch.tensor(pos_weight)
    return sum(F.binary_cross_entropy_with_logits(out[k], y[k], pos_weight=w) for k in ("onset", "frame", "drums"))


@torch.no_grad()
def predict(model: CompactNet, x: torch.Tensor) -> dict[str, np.ndarray]:
    model.eval()
    out = model(x.unsqueeze(0))
    return {k: torch.sigmoid(v)[0].numpy() for k, v in out.items()}


def evaluate(model: CompactNet, examples: list[Example], cfg: dict, fps: float) -> dict[str, float]:
    tol = cfg["evaluation"]["onsetToleranceSec"]
    bass, drums = [], []
    for ex in examples:
        notes = json.loads((ex.folder / "notes.json").read_text(encoding="utf-8"))
        est = decode(predict(model, ex.x), cfg, fps)
        ref_b = [n for k, v in notes.items() if cfg["bass"]["nameContains"] in k.lower() for n in v]
        ref_d = [n for k, v in notes.items() if cfg["drums"]["nameContains"] in k.lower() for n in v]
        for acc, r, e, pitch in ((bass, ref_b, est["bass"], True), (drums, ref_d, est["drums"], False)):
            s = onset_f1(r, e, tol, pitch)
            if s == s:
                acc.append(s)
    m = lambda v: float(np.mean(v)) if v else float("nan")   # noqa: E731
    return {"bass_f1": m(bass), "drums_f1": m(drums)}


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", nargs="+", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--config", default=None)
    ap.add_argument("--epochs", type=int, default=None)
    args = ap.parse_args(argv)
    cfg = load_config(args.config)
    t = cfg["training"]
    epochs = args.epochs or t["epochs"]
    torch.manual_seed(t["seed"])
    rng = np.random.default_rng(t["seed"])
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    features, targets = Features(cfg), Targets(cfg)
    folders = find_examples(*args.data)
    if len(folders) < 2:
        raise SystemExit("hacen falta al menos 2 ejemplos (mix.wav + notes.json)")
    examples = [Example(f, cfg, features, targets) for f in folders]
    n_val = max(1, int(len(examples) * t["validationShare"]))
    train, val = examples[:-n_val], examples[-n_val:]
    fps = features.frames_per_second
    frames = int(t["cropSeconds"] * fps)

    model = CompactNet(cfg)
    opt = torch.optim.AdamW(model.parameters(), lr=t["learningRate"], weight_decay=t["weightDecay"])
    start, best = 0, -1.0
    if (out / "last.pt").exists():
        ck = torch.load(out / "last.pt", weights_only=False)
        model.load_state_dict(ck["model"])
        opt.load_state_dict(ck["opt"])
        start, best = ck["epoch"] + 1, ck["best"]
        print(f"reanudando desde la época {start}", flush=True)
    print(f"{sum(p.numel() for p in model.parameters()):,} parámetros, {len(train)} de entrenamiento, {len(val)} de validación", flush=True)

    for epoch in range(start, epochs):
        model.train()
        started, total = time.time(), 0.0
        for _ in range(t["stepsPerEpoch"]):
            batch = [train[int(rng.integers(len(train)))].crop(frames, rng) for _ in range(t["batchSize"])]
            x = torch.stack([b[0] for b in batch])
            y = {k: torch.stack([b[1][k] for b in batch]) for k in ("onset", "frame", "drums")}
            opt.zero_grad()
            loss = loss_fn(model(x), y, t["positiveWeight"])
            loss.backward()
            opt.step()
            total += float(loss)
        scores = evaluate(model, val, cfg, fps)
        score = float(np.nanmean(list(scores.values())))
        print(f"época {epoch + 1}/{epochs}  pérdida {total / t['stepsPerEpoch']:.4f}  bajo {scores['bass_f1']:.3f}  "
              f"batería {scores['drums_f1']:.3f}  ({time.time() - started:.0f} s)", flush=True)
        if score > best:
            best = score
            torch.save({"model": model.state_dict(), "cfg": cfg}, out / "best.pt")
        torch.save({"model": model.state_dict(), "opt": opt.state_dict(), "epoch": epoch, "best": best}, out / "last.pt")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
