import numpy as np
import pytest

from pintabench import metrics
from pintabench.config import Config
from pintabench.slakh import clip_notes

M = Config.load().metrics


def notes(*rows):
    return np.array(rows, dtype=float).reshape(-1, 3)


def test_perfect_transcription_scores_one():
    ref = notes((0.0, 0.5, 60), (0.5, 1.0, 64), (1.0, 2.0, 67))
    s = metrics.note_scores(ref, ref.copy(), M)
    assert s["onset"]["f"] == pytest.approx(1.0)
    assert s["onset_offset"]["f"] == pytest.approx(1.0)


def test_onset_tolerance_and_wrong_pitch():
    ref = notes((1.0, 1.5, 60))
    assert metrics.note_scores(ref, notes((1.04, 1.5, 60)), M)["onset"]["f"] == 1.0       # inside 50 ms
    assert metrics.note_scores(ref, notes((1.08, 1.5, 60)), M)["onset"]["f"] == 0.0       # outside
    assert metrics.note_scores(ref, notes((1.0, 1.5, 62)), M)["onset"]["f"] == 0.0        # two semitones off


def test_offset_matters_only_for_the_stricter_score():
    ref = notes((0.0, 2.0, 60))
    est = notes((0.0, 0.4, 60))                                                          # right start, far too short
    s = metrics.note_scores(ref, est, M)
    assert s["onset"]["f"] == 1.0
    assert s["onset_offset"]["f"] == 0.0


def test_precision_and_recall_are_separate():
    ref = notes((0, 1, 60), (1, 2, 62), (2, 3, 64), (3, 4, 65))
    est = notes((0, 1, 60), (1, 2, 62), (5, 6, 90))
    s = metrics.note_scores(ref, est, M)["onset"]
    assert s["p"] == pytest.approx(2 / 3)
    assert s["r"] == pytest.approx(2 / 4)


def test_empty_inputs_do_not_crash():
    ref = notes((0, 1, 60))
    assert metrics.note_scores(ref, metrics.EMPTY, M)["onset"]["f"] == 0.0
    assert metrics.note_scores(metrics.EMPTY, ref, M)["onset"]["f"] == 0.0
    assert metrics.onset_scores(ref, metrics.EMPTY, M)["onset"]["f"] == 0.0


def test_drum_onsets_ignore_pitch():
    ref = notes((0.0, 0.1, 36), (0.5, 0.6, 38), (1.0, 1.1, 42))
    est = notes((0.01, 0.1, 99), (0.52, 0.6, 99), (3.0, 3.1, 99))
    s = metrics.onset_scores(ref, est, M)["onset"]
    assert s["matched"] == 2
    assert s["p"] == pytest.approx(2 / 3) and s["r"] == pytest.approx(2 / 3)


def test_leakage_counts_notes_that_belong_to_another_instrument():
    own = notes((0.0, 1.0, 40), (2.0, 3.0, 43))
    other = notes((1.0, 2.0, 60), (3.0, 4.0, 64))
    est = notes((0.0, 1.0, 40), (1.0, 2.0, 60), (3.02, 4.0, 64), (9.0, 9.5, 70))        # 1 own, 2 leaked, 1 spurious
    r = metrics.leakage(est, own, other, M)
    assert r["leaked"] == 2 and r["ratio"] == pytest.approx(0.5)


def test_a_note_both_instruments_play_is_not_leakage():
    own = notes((0.0, 1.0, 60))
    other = notes((0.0, 1.0, 60))
    assert metrics.leakage(notes((0.0, 1.0, 60)), own, other, M)["leaked"] == 0


def test_detection_counts_and_pooling():
    a = metrics.detection({"bass", "drums", "piano"}, {"bass", "drums", "vocals"})
    assert a == {"tp": 2, "fp": 1, "fn": 1}
    b = metrics.detection({"bass"}, {"bass"})
    pooled = metrics.detection_prf([a, b])
    assert pooled["tp"] == 3 and pooled["f"] == pytest.approx(2 * 0.75 * 0.75 / 1.5)


def test_clip_keeps_notes_that_start_in_the_segment_and_shifts_time():
    n = notes((10, 11, 60), (30, 35, 62), (89, 95, 64), (95, 96, 65))
    out = clip_notes(n, start=30, duration=60)
    assert out.tolist() == [[0.0, 5.0, 62.0], [59.0, 60.0, 64.0]]                         # last one cut at the segment end
