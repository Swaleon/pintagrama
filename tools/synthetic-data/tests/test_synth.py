import json
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from make_dataset import load_config, render_spec, write_manifest, write_piece_files  # noqa: E402
from pintasynth.generate import generate_piece  # noqa: E402
from pintasynth.midi import piece_to_midi  # noqa: E402

CFG = load_config()


def test_the_same_seed_gives_the_same_piece():
    assert generate_piece(CFG, 3) == generate_piece(CFG, 3)
    assert generate_piece(CFG, 3) != generate_piece(CFG, 4)


def test_every_note_is_valid_and_inside_the_instrument_range():
    for seed in range(12):
        piece = generate_piece(CFG, seed)
        names = {t["name"] for t in piece["tracks"]}
        assert {"drums", "bass"} <= names
        for t in piece["tracks"]:
            lo, hi = CFG["instruments"][t["name"]]["range"]
            assert t["notes"], t["name"]
            for on, off, midi, vel in t["notes"]:
                assert 0 <= on < off and 1 <= vel <= 127
                assert lo <= midi <= hi, (t["name"], midi)


def test_monophonic_lines_do_not_overlap():
    for seed in range(12):
        for t in generate_piece(CFG, seed)["tracks"]:
            if t["name"] in ("bass", "lead"):
                for a, b in zip(t["notes"], t["notes"][1:]):
                    assert a[1] <= b[0] + 1e-9


def test_the_midi_file_is_well_formed():
    piece = generate_piece(CFG, 1)
    data = piece_to_midi(piece)
    assert data[:4] == b"MThd"
    fmt, ntracks, ppq = struct.unpack(">HHH", data[8:14])
    assert (fmt, ntracks, ppq) == (1, len(piece["tracks"]) + 1, 480)
    assert data.count(b"MTrk") == ntracks


def test_the_files_manifest_and_render_spec(tmp_path):
    pieces = [generate_piece(CFG, s) for s in range(3)]
    for p in pieces:
        write_piece_files(tmp_path, p)
    write_manifest(tmp_path, CFG, pieces)
    assert (tmp_path / pieces[0]["id"] / "piece.mid").exists()
    assert len(json.loads((tmp_path / pieces[0]["id"] / "notes.json").read_text())) == len(pieces[0]["tracks"])
    rows = (tmp_path / "manifest.csv").read_text(encoding="utf-8").splitlines()
    assert len(rows) == 4 and "GeneralUser GS" in rows[1]
    spec = render_spec(CFG, pieces)
    assert spec == render_spec(CFG, pieces)                      # deterministic
    assert Path(spec["soundfont"]).exists()
