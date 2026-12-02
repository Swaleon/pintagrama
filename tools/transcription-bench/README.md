# Banco de evaluación del motor audio → partitura (fase 1)

Mide con audio y notas de referencia **lo que hace hoy la app** (y, en fases siguientes, cada módulo nuevo). Ninguna fase
del motor se da por buena si empeora estas cifras sin una justificación aprobada.

## Qué mide

| Métrica | Cómo |
|---|---|
| F1 de notas, solo inicio | `mir_eval`: inicio ±50 ms y altura ±50 céntimos |
| F1 de notas, inicio y final | lo anterior y además el final dentro del 20 % de la duración (mínimo 50 ms) |
| F1 multi-instrumento | media de F1 de inicio de bajo, resto y batería (la batería solo por ritmo, sin altura) |
| Fuga entre instrumentos | notas de una pista que casan con notas de **otro** instrumento y de ninguno propio |
| Detección de instrumentos | P/R/F1 de la lista de clases presentes (piano, guitarra, bajo, batería, cuerdas…) por pista, sumados |
| Partitura (MV2H) | **pendiente**: Slakh solo trae MIDI de referencia, no partitura; se añade con la capa de partitura (fase 7) |

Todos los umbrales, rutas y clases están en [config/bench.json](config/bench.json); no hay valores fijos en el código.

## Conjunto de prueba (versionado en `config/bench.json`, `name: babyslakh-v1`)

6 pistas de BabySlakh (CC BY 4.0, verificado el 2026-10-24) — 1, 3, 6, 9, 12 y 15 — recortadas a 60 s desde el segundo 30.
Cada pista trae la mezcla y un MIDI por instrumento. Limitaciones conocidas: audio sintético a 16 kHz (sin voz), así que
no mide voz real ni agudos por encima de 8 kHz. Más adelante se añadirá audio real con licencia clara.
Ver [data_manifest.csv](data_manifest.csv) para el origen y la licencia de cada dato.

## Sistemas medidos

* `baseline-mix`: Basic Pitch sobre la mezcla (lo que hace "Audio a partitura" con varias notas).
* `baseline-stems`: Demucs + el pipeline de la canción (pYIN para bajo, Basic Pitch para el resto, golpes de batería).

El código que se mide es el **mismo Kotlin de la app** (`core:audio`), ejecutado desde `BenchCli` con la misma red
`nmp.tflite` a través de `scripts/bp_worker.py`.

## Tablatura (GuitarSet)

`python -m pintabench.run tab --name baseline` mide el acierto de cuerda del Viterbi de `core:music` contra las cuerdas reales de GuitarSet (CC BY 4.0; solo `annotation.zip`). `tab-tune` ajusta los costes con los jugadores 00-03 y `tab --name tuned --costs <archivo>` los evalúa en los reservados (04-05). Resultados en `results/tab-*.md`.

## Uso

```powershell
cd C:\pintagrama\tools\transcription-bench
py -3.13 -m venv .venv; .\.venv\Scripts\python.exe -m pip install -r requirements.txt   # una vez
.\.venv\Scripts\python.exe -m pintabench.run prepare     # recorta las pistas
.\.venv\Scripts\python.exe -m pintabench.run separate    # Demucs: ≈ 8 min por pista de 60 s en CPU
.\.venv\Scripts\python.exe -m pintabench.run baseline    # ejecuta la app, puntúa y escribe results/
.\.venv\Scripts\python.exe -m pytest                     # pruebas del banco
```

Los resultados quedan en `results/<sistema>.json` y `.md`. Para comparar dos versiones basta con comparar sus JSON.
