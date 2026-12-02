# Modelo compacto de bajo y batería (fase 10, paso 2)

Red pequeña (≈ 0,9 M de parámetros: 3 capas convolucionales + GRU bidireccional) que escribe **bajo** (inicio y duración por
altura, 40 notas) y **batería** (golpes de 5 clases) a partir de la mezcla. Todo se decide en `config/compact.json`.
Se entrena con ejemplos `<id>/mix.wav` + `<id>/notes.json`, que producen `tools/synthetic-data` (fase 9) y
`tools/pseudo-label` (fase 10, paso 1). **No está probado que supere a MuScriptor**: se mide en el banco antes de integrarlo.

```
# 1. datos (ver los README de cada herramienta)
python ..\synthetic-data\make_dataset.py --count 200 --out C:\pintagrama-tools\synthetic\v1
python ..\pseudo-label\pseudolabel.py <carpeta con tus .wav> C:\pintagrama-tools\pseudo\v1 <python con muscriptor> <models.json> muscriptor-small

# 2. entrenar (python con torch, p. ej. tools\separation-server\.venv311); se puede interrumpir y relanzar
python train.py --data C:\pintagrama-tools\synthetic\v1 C:\pintagrama-tools\pseudo\v1 --out C:\pintagrama-tools\compact\run1

# 3. medir en el banco (mismas pistas que MuScriptor)
python bench_infer.py C:\pintagrama-tools\compact\run1\best.pt run1
..\transcription-bench\.venv\Scripts\python.exe score_bench.py run1       # results/compact-run1.md
python -m pytest                                                           # 6 pruebas
```

**Recursos medidos** (i7-6500U, 8 GB, sin GPU): 3,0 s por paso (lote de 8 recortes de 8 s); 200 pasos por época ≈ 10 min;
30 épocas ≈ 5 h de CPU. En una GPU de gama media, del orden de 10-20 min. Uso de RAM: unos cientos de MB más los datos
(las características de cada ejemplo se guardan en memoria: ≈ 1 MB por minuto de audio).

**Criterio de aceptación** (regla 9): solo se integra en la app si en el banco mejora el bajo (47,2 %) o la batería (56,5 %) de
MuScriptor `small` sin empeorar el resto. **Licencias:** el código es propio; los pesos que salgan de datos pseudo-etiquetados
con MuScriptor heredan CC BY-NC 4.0 (uso personal); los entrenados solo con datos sintéticos son CC0 + GeneralUser GS.
