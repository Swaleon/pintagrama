import numpy as np
import pytest

from pintabench import scoring
from pintabench.config import Config
from pintabench.slakh import RefInstrument, Track

CFG = Config.load()


def notes(*rows):
    return np.array(rows, dtype=float).reshape(-1, 3)


def make_track():
    bass = notes(*[(i * 0.5, i * 0.5 + 0.4, 40 + i % 5) for i in range(10)])
    piano = notes(*[(i * 0.5, i * 0.5 + 0.4, 60 + i % 7) for i in range(10)])
    guitar = notes(*[(i * 0.5 + 0.25, i * 0.5 + 0.45, 52 + i % 3) for i in range(10)])
    drums = notes(*[(i * 0.25, i * 0.25 + 0.05, 36) for i in range(20)])
    t = Track("T", 16000, np.zeros(16000 * 6, dtype=np.float32))
    t.instruments = [
        RefInstrument("S00", "Bass", "bass", False, 33, bass),
        RefInstrument("S01", "Piano", "piano", False, 0, piano),
        RefInstrument("S02", "Guitar", "guitar", False, 25, guitar),
        RefInstrument("S03", "Drums", "drums", True, 128, drums),
    ]
    return t, bass, np.vstack([piano, guitar]), drums


def test_reference_is_grouped_like_the_four_stem_separation():
    t, bass, other, drums = make_track()
    ref = scoring.reference_by_stem(CFG, t)
    assert len(ref["bass"]) == 10 and len(ref["other"]) == 20 and len(ref["drums"]) == 20


def test_perfect_labelled_output_scores_one_with_no_leakage():
    t, bass, other, drums = make_track()
    out = {"bass-electric": bass, "piano": other, "drums": drums}
    r = scoring.score_track(CFG, t, out)
    assert r["multi_instrument_f1"] == pytest.approx(1.0)
    assert r["leakage"]["bass"]["ratio"] == 0 and r["leakage"]["other"]["ratio"] == 0
    # The pipeline can name bass, piano and drums, but not the guitar that is really there.
    assert r["detection"] == {"tp": 3, "fp": 0, "fn": 1}


def test_bass_heard_in_the_other_stem_counts_as_leakage():
    t, bass, other, drums = make_track()
    out = {"bass-electric": bass, "piano": np.vstack([other, bass]), "drums": drums}
    r = scoring.score_track(CFG, t, out)
    assert r["leakage"]["other"]["ratio"] == pytest.approx(10 / 30)


def test_mix_output_is_scored_against_all_pitched_notes_and_per_class_recall():
    t, bass, other, drums = make_track()
    r = scoring.score_track(CFG, t, {"mix": np.vstack([bass, other[:10]])})   # misses the guitar
    assert r["any_pitched"]["onset"]["p"] == pytest.approx(1.0)
    assert r["any_pitched"]["onset"]["r"] == pytest.approx(20 / 30)
    assert r["recall_by_class"]["guitar"]["recall_onset"] == 0.0
    assert r["recall_by_class"]["bass"]["recall_onset"] == 1.0


def test_summary_pools_detection_over_tracks():
    t, bass, other, drums = make_track()
    r = scoring.score_track(CFG, t, {"bass-electric": bass, "piano": other, "drums": drums})
    s = scoring.summarise({"a": r, "b": r})
    assert s["instrument_detection"]["tp"] == 6 and s["instrument_detection"]["fn"] == 2
