"""Writes the results of a system as JSON (for comparing versions) and as a Markdown table (for people)."""
from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from .config import Config

RESULTS = Path(__file__).resolve().parents[1] / "results"


def write(cfg: Config, name: str, result: dict[str, Any]) -> None:
    RESULTS.mkdir(exist_ok=True)
    (RESULTS / f"{name}.json").write_text(json.dumps(result, indent=1, ensure_ascii=False), encoding="utf-8")
    (RESULTS / f"{name}.md").write_text(markdown(result), encoding="utf-8")


def pct(x: float) -> str:
    return f"{100 * x:.1f}%"


def markdown(result: dict[str, Any]) -> str:
    s = result["summary"]
    lines = [f"## {result['system']} · {result['bench']} · {result.get('date', '')}", ""]
    if "any_pitched_onset_f1" in s:
        lines += ["| Métrica (todas las notas con altura, sin separar instrumentos) | P | R | F1 |", "|---|---|---|---|"]
        for key, label in (("onset", "Inicio ±50 ms"), ("onset_offset", "Inicio ±50 ms y final")):
            lines.append(
                f"| {label} | {pct(s[f'any_pitched_{key}_precision'])} | {pct(s[f'any_pitched_{key}_recall'])} | {pct(s[f'any_pitched_{key}_f1'])} |"
            )
        lines += ["", "Recuperación de inicios por clase de instrumento (media de pistas donde aparece):", ""]
        by_class: dict[str, list[float]] = {}
        for t in result["tracks"].values():
            for cls, v in t["recall_by_class"].items():
                by_class.setdefault(cls, []).append(v["recall_onset"])
        lines += ["| Clase | Recall inicio |", "|---|---|"]
        lines += [f"| {c} | {pct(sum(v) / len(v))} ({len(v)} pistas) |" for c, v in sorted(by_class.items())]
    else:
        lines += ["| Pista separada | F1 inicio ±50 ms | F1 inicio+final | (diagnóstico) F1 inicio ±100 ms |", "|---|---|---|---|"]
        for stem in ("bass", "other", "drums"):
            end = pct(s[f"{stem}_onset_offset_f1"]) if f"{stem}_onset_offset_f1" in s else "—"
            loose = pct(s[f"{stem}_onset_loose_f1"]) if f"{stem}_onset_loose_f1" in s else "—"
            lines.append(f"| {stem} | {pct(s[f'{stem}_onset_f1'])} | {end} | {loose} |")
        d = s["instrument_detection"]
        lines += [
            "",
            f"- F1 multi-instrumento (media de bajo, resto y batería): **{pct(s['multi_instrument_f1'])}**",
            f"- Fuga hacia otro instrumento: bajo {pct(s['bass_leakage'])}, resto {pct(s['other_leakage'])}",
            f"- Detección de instrumentos: P {pct(d['p'])} · R {pct(d['r'])} · F1 {pct(d['f'])} (tp {d['tp']}, fp {d['fp']}, fn {d['fn']})",
            f"- Notas de voz inventadas (BabySlakh no tiene voz): {s['vocals_notes_invented']}",
        ]
    return "\n".join(lines) + "\n"
