"""Seeded generator of small pop-style pieces: chords, arpeggios, pads, bass lines, melodies and drum patterns.

A piece is {"id", "seed", "tempo", "time": [n, d], "key": {...}, "tracks": [{"name", "program", "drums", "notes"}]}
with every note as [onset sec, offset sec, midi, velocity], the same layout the transcription bench uses.
"""
from __future__ import annotations

import random
from typing import Any

KICK, SNARE, HAT_CLOSED, HAT_OPEN, CRASH = 36, 38, 42, 46, 49


def _pick(rng: random.Random, span: list[int]) -> int:
    return rng.randint(span[0], span[1])


def _chord(scale: list[int], tonic: int, degree: int, size: int = 3) -> list[int]:
    """Stacked thirds on a scale degree, as midi numbers above [tonic]."""
    out = []
    for k in range(size):
        d = degree + 2 * k
        out.append(tonic + scale[d % 7] + 12 * (d // 7))
    return out


def _fit(midi: int, lo: int, hi: int) -> int:
    while midi < lo:
        midi += 12
    while midi > hi:
        midi -= 12
    return midi


def generate_piece(cfg: dict[str, Any], seed: int) -> dict[str, Any]:
    rng = random.Random(seed)
    p = cfg["pieces"]
    bars = rng.randint(*p["bars"])
    tempo = _pick(rng, p["tempo"])
    num, den = rng.choice(p["time"])
    beats_per_bar = num * 4 / den
    spb = 60.0 / tempo                      # seconds per quarter note
    tonic = _pick(rng, cfg["keys"]["tonic"])
    mode = rng.choice(cfg["keys"]["modes"])
    scale = cfg["scales"][mode]
    prog = rng.choice(cfg["progressions"][mode])

    names = list(cfg["always"])
    others = [n for n in cfg["instruments"] if n not in names]
    rng.shuffle(others)
    count = min(len(cfg["instruments"]), _pick(rng, p["instruments"]))
    names += others[: max(0, count - len(names))]

    tracks = []
    for name in names:
        spec = cfg["instruments"][name]
        program = rng.choice(spec["programs"])
        lo, hi = spec["range"]
        vlo, vhi = spec["velocity"]
        notes: list[list[float]] = []

        def add(beat: float, length: float, midi: int, vel_jitter: int = 8) -> None:
            vel = max(1, min(127, rng.randint(vlo, vhi) + rng.randint(-vel_jitter, vel_jitter)))
            on = beat * spb
            notes.append([round(on, 4), round(on + max(0.05, length * spb * .95), 4), int(midi), vel])

        for bar in range(bars):
            degree = prog[bar % len(prog)]
            start = bar * beats_per_bar
            chord = _chord(scale, tonic, degree)
            role = spec["role"]
            if role == "chords":
                for m in chord:
                    add(start, beats_per_bar, _fit(m + 12, lo, hi))
            elif role == "pad":
                for m in chord:
                    add(start, beats_per_bar, _fit(m + 12, lo, hi), 4)
            elif role == "arpeggio":
                steps = int(beats_per_bar * 2)
                order = [chord[i % 3] for i in range(steps)]
                for i, m in enumerate(order):
                    add(start + i * .5, .5, _fit(m + 12 * (i % 3 == 2), lo, hi))
            elif role == "bass":
                root = _fit(chord[0] - 12, lo, hi)
                pattern = rng.choice([[0, 1.5, 2, 3], [0, 2], [0, 1, 2, 3], [0, 0.5, 2, 2.5]])
                for b in pattern:
                    if b < beats_per_bar:
                        add(start + b, 1.0 if b % 1 == 0 else .5, _fit(root + (7 if b == 2.5 else 0), lo, hi))
            elif role == "melody":
                beat = 0.0
                while beat < beats_per_bar - 1e-6:
                    length = rng.choice([.5, 1.0, 1.0, 2.0])
                    length = min(length, beats_per_bar - beat)
                    if rng.random() < .15:
                        beat += length                    # a rest
                        continue
                    pool = [_fit(m + 12, lo, hi) for m in chord] + [_fit(tonic + s + 12, lo, hi) for s in scale]
                    add(start + beat, length, rng.choice(pool))
                    beat += length
            elif role == "drums":
                steps = int(beats_per_bar * 2)
                for i in range(steps):
                    beat = i * .5
                    if i % 2 == 0 and (i // 2) % 2 == 0:
                        add(start + beat, .25, KICK)
                    if (i // 2) % 2 == 1 and i % 2 == 0:
                        add(start + beat, .25, SNARE)
                    add(start + beat, .25, HAT_OPEN if i == steps - 1 and rng.random() < .3 else HAT_CLOSED, 10)
                if bar % 8 == 0:
                    add(start, .5, CRASH)
        # a monophonic line must not overlap itself
        if spec["role"] in ("bass", "melody"):
            notes.sort(key=lambda n: n[0])
            for a, b in zip(notes, notes[1:]):
                a[1] = round(min(a[1], b[0]), 4)
            notes = [n for n in notes if n[1] - n[0] > .02]
        tracks.append({"name": name, "program": program, "drums": name == "drums", "notes": sorted(notes)})
    return {
        "id": f"synth{seed:06d}", "seed": seed, "tempo": tempo, "time": [num, den],
        "key": {"tonic": tonic, "mode": mode}, "bars": bars, "tracks": tracks,
        "duration": round(bars * beats_per_bar * spb, 3),
    }
