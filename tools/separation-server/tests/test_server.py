import io
import sys
import time
import wave
import zipfile
from pathlib import Path

import numpy as np
import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from separator import OUTPUT_RATE, STEMS, build_drum_splitter, load_model_registry, overlap_add, read_wav, write_wav_mono16  # noqa: E402
from server import Settings, create_app  # noqa: E402

TOKEN = "clave-de-prueba"


class FakeSeparator:
    """Stands in for Demucs: every stem is the input at a different volume, so results can be told apart."""

    name = "fake"
    device = "cpu"

    def __init__(self, delay: float = 0.0, fail: bool = False):
        self.delay = delay
        self.fail = fail
        self.calls = 0

    def separate(self, audio_path, out_dir, progress):
        self.calls += 1
        progress(0.3, "Separando…")
        time.sleep(self.delay)
        if self.fail:
            raise RuntimeError("fallo simulado")
        samples, rate = read_wav(audio_path)
        mono = samples.mean(axis=1)[:: max(1, rate // OUTPUT_RATE)]      # crude down-sampling to 22.05 kHz
        out = {}
        for i, name in enumerate(STEMS):
            path = out_dir / f"{name}.wav"
            write_wav_mono16(path, mono * (0.2 * (i + 1)), OUTPUT_RATE)
            out[name] = path
        return out


def wav_bytes(seconds=1.0, rate=44100, hz=440.0, channels=1) -> bytes:
    t = np.arange(int(seconds * rate)) / rate
    data = (0.5 * np.sin(2 * np.pi * hz * t) * 32767).astype("<i2")
    if channels == 2:
        data = np.repeat(data[:, None], 2, axis=1).reshape(-1)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(channels)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(data.tobytes())
    return buf.getvalue()


@pytest.fixture
def make(tmp_path):
    def build(separator=None, max_upload_mb=300, **extra):
        settings = Settings(TOKEN, separator or FakeSeparator(), max_upload_mb, tmp_path, **extra)
        return TestClient(create_app(settings)), settings

    return build


def auth():
    return {"X-Token": TOKEN}


def wait_for(client, job_id, seconds=10.0):
    end = time.time() + seconds
    while time.time() < end:
        status = client.get(f"/jobs/{job_id}", headers=auth()).json()
        if status["status"] in ("done", "error"):
            return status
        time.sleep(0.02)
    raise AssertionError("el trabajo no terminó")


def test_health_is_open_and_describes_the_service(make):
    client, _ = make()
    r = client.get("/health")
    assert r.status_code == 200
    assert r.json() == {
        "ok": True, "version": 1, "separator": "fake", "device": "cpu", "models": ["fake"], "drumPieces": False, "engines": [], "beats": False, "compactDrums": False,
    }


def test_every_other_endpoint_needs_the_access_key(make):
    client, _ = make()
    assert client.post("/jobs", content=wav_bytes()).status_code == 401
    assert client.post("/jobs", content=wav_bytes(), headers={"X-Token": "otra"}).status_code == 401
    assert client.get("/jobs/abc").status_code == 401
    assert client.get("/jobs/abc/stems").status_code == 401
    assert client.delete("/jobs/abc").status_code == 401


def test_a_song_goes_in_and_four_stems_come_out(make):
    client, settings = make()
    created = client.post("/jobs", content=wav_bytes(1.5), headers=auth())
    assert created.status_code == 200
    job_id = created.json()["id"]
    status = wait_for(client, job_id)
    assert status["status"] == "done"
    assert status["progress"] == 1.0

    r = client.get(f"/jobs/{job_id}/stems", headers=auth())
    assert r.status_code == 200
    assert r.headers["content-type"] == "application/zip"
    with zipfile.ZipFile(io.BytesIO(r.content)) as z:
        assert z.namelist() == [f"{s}.wav" for s in STEMS]
        levels = []
        for name in z.namelist():
            with wave.open(io.BytesIO(z.read(name))) as w:
                assert (w.getnchannels(), w.getsampwidth(), w.getframerate()) == (1, 2, OUTPUT_RATE)
                assert abs(w.getnframes() - 1.5 * OUTPUT_RATE) < 10
                pcm = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2")
                levels.append(np.abs(pcm).max())
        assert levels == sorted(levels) and levels[0] > 0


def test_stereo_files_are_accepted(make):
    client, _ = make()
    job_id = client.post("/jobs", content=wav_bytes(1.0, channels=2), headers=auth()).json()["id"]
    assert wait_for(client, job_id)["status"] == "done"


def test_results_are_not_available_before_the_job_is_done(make):
    client, _ = make(FakeSeparator(delay=0.5))
    job_id = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    r = client.get(f"/jobs/{job_id}/stems", headers=auth())
    assert r.status_code == 409
    assert wait_for(client, job_id)["status"] == "done"


def test_a_failure_is_reported_instead_of_hidden(make):
    client, _ = make(FakeSeparator(fail=True))
    job_id = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    status = wait_for(client, job_id)
    assert status["status"] == "error"
    assert "fallo simulado" in status["message"]
    assert client.get(f"/jobs/{job_id}/stems", headers=auth()).status_code == 409


def test_unknown_jobs_are_404(make):
    client, _ = make()
    assert client.get("/jobs/nope", headers=auth()).status_code == 404
    assert client.get("/jobs/nope/stems", headers=auth()).status_code == 404
    assert client.delete("/jobs/nope", headers=auth()).status_code == 404


def test_empty_and_oversized_uploads_are_refused(make):
    client, settings = make(max_upload_mb=1)
    assert client.post("/jobs", content=b"", headers=auth()).status_code == 400
    big = wav_bytes(seconds=20.0)                              # about 1.7 MB > 1 MB
    assert len(big) > 1024 * 1024
    assert client.post("/jobs", content=big, headers=auth()).status_code == 413
    # Nothing is left behind from the refused upload.
    assert list(Path(settings.work_dir).iterdir()) == []


def test_deleting_a_job_removes_its_files(make):
    client, settings = make()
    job_id = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, job_id)
    assert (Path(settings.work_dir) / job_id).exists()
    assert client.delete(f"/jobs/{job_id}", headers=auth()).status_code == 200
    assert not (Path(settings.work_dir) / job_id).exists()
    assert client.get(f"/jobs/{job_id}", headers=auth()).status_code == 404


def test_jobs_run_one_at_a_time(make):
    sep = FakeSeparator(delay=0.2)
    client, _ = make(sep)
    ids = [client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"] for _ in range(3)]
    for job_id in ids:
        assert wait_for(client, job_id, 15)["status"] == "done"
    assert sep.calls == 3


class FakePieces:
    """Stands in for the drum-piece model: writes drums_kick.wav and drums_snare.wav from the drum stem."""

    name = "pieces"
    device = "cpu"

    def separate(self, audio_path, out_dir, progress):
        samples, rate = read_wav(audio_path)
        out = {}
        for piece, gain in (("kick", 0.5), ("snare", 0.25)):
            path = out_dir / f"drums_{piece}.wav"
            write_wav_mono16(path, samples.mean(axis=1) * gain, rate)
            out[f"drums_{piece}"] = path
        return out


class Other(FakeSeparator):
    name = "otro"


def test_a_job_can_pick_another_model_and_health_lists_them(make):
    other = Other()
    client, settings = make(models={"otro": other})
    assert client.get("/health").json()["models"] == ["fake", "otro"]
    job_id = client.post("/jobs?model=otro", content=wav_bytes(), headers=auth()).json()["id"]
    assert wait_for(client, job_id)["status"] == "done"
    assert other.calls == 1 and settings.separator.calls == 0


def test_an_unknown_model_is_refused_without_leaving_files(make):
    client, settings = make()
    r = client.post("/jobs?model=inventado", content=wav_bytes(), headers=auth())
    assert r.status_code == 400
    assert list(Path(settings.work_dir).iterdir()) == []


def test_drum_pieces_are_added_to_the_archive_only_when_asked(make):
    client, _ = make(drum_splitter=FakePieces())
    assert client.get("/health").json()["drumPieces"] is True
    plain = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, plain)
    with zipfile.ZipFile(io.BytesIO(client.get(f"/jobs/{plain}/stems", headers=auth()).content)) as z:
        assert z.namelist() == [f"{s}.wav" for s in STEMS]
    asked = client.post("/jobs?drumPieces=1", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, asked)
    with zipfile.ZipFile(io.BytesIO(client.get(f"/jobs/{asked}/stems", headers=auth()).content)) as z:
        assert z.namelist() == [f"{s}.wav" for s in STEMS] + ["drums_kick.wav", "drums_snare.wav"]


def test_drum_pieces_without_a_model_are_refused(make):
    client, _ = make()
    assert client.post("/jobs?drumPieces=1", content=wav_bytes(), headers=auth()).status_code == 400


@pytest.mark.parametrize("frames,chunk,hop", [(1000, 256, 128), (256, 256, 128), (100, 256, 64), (777, 200, 200)])
def test_overlap_add_rebuilds_the_signal_for_any_length(frames, chunk, hop):
    rng = np.random.default_rng(1)
    audio = rng.standard_normal((2, frames)).astype(np.float32)
    seen = []
    out = overlap_add(audio, chunk, hop, lambda b: np.stack([b, 2 * b]), lambda f, m: seen.append(f))
    assert out.shape == (2, 2, frames)
    np.testing.assert_allclose(out[0], audio, atol=1e-4)
    np.testing.assert_allclose(out[1], 2 * audio, atol=1e-4)
    assert seen[-1] == 1.0 and seen == sorted(seen)


def test_overlap_add_rejects_a_hop_larger_than_the_chunk():
    with pytest.raises(ValueError):
        overlap_add(np.zeros((1, 10), dtype=np.float32), 8, 9, lambda b: b[None])


def test_model_registry_is_read_from_a_versioned_file(tmp_path):
    f = tmp_path / "models.json"
    f.write_text('{"version": 1, "separators": {"x": {}}}', encoding="utf-8")
    assert load_model_registry(f)["separators"] == {"x": {}}
    assert load_model_registry(None) == {}
    f.write_text('{"version": 9}', encoding="utf-8")
    with pytest.raises(ValueError):
        load_model_registry(f)


def test_the_drum_splitter_follows_the_architecture_of_its_entry():
    assert type(build_drum_splitter({"architecture": "demucs", "checkpoint": "x"})).__name__ == "DemucsDrumSplitter"
    assert type(build_drum_splitter({"architecture": "mel_band_roformer", "stems": ["kick"]})).__name__ == "DrumPieceSplitter"
    with pytest.raises(ValueError):
        build_drum_splitter({"architecture": "mdx23c"})


def test_a_training_yaml_fills_the_entry_and_the_entry_wins(tmp_path):
    from separator import resolve_spec

    yaml_file = tmp_path / "c.yaml"
    yaml_file.write_text(
        "audio: {sample_rate: 44100, chunk_size: 1000}\n"
        "model: {dim: 8, freqs_per_bands: !!python/tuple [2, 2], use_torch_checkpoint: false, multi_stft_hop_size: 3}\n"
        "training: {instruments: [drums, bass, other, vocals]}\n"
        "inference: {num_overlap: 4}\n",
        encoding="utf-8",
    )
    spec = resolve_spec({"architecture": "bs_roformer", "checkpoint": "x", "config": str(yaml_file), "chunkSize": 500})
    assert spec["model"] == {"dim": 8, "freqs_per_bands": (2, 2)}
    assert (spec["sampleRate"], spec["chunkSize"], spec["overlap"]) == (44100, 500, 0.75)
    assert spec["stems"] == ["drums", "bass", "other", "vocals"]
    assert resolve_spec({"a": 1}) == {"a": 1}


GRID = {"bpm": 120.0, "beatsPerBar": 3, "firstDownbeat": 0.25, "beats": [0.25, 0.75, 1.25, 1.75], "steady": True, "onsetDelay": 0.02}


class FakeTracker:
    name = "fake-beats"

    def __init__(self, found=True):
        self.found = found

    def track(self, audio_path):
        return GRID if self.found else None


class FakeEngine:
    name = "falso"

    def __init__(self, fail=False):
        self.fail = fail

    def transcribe(self, audio_path, progress):
        progress(0.5, "Transcribiendo…")
        if self.fail:
            raise RuntimeError("sin pesos")
        return {"instruments": {"voice": [[0.0, 0.5, 60, 90]], "drums": [[1.0, 1.1, 36, 90]]}, "beats": GRID}


def test_an_engine_job_returns_notes_by_instrument_and_no_stems(make):
    client, _ = make(engines={"muscriptor-small": FakeEngine()})
    assert client.get("/health").json()["engines"] == ["muscriptor-small"]
    job_id = client.post("/jobs?engine=muscriptor-small", content=wav_bytes(), headers=auth()).json()["id"]
    assert wait_for(client, job_id)["status"] == "done"
    r = client.get(f"/jobs/{job_id}/notes", headers=auth())
    assert r.status_code == 200
    assert r.json() == {"instruments": {"voice": [[0.0, 0.5, 60, 90]], "drums": [[1.0, 1.1, 36, 90]]}, "beats": GRID}
    assert client.get(f"/jobs/{job_id}/stems", headers=auth()).status_code == 409


def test_notes_are_not_available_for_a_stem_job(make):
    client, _ = make()
    job_id = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, job_id)
    assert client.get(f"/jobs/{job_id}/notes", headers=auth()).status_code == 409


def test_an_unknown_engine_is_refused_and_an_engine_failure_is_reported(make):
    client, settings = make(engines={"x": FakeEngine(fail=True)})
    assert client.post("/jobs?engine=otro", content=wav_bytes(), headers=auth()).status_code == 400
    assert list(Path(settings.work_dir).iterdir()) == []
    job_id = client.post("/jobs?engine=x", content=wav_bytes(), headers=auth()).json()["id"]
    status = wait_for(client, job_id)
    assert status["status"] == "error" and "sin pesos" in status["message"]


def test_a_stem_job_can_ask_for_the_beats(make):
    client, settings = make(beat_tracker=FakeTracker())
    assert client.get("/health").json()["beats"] is True
    job_id = client.post("/jobs?beats=1", content=wav_bytes(), headers=auth()).json()["id"]
    assert wait_for(client, job_id)["status"] == "done"
    assert client.get(f"/jobs/{job_id}/beats", headers=auth()).json() == GRID
    plain = client.post("/jobs", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, plain)
    assert client.get(f"/jobs/{plain}/beats", headers=auth()).status_code == 409


def test_beats_without_a_clear_pulse_are_404_and_without_a_tracker_are_refused(make):
    client, _ = make(beat_tracker=FakeTracker(found=False))
    job_id = client.post("/jobs?beats=1", content=wav_bytes(), headers=auth()).json()["id"]
    wait_for(client, job_id)
    assert client.get(f"/jobs/{job_id}/beats", headers=auth()).status_code == 404
    other, _ = make()
    assert other.post("/jobs?beats=1", content=wav_bytes(), headers=auth()).status_code == 400


class FakeCompactDrums:
    def merge_into(self, notes, audio_path):
        notes["instruments"]["drums"] = notes["instruments"]["drums"] + [[2.0, 2.1, 38, 90]]
        return notes


def test_compact_drums_are_merged_only_when_asked(make):
    client, _ = make(engines={"e": FakeEngine()}, compact_drums=FakeCompactDrums())
    assert client.get("/health").json()["compactDrums"] is True
    plain = client.post("/jobs?engine=e", content=wav_bytes(), headers=auth()).json()["id"]
    assert wait_for(client, plain)["status"] == "done"
    assert client.get(f"/jobs/{plain}/notes", headers=auth()).json()["instruments"]["drums"] == [[1.0, 1.1, 36, 90]]
    merged = client.post("/jobs?engine=e&compactDrums=1", content=wav_bytes(), headers=auth()).json()["id"]
    assert wait_for(client, merged)["status"] == "done"
    assert client.get(f"/jobs/{merged}/notes", headers=auth()).json()["instruments"]["drums"] == [[1.0, 1.1, 36, 90], [2.0, 2.1, 38, 90]]


def test_compact_drums_are_refused_without_the_model_or_without_an_engine(make):
    client, _ = make(engines={"e": FakeEngine()})
    assert client.get("/health").json()["compactDrums"] is False
    assert client.post("/jobs?engine=e&compactDrums=1", content=wav_bytes(), headers=auth()).status_code == 400
    client, _ = make(compact_drums=FakeCompactDrums())
    assert client.post("/jobs?compactDrums=1", content=wav_bytes(), headers=auth()).status_code == 400


def test_merge_hits_keeps_the_engine_hits_and_adds_only_the_new_ones():
    from separator import merge_hits

    engine = [[1.0, 1.03, 36, 90], [2.0, 2.03, 38, 90]]
    extra = [[1.02, 1.05, 36, 90], [1.5, 1.53, 42, 90], [2.2, 2.23, 38, 90]]
    assert merge_hits(engine, extra, 0.05) == [[1.0, 1.03, 36, 90], [1.5, 1.53, 42, 90], [2.0, 2.03, 38, 90], [2.2, 2.23, 38, 90]]
    assert merge_hits([], extra, 0.05) == sorted(extra)
