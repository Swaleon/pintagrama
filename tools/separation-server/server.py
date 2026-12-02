"""Pintagrama separation service.

Runs on your own computer. The phone uploads a WAV, the server splits it into vocals, bass, drums and the rest
with Demucs, and the phone downloads the four stems (mono, 22.05 kHz) to transcribe them. Nothing leaves your
network, and every request except /health needs the access key printed when the server starts.

    python server.py --host 0.0.0.0 --port 8765
"""
from __future__ import annotations

import argparse
import hmac
import secrets
import shutil
import socket
import tempfile
import threading
import time
import uuid
import zipfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.responses import FileResponse

from separator import STEMS, BeatTracker, CompactDrums, DemucsSeparator, MuscriptorTranscriber, RoformerSeparator, Separator, build_drum_splitter, load_model_registry

API_VERSION = 1
JOB_LIFETIME_SECONDS = 3600


@dataclass
class Job:
    id: str
    folder: Path
    status: str = "queued"            # queued, running, done, error
    progress: float = 0.0
    message: str = "En cola…"
    created: float = field(default_factory=time.time)
    archive: Path | None = None
    separator: Separator | None = None
    drum_pieces: bool = False
    engine: Optional[str] = None          # a whole-mix transcriber instead of a separator
    notes: Optional[dict] = None          # {"instruments": ..., "beats": ...} from the engine
    want_beats: bool = False
    compact_drums: bool = False
    beats: Optional[dict] = None


class Settings:
    """[separator] is the default model; [models] maps extra names (offered through ?model=) to other separators.
    [drum_splitter] splits the drum stem into pieces when a job asks for ?drumPieces=1."""

    def __init__(self, token: str, separator: Separator, max_upload_mb: int = 300, work_dir: Path | None = None,
                 models: Optional[dict] = None, drum_splitter: Optional[Separator] = None,
                 engines: Optional[dict] = None, beat_tracker: Optional[object] = None,
                 compact_drums: Optional[object] = None):
        self.token = token
        self.separator = separator
        self.models = dict(models or {})
        self.models.setdefault(separator.name, separator)
        self.drum_splitter = drum_splitter
        self.beat_tracker = beat_tracker            # object with track(audio_path) -> beats json or None
        self.compact_drums = compact_drums          # object with merge_into(notes, audio_path) -> notes, or None
        self.engines = dict(engines or {})      # name -> object with transcribe(audio_path, progress) -> notes by instrument
        self.max_upload_bytes = max_upload_mb * 1024 * 1024
        self.work_dir = work_dir or Path(tempfile.mkdtemp(prefix="pintagrama-sep-"))


def create_app(settings: Settings) -> FastAPI:
    app = FastAPI(title="Pintagrama separation service", version=str(API_VERSION))
    jobs: dict[str, Job] = {}
    lock = threading.Lock()              # one separation at a time: it uses all the CPU
    registry = threading.Lock()          # protects the jobs dict

    # FastAPI evaluates this annotation at runtime, so it must also work on Python 3.9 (no `str | None` there).
    def require_token(x_token: Optional[str] = Header(default=None)) -> None:
        if x_token is None or not hmac.compare_digest(x_token, settings.token):
            raise HTTPException(status_code=401, detail="Clave de acceso incorrecta")

    def forget_old_jobs() -> None:
        limit = time.time() - JOB_LIFETIME_SECONDS
        with registry:
            for job in [j for j in jobs.values() if j.created < limit and j.status in ("done", "error")]:
                shutil.rmtree(job.folder, ignore_errors=True)
                jobs.pop(job.id, None)

    def run(job: Job, source: Path) -> None:
        with lock:
            try:
                job.status = "running"
                job.message = "Empezando…"

                def progress(value: float, message: str) -> None:
                    job.progress = max(job.progress, min(value, 0.99))
                    job.message = message

                if job.engine:
                    job.notes = settings.engines[job.engine].transcribe(source, progress)
                    if job.compact_drums:
                        job.message = "Añadiendo los golpes de batería del modelo compacto…"
                        job.notes = settings.compact_drums.merge_into(job.notes, source)
                    job.progress = 1.0
                    job.message = "Listo"
                    job.status = "done"
                    return
                stems = (job.separator or settings.separator).separate(source, job.folder, progress)
                if job.want_beats and settings.beat_tracker is not None:
                    job.message = "Buscando el pulso…"
                    job.beats = settings.beat_tracker.track(source)
                pieces: dict = {}
                if job.drum_pieces and settings.drum_splitter is not None:
                    job.message = "Separando las piezas de la batería…"
                    pieces = settings.drum_splitter.separate(stems["drums"], job.folder, lambda v, m: None)
                archive = job.folder / "stems.zip"
                with zipfile.ZipFile(archive, "w", zipfile.ZIP_STORED) as z:
                    for name in STEMS:
                        z.write(stems[name], f"{name}.wav")
                    for name, path in pieces.items():
                        z.write(path, f"{name}.wav")
                job.archive = archive
                job.progress = 1.0
                job.message = "Listo"
                job.status = "done"
            except Exception as exc:                                    # reported to the phone, never silent
                job.status = "error"
                job.message = f"No se pudo separar: {exc}"

    @app.get("/health")
    def health() -> dict:
        return {
            "ok": True, "version": API_VERSION, "separator": settings.separator.name, "device": settings.separator.device,
            "models": sorted(settings.models), "drumPieces": settings.drum_splitter is not None,
            "engines": sorted(settings.engines), "beats": settings.beat_tracker is not None,
            "compactDrums": settings.compact_drums is not None,
        }

    @app.post("/jobs", dependencies=[Depends(require_token)])
    async def create_job(request: Request) -> dict:
        """The body is the WAV file itself (Content-Type: audio/wav), so no multipart parser is needed."""
        forget_old_jobs()
        model = request.query_params.get("model")
        chosen = settings.models.get(model) if model else None
        if model and chosen is None:
            raise HTTPException(status_code=400, detail=f"Modelo desconocido: {model}")
        want_beats = request.query_params.get("beats") == "1"
        if want_beats and settings.beat_tracker is None:
            raise HTTPException(status_code=400, detail="Este servicio no tiene seguimiento de pulso")
        engine = request.query_params.get("engine")
        if engine and engine not in settings.engines:
            raise HTTPException(status_code=400, detail=f"Motor desconocido: {engine}")
        compact_drums = request.query_params.get("compactDrums") == "1"
        if compact_drums and (settings.compact_drums is None or not engine):
            raise HTTPException(status_code=400, detail="Los golpes compactos exigen un motor y el modelo compacto en el servicio")
        drum_pieces = request.query_params.get("drumPieces") == "1"
        if drum_pieces and settings.drum_splitter is None:
            raise HTTPException(status_code=400, detail="Este servicio no tiene modelo de piezas de batería")
        declared = request.headers.get("content-length")
        if declared is not None and int(declared) > settings.max_upload_bytes:
            raise HTTPException(status_code=413, detail="El archivo es demasiado grande")
        job_id = uuid.uuid4().hex
        folder = settings.work_dir / job_id
        folder.mkdir(parents=True)
        source = folder / "input.wav"
        received = 0
        with open(source, "wb") as f:
            async for chunk in request.stream():
                received += len(chunk)
                if received > settings.max_upload_bytes:
                    f.close()
                    shutil.rmtree(folder, ignore_errors=True)
                    raise HTTPException(status_code=413, detail="El archivo es demasiado grande")
                f.write(chunk)
        if received == 0:
            shutil.rmtree(folder, ignore_errors=True)
            raise HTTPException(status_code=400, detail="No se recibió ningún audio")
        job = Job(job_id, folder, separator=chosen, drum_pieces=drum_pieces, engine=engine, want_beats=want_beats,
                  compact_drums=compact_drums)
        with registry:
            jobs[job_id] = job
        threading.Thread(target=run, args=(job, source), daemon=True).start()
        return {"id": job_id}

    def find(job_id: str) -> Job:
        with registry:
            job = jobs.get(job_id)
        if job is None:
            raise HTTPException(status_code=404, detail="Trabajo desconocido")
        return job

    @app.get("/jobs/{job_id}", dependencies=[Depends(require_token)])
    def job_status(job_id: str) -> dict:
        job = find(job_id)
        return {"id": job.id, "status": job.status, "progress": round(job.progress, 3), "message": job.message}

    @app.get("/jobs/{job_id}/notes", dependencies=[Depends(require_token)])
    def job_notes(job_id: str) -> dict:
        job = find(job_id)
        if job.status != "done" or job.notes is None:
            raise HTTPException(status_code=409, detail="Las notas todavía no están listas")
        return job.notes

    @app.get("/jobs/{job_id}/beats", dependencies=[Depends(require_token)])
    def job_beats(job_id: str) -> dict:
        job = find(job_id)
        if job.status != "done" or not job.want_beats:
            raise HTTPException(status_code=409, detail="El pulso todavía no está listo")
        if job.beats is None:
            raise HTTPException(status_code=404, detail="No se encontró un pulso claro en el audio")
        return job.beats

    @app.get("/jobs/{job_id}/stems", dependencies=[Depends(require_token)])
    def job_stems(job_id: str):
        job = find(job_id)
        if job.status != "done" or job.archive is None:
            raise HTTPException(status_code=409, detail="Las pistas todavía no están listas")
        return FileResponse(job.archive, media_type="application/zip", filename="stems.zip")

    @app.delete("/jobs/{job_id}", dependencies=[Depends(require_token)])
    def delete_job(job_id: str) -> dict:
        job = find(job_id)
        with registry:
            jobs.pop(job.id, None)
        shutil.rmtree(job.folder, ignore_errors=True)
        return {"deleted": True}

    return app


def lan_address() -> str:
    """The address other devices on the network can reach this computer at."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        s.close()


def main() -> None:
    import uvicorn

    parser = argparse.ArgumentParser(description="Servicio de separación de pistas de Pintagrama")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--model", default="htdemucs", help="modelo por defecto: htdemucs o un nombre de models.json")
    parser.add_argument("--models", default=None, help="models.json con otros modelos (RoFormer, piezas de batería)")
    parser.add_argument("--device", default=None, help="cpu o cuda (por defecto, cuda si hay)")
    parser.add_argument("--token", default=None, help="clave de acceso (por defecto se genera una al azar)")
    parser.add_argument("--max-upload-mb", type=int, default=300)
    args = parser.parse_args()

    token = args.token or secrets.token_urlsafe(9)
    registry = load_model_registry(Path(args.models) if args.models else None)
    models = {"htdemucs": DemucsSeparator("htdemucs", args.device)}
    for name, spec in registry.get("separators", {}).items():
        models[name] = RoformerSeparator(name, spec, args.device)
    if args.model not in models:
        parser.error(f"Modelo desconocido: {args.model} (disponibles: {', '.join(models)})")
    engines = {name: MuscriptorTranscriber(name, spec, args.device or "cpu") for name, spec in registry.get("engines", {}).items()}
    drum_spec = registry.get("drumPieces")
    splitter = build_drum_splitter(drum_spec, args.device) if drum_spec else None
    compact_spec = registry.get("compactDrums")
    compact = CompactDrums(compact_spec) if compact_spec else None
    settings = Settings(token, models[args.model], args.max_upload_mb, models=models, drum_splitter=splitter, engines=engines,
                        beat_tracker=BeatTracker(device=args.device or "cpu") if engines or registry.get("beats") else None,
                        compact_drums=compact)
    address = lan_address()
    print()
    print("  Servicio de separación de Pintagrama")
    print(f"  Dirección para el móvil:  http://{address}:{args.port}")
    print(f"  Clave de acceso:          {token}")
    print("  (el móvil y este ordenador deben estar en la misma red wifi)")
    print()
    uvicorn.run(create_app(settings), host=args.host, port=args.port, log_level="warning")


if __name__ == "__main__":
    main()
