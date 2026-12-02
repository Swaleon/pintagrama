# Fábrica de datos sintéticos (fase 9)

Genera piezas con semilla (acordes, arpegios, cuerdas, bajo, melodía y batería), su MIDI, sus notas exactas y el audio,
renderizado con el motor SoundFont de la app (GeneralUser GS). Nada de música de terceros: todo sale de
`config/synth.json` y de la semilla. Salida bajo licencia CC0 (generada).

```
python make_dataset.py --count 50 --out C:\pintagrama-tools\synthetic\v1 [--start-seed 0] [--no-render]
python validate.py C:\pintagrama-tools\synthetic\v1 <python con muscriptor> <models.json> muscriptor-small
python -m pytest            # 5 pruebas
```

`make_dataset.py` llama a `gradle :core:audio:bench render` (variables `PINTASYNTH_GRADLE`, `PINTASYNTH_PROJECT`,
`PINTABENCH_GRADLE_ARGS`). Se puede interrumpir y volver a lanzar: las mezclas terminadas no se repiten.
Por pieza: `mix.wav`, `piece.mid`, `notes.json` (formato del banco), `piece.json`; y `manifest.csv` con origen y licencia.

Estimación de recursos (i7-6500U, sin GPU): ≈ 5 min de audio por minuto de reloj, es decir, unas 50 h de audio en ≈ 10 h
de CPU. Los pesos que se entrenen con estos datos heredan la licencia de los pesos de partida (MuScriptor: CC BY-NC 4.0).

No incluye pistas separadas (stems): el motor normaliza cada render por separado y las pistas no sumarían la mezcla.
