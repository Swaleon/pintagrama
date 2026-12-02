# Licencias de los modelos de separación (consultado el 2026-10-24)

Regla del proyecto: marcar NC / solo investigación; esos pesos nunca entran en entrenamiento de modelos de uso comercial.

| Elemento | Origen | Licencia | Uso comercial | Estado |
|---|---|---|---|---|
| `bs-roformer` 0.4.1 (código; 1.2.4 no carga el checkpoint) | https://pypi.org/project/bs-roformer/1.2.4/ | MIT (metadatos del paquete) | Sí | Verificado |
| Music-Source-Separation-Training (código) | https://github.com/ZFTurbo/Music-Source-Separation-Training | MIT (página del repositorio) | Sí | Verificado |
| BS-RoFormer 4 stems (ZFTurbo v1.0.12, `model_bs_roformer_ep_17_sdr_9.6568.ckpt`) | https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/tag/v1.0.12 | **Sin licencia declarada**; la ficha dice «trained on MUSDB18HQ dataset» (MUSDB18: uso educativo / no comercial) | **No** | Único RoFormer de 4 pistas de la lista oficial; sin descargar |
| Repositorio ZFTurbo, lista oficial de modelos | https://github.com/ZFTurbo/Music-Source-Separation-Training/blob/main/docs/pretrained_models.md | Sin licencia de pesos en la lista | – | Leída |
| DrumSep inagoy (HTDemucs, bombo/caja/platos/toms) | https://github.com/inagoy/drumsep | Repositorio **MIT**; datos de entrenamiento no indicados | Probable, sin confirmar | Sin descargar |
| DrumSep MDX23C jarredou (5 piezas) | https://github.com/jarredou/models/releases/tag/DrumSep (la página dio 404 el 2026-10-24) | No localizada | Desconocido | Sin descargar |
| Otros checkpoints RoFormer (viperx, Kimberley Jensen...) | fichas de cada checkpoint | Según checkpoint: unos CC BY-NC-SA 4.0, otros «MIT» pero entrenados con MUSDB18 | **No** hasta leer la ficha | **Sin elegir ni descargar** |
| MDX23C TFC-TDF (arquitectura) | KUIELab sdx23, vía https://pypi.org/project/mdxnet-infer/ | MIT | Sí | Citado por un tercero |
| Pesos DrumSep (aufr33 / jarredou) | https://mvsep.com/algorithms/29 | **No encontrada** | Desconocido | **Sin descargar** |
| LarsNet (piezas de batería) | https://mvsep.com/algorithms/31 | No consultada | Desconocido | Pendiente |

Los pesos solo se descargan tras leer la licencia vigente en la ficha oficial del checkpoint y anotarla aquí.

## Medidas en el i7-6500U (sin GPU), 2026-10-24
- BS-RoFormer 4 pistas (ZFTurbo v1.0.12) con `bs-roformer==0.4.1`, carga exacta del checkpoint (sin claves de más ni de menos): 30 s de audio en 755 s, **25,2 veces la duración** (incluye cargar el modelo). Demucs: ≈ 8 veces. Una canción de 60 s serían unos 25 min.
- DrumSep (inagoy, copia en el release v1.0.5 de ZFTurbo, `model_drumsep.th`, 167 MB): el pickle solo contiene `demucs.hdemucs.HDemucs`, reconstrucción de tensores de torch, `HalfStorage` y `OrderedDict` (revisado con `pickletools` sin ejecutarlo). 30 s de batería en 102 s, **3,4 veces la duración**. Piezas que devuelve: bombo, redoblante, platillos, toms.

## MuScriptor (fase 4, consultado el 2026-10-24)
| Elemento | Origen | Licencia | Uso comercial | Estado |
|---|---|---|---|---|
| `muscriptor` 0.4.0 (código) | https://github.com/muscriptor/muscriptor | MIT | Sí | Instalado en `.venv311` |
| Pesos `small` (103M), `medium` (307M), `large` (1,4B) | https://huggingface.co/MuScriptor/muscriptor-large | **CC BY-NC 4.0**, acceso con login; «provided primarily for research purposes»; **uso prohibido: transcribir música sin tener todos los derechos**; indemnización a Mirelo y Kyutai; sin garantía | **No** | Pendiente de que el usuario acepte la licencia |
