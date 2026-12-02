# Pintagrama

App Android (Kotlin + Jetpack Compose) para escribir partituras en el móvil, con reproducción por SoundFont y un
motor experimental de transcripción de audio a notación.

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

El APK de cada versión está en [Releases](../../releases).

## Licencia

Código bajo licencia [MIT](LICENSE). Recursos de terceros incluidos con su propia licencia:
[Bravura](app/src/main/assets/fonts/Bravura-OFL.txt) (SIL OFL 1.1) y
[GeneralUser GS](app/src/main/assets/soundfont/GeneralUser-GS-LICENSE.txt). El servicio opcional de `tools/` descarga
modelos de terceros que **no** se incluyen en este repositorio; algunos tienen licencias de uso solo personal o no
comercial (detalle en [tools/separation-server/LICENSES.md](tools/separation-server/LICENSES.md)).
