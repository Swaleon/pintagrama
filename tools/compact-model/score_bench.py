"""Scores a compact model on the transcription bench (bass, drums and the multi-instrument mean of the bench).

  1. With the python that has torch:      python bench_infer.py <best.pt> <name>        (writes <bench-work>/<Track>/compact_<name>.json)
  2. With the bench python (mir_eval):    python score_bench.py <name>                  (writes results/compact-<name>.json/.md)

The bench's `other` class stays empty, as this model writes no other instruments: compare bass and drums with
`results/baseline-engine-muscriptor-small.md` (bass 47.2 %, drums 56.5 %), not the multi-instrument mean.
"""
from __future__ import annotations

import json
import sys
from datetime import date
from pathlib import Path

import numpy as np

BENCH = Path(__file__).resolve().parents[1] / "transcription-bench"
sys.path.insert(0, str(BENCH))

from pintabench import report  # noqa: E402
from pintabench.config import Config  # noqa: E402
from pintabench.scoring import score_system  # noqa: E402
from pintabench.systems import baseline  # noqa: E402


def main(name: str) -> int:
    cfg = Config.load(None)
    outputs = {}
    for tid in cfg.tracks:
        raw = json.loads((baseline.track_dir(cfg, tid) / f"compact_{name}.json").read_text(encoding="utf-8"))
        labels = {"bass": "bass-electric", "drums": "drums"}
        outputs[tid] = {labels[k]: np.array(v, dtype=float).reshape(-1, 4)[:, :3] for k, v in raw.items() if k in labels}
    result = score_system(cfg, f"compact-{name}", outputs)
    result["date"] = date.today().isoformat()
    report.write(cfg, f"compact-{name}", result)
    print(report.markdown(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1]))
