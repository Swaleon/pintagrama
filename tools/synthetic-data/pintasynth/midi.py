"""Minimal Standard MIDI File (format 1) writer, so the dataset needs no third-party library."""
from __future__ import annotations

import struct
from typing import Any

PPQ = 480


def _vlq(n: int) -> bytes:
    out = [n & 0x7F]
    n >>= 7
    while n:
        out.append((n & 0x7F) | 0x80)
        n >>= 7
    return bytes(reversed(out))


def _chunk(kind: bytes, data: bytes) -> bytes:
    return kind + struct.pack(">I", len(data)) + data


def piece_to_midi(piece: dict[str, Any]) -> bytes:
    tempo = piece["tempo"]
    num, den = piece["time"]
    spb = 60.0 / tempo

    def tick(sec: float) -> int:
        return round(sec / spb * PPQ)

    meta = _vlq(0) + b"\xff\x51\x03" + struct.pack(">I", round(60_000_000 / tempo))[1:]
    meta += _vlq(0) + b"\xff\x58\x04" + bytes([num, den.bit_length() - 1, 24, 8]) + _vlq(0) + b"\xff\x2f\x00"
    chunks = [_chunk(b"MTrk", meta)]
    channel = 0
    for track in piece["tracks"]:
        ch = 9 if track["drums"] else channel
        if not track["drums"]:
            channel += 1
            if channel == 9:
                channel = 10
        events: list[tuple[int, int, bytes]] = []             # (tick, order: offs before ons, message)
        for on, off, midi, vel in track["notes"]:
            events.append((tick(on), 1, bytes([0x90 | ch, midi, int(vel)])))
            events.append((max(tick(off), tick(on) + 1), 0, bytes([0x80 | ch, midi, 0])))
        events.sort(key=lambda e: (e[0], e[1]))
        data = _vlq(0) + b"\xff\x03" + _vlq(len(track["name"])) + track["name"].encode()
        if not track["drums"]:
            data += _vlq(0) + bytes([0xC0 | ch, track["program"] & 0x7F])
        last = 0
        for t, _, msg in events:
            data += _vlq(t - last) + msg
            last = t
        data += _vlq(0) + b"\xff\x2f\x00"
        chunks.append(_chunk(b"MTrk", data))
    return _chunk(b"MThd", struct.pack(">HHH", 1, len(chunks), PPQ)) + b"".join(chunks)
