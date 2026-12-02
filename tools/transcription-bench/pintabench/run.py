"""Command line of the bench: ``python -m pintabench.run <prepare|separate|baseline|score> [--config path]``."""
from __future__ import annotations

import argparse
import json
import sys
from datetime import date

from . import report
from .config import Config
from .scoring import score_system
from .systems import baseline


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="pintabench")
    ap.add_argument("step", choices=["prepare", "separate", "baseline", "score", "mv2h", "tab", "tab-tune"])
    ap.add_argument("--config", default=None)
    ap.add_argument("--costs", default=None, help="tab: archivo .properties con los costes de la digitación")
    ap.add_argument("--name", default="baseline", help="tab: nombre del resultado (results/tab-<name>.*)")
    ap.add_argument("--variant", default=None, help="separación alternativa de bench.json ('variants'), p. ej. roformer")
    args = ap.parse_args(argv)
    cfg = Config.load(args.config)

    if args.step == "prepare":
        baseline.prepare(cfg)
    elif args.step == "separate":
        baseline.prepare(cfg)
        if args.variant and "engine" in cfg.variant(args.variant):
            baseline.transcribe_engine(cfg, args.variant)
        elif args.variant:
            baseline.separate_variant(cfg, args.variant)
        else:
            baseline.separate(cfg)
    elif args.step == "baseline":
        baseline.prepare(cfg)
        v = cfg.variant(args.variant) if args.variant else {}
        kind = "fusion" if "fusion" in v else "engine" if "engine" in v else "stems"
        for variant in ((f"{kind}-{args.variant}",) if args.variant else ("mix", "stems")):
            system = baseline.Baseline(variant)
            outputs = system.run(cfg, cfg.tracks)
            result = score_system(cfg, system.name, outputs)
            result["date"] = date.today().isoformat()
            report.write(cfg, system.name, result)
            print(report.markdown(result))
    elif args.step == "tab-tune":
        from . import tab
        print("costes ajustados en", tab.tune(cfg))
    elif args.step == "tab":
        from . import tab
        from pathlib import Path
        print(tab.markdown(tab.evaluate(cfg, args.name, Path(args.costs) if args.costs else None)))
    elif args.step == "mv2h":
        from . import mv2h
        print(mv2h.markdown(mv2h.evaluate(cfg, args.variant)))
    elif args.step == "score":
        print(json.dumps({"tracks": cfg.tracks}, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
