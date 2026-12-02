# Servicio de separación de pistas (experimental)

Es un programa opcional que se ejecuta **en tu ordenador**. La app del móvil le envía una canción, el servicio la
separa en voz, bajo, batería y resto con [Demucs](https://github.com/facebookresearch/demucs), y la app transcribe
cada pista y crea una partitura con un pentagrama por pista.

> **Es un borrador.** Separar una mezcla y transcribirla son tareas difíciles: espera notas que faltan, notas
> de más y ritmos aproximados. La partitura se abre en el editor para que la corrijas a mano.

## Cómo arrancarlo

1. Necesitas Python 3.9 a 3.12 (Demucs todavía no funciona con 3.13). Por ejemplo: `winget install Python.Python.3.11`.
2. En una terminal, desde esta carpeta:

   ```powershell
   .\run_server.ps1
   ```

   La primera vez crea un entorno (`.venv`) e instala el servicio y Demucs. **Ocupa varios GB** (PyTorch y el modelo) y
   tarda un buen rato. Las siguientes veces arranca enseguida.
3. El servicio muestra algo así:

   ```
   Dirección para el móvil:  http://192.168.1.20:8765
   Clave de acceso:          kX3b9aPq1
   ```
4. En la app: *Separar canción (experimental)* → escribe esa dirección y esa clave → *Probar conexión*.

El móvil y el ordenador deben estar en la **misma red wifi**. La primera vez, Windows preguntará si permites que
Python acepte conexiones en redes privadas: di que sí (solo en red privada).

## Seguridad

- Todo se queda en tu red: no se sube nada a internet.
- Cada petición, salvo `/health`, exige la clave de acceso que se genera al arrancar. Si quieres una fija:
  `.\run_server.ps1 --token mi-clave`.
- Detén el servicio (Ctrl+C) cuando no lo uses.

## Rendimiento

**En CPU es lento.** Medido en un portátil con un i7-6500U (sin tarjeta gráfica): 25 segundos de audio tardaron
unos 195 segundos (unas 8 veces la duración), así que una canción de 3 minutos llevaría unos 25 minutos. Por eso la app
procesa por defecto solo los primeros 60 segundos. Con una tarjeta NVIDIA y PyTorch con CUDA es mucho más rápido:
`--device cuda`.

Python 3.9 funciona (probado con 3.9.0); con la 3.13 no hay ruedas de PyTorch para Demucs.

## Probar el servicio sin Demucs

Los tests usan un separador de mentira y no necesitan PyTorch:

```powershell
pip install -r requirements-test.txt
python -m pytest
```

## Modelos RoFormer y piezas de batería (opcional, fase 3)

Además de Demucs, el servicio puede ofrecer otros modelos y separar la batería en piezas (bombo, caja, toms,
hi-hat, platos). **No se descarga ningún peso por su cuenta**: cada checkpoint tiene su licencia (ver `LICENSES.md`;
varios son no comerciales o no tienen licencia clara).

1. `pip install -r requirements-roformer.txt` (en el mismo `.venv`).
2. Copia `models.example.json` a `models.json` y rellena la ruta del checkpoint y los argumentos del modelo tal como
   los da su ficha. Son datos del modelo, no valores del código.
3. `.
un_server.ps1 --models models.json --model roformer-4stem`.

La app pide un modelo con `?model=<nombre>` y las piezas con `?drumPieces=1` al crear el trabajo; `/health` lista los
modelos y si hay piezas de batería. Las piezas llegan en el zip como `drums_<pieza>.wav`.

Las piezas de batería admiten checkpoints tipo Demucs (`"architecture": "demucs"`, como el DrumSep de inagoy) o
RoFormer. Los de arquitectura MDX23C todavía no. **Un checkpoint de Demucs es un pickle de Python: puede ejecutar
código al cargarse; usa solo archivos de una fuente de confianza.** Para medir cuánto tarda un modelo en tu CPU:
`python measure.py models.json roformer-4stem ruta/cancion.wav --seconds 30`.

**Estado:** el código está probado con modelos simulados (troceado con solapamiento, selección de modelo, zip), pero
**no se ha ejecutado con ningún checkpoint real** (ninguno elegido ni descargado). Las piezas se separan a partir de la
pista de batería ya reducida a 22,05 kHz, lo que puede costar calidad.

## Protocolo (versión 1)

| Petición | Qué hace |
|---|---|
| `GET /health` | Sin clave. `{"ok": true, "version": 1, "separator": "demucs", "device": "cpu", "models": ["htdemucs"], "drumPieces": false}` |
| `POST /jobs` | Cuerpo: un WAV de 16 bits. Opcional: `?model=<nombre>&drumPieces=1`, `?engine=<nombre>&compactDrums=1` (une los golpes del modelo compacto de `tools/compact-model` a la batería del motor; exige la entrada `compactDrums` en `models.json`; `/health` lo anuncia en `compactDrums`). Devuelve `{"id": "..."}` |
| `GET /jobs/{id}` | `{"status": "queued/running/done/error", "progress": 0..1, "message": "..."}` |
| `GET /jobs/{id}/notes` | Solo para trabajos con `?engine=<nombre>` (un transcriptor de mezcla como MuScriptor): `{"instruments": {grupo: [[inicio, fin, nota, velocidad]…]}, "beats": {…}}` |
| `GET /jobs/{id}/beats` | Solo para trabajos con `?beats=1`: pulsos, primer tiempo fuerte, pulsos por compás y retraso de onsets (Beat This!) |
| `GET /jobs/{id}/stems` | Un zip con `vocals.wav`, `bass.wav`, `drums.wav` y `other.wav` (mono, 22,05 kHz), más `drums_<pieza>.wav` si se pidieron |
| `DELETE /jobs/{id}` | Borra los archivos del trabajo |

Las peticiones con clave llevan la cabecera `X-Token`. Un trabajo se borra solo al cabo de una hora.
