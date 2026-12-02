# Pintagrama

App Android (Kotlin + Jetpack Compose) para escribir partituras en el móvil, con reproducción por SoundFont y un
motor experimental de transcripción de audio a notación: cantas, silbas o tocas, y la app escribe lo que oye,
procesándolo en el propio móvil.

**[Descargar el APK](../../releases/latest)**

<p align="center">
  <img src="docs/screenshots/editor.png" alt="Editor de partituras con teclado de figuras, alteraciones y modos de escritura" width="260">
  <img src="docs/screenshots/audio-a-partitura.png" alt="Audio a partitura: opciones de detección, ritmo e instrumento antes de grabar" width="260">
</p>

## Estructura

Proyecto Kotlin multimódulo:

| Módulo | Contenido |
|---|---|
| `:core:model`, `:core:music` | Modelo de la partitura y teoría musical (Kotlin puro, con tests) |
| `:core:io`, `:core:render` | Exportación (MusicXML, MIDI, PDF) y dibujo de la notación (fuente SMuFL Bravura) |
| `:core:audio` | Reproducción y cliente del servicio de separación de pistas |
| `:app` | Interfaz en Compose |
| `tools/` | Servicio opcional en Python (FastAPI + Demucs) para separar pistas, banco de pruebas de transcripción y utilidades |

## Compilar

```bash
./gradlew assembleDebug
```

**[Descargar el APK](../../releases/latest)**

## Licencia

Código bajo licencia [MIT](LICENSE). Recursos de terceros incluidos con su propia licencia:
[Bravura](app/src/main/assets/fonts/Bravura-OFL.txt) (SIL OFL 1.1) y
[GeneralUser GS](app/src/main/assets/soundfont/GeneralUser-GS-LICENSE.txt). El servicio opcional de `tools/` descarga
modelos de terceros que **no** se incluyen en este repositorio; algunos tienen licencias de uso solo personal o no
comercial (detalle en [tools/separation-server/LICENSES.md](tools/separation-server/LICENSES.md)).
