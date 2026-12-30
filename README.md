# SpatialJOC

**SpatialJOC** es un reproductor de música y biblioteca espacial para Android diseñado para decodificar flujos **Dolby Atmos E-AC-3 JOC** (`.m4a`, `.mp4`, `.ec3`, `.eac3`) y renderizarlos en **audio binaural HRTF para auriculares**, incluso en dispositivos sin códecs Atmos integrados y de bajos recursos (tomando como referencia un **Moto e7 Plus** / Snapdragon 460, Android 10, 4 GB RAM).

---

## Características principales

### Decodificación E-AC-3 JOC y motor binaural HRTF
- **Decodificación por software**: Media3 ExoPlayer (`1.9.0`) + `org.jellyfin.media3:media3-ffmpeg-decoder` (`1.9.0+1`) decodifican el núcleo multicanal 5.1/7.1 sin depender del `MediaCodec` Atmos del fabricante.
- **Extracción de metadatos espaciales en vivo**: lector paralelo basado en `MediaExtractor` + parser binario limpio en Kotlin (`EmdfOamdParser`) que inspecciona contenedores **EMDF (`0x5838`)**, **OAMD (`payload_id=11`)** y **JOC (`payload_id=14`)** para extraer hasta **15–16 objetos dinámicos reales** por frame.
- **Reconstrucción espacial 7.1.4 + objetos (`JocObjectReconstructor`)**: separa energía de altura y ambiente para los 4 canales superiores (`Ltf, Rtf, Ltr, Rtr`) y surrounds traseros (`Lrs, Rrs`), y posiciona cada objeto dinámico con sus coordenadas 3D (o genera un respaldo de 4 objetos espaciales cuando el flujo no incluye OAMD).
- **Renderizado binaural con HRTF (`HrtfDatabase` + `BinauralRenderer`)**:
  - Perfiles inspirados en SADIE II (`KU100`, `KEMAR`) y soporte para importación de archivos **SOFA/HRIR CSV** personalizados.
  - ITD esférico de Woodworth, sombra acústica de cabeza (ILD), muesca de elevación de pabellón auricular, reflexiones tempranas, crossfeed suave, filtro DC y limitador soft-knee.
  - Rotación inversa 3DoF opcional por giroscopio o control manual (Yaw / Pitch / Roll).
- **Escena espacial opcional**: el visualizador 3D de objetos permanece oculto por defecto para ahorrar CPU y batería; puede activarse desde el reproductor y muestra los objetos reales en tiempo real con colores por elevación, etiquetas compactas y estelas de movimiento.

### Reproductor y biblioteca musical
- **Escaneo automático del dispositivo** (`MediaStore.Audio.Media`) y selector manual mediante SAF (múltiples archivos).
- **Compatibilidad universal de formatos**:
  - Espacial: **E-AC-3 JOC / DD+** (`.m4a`, `.mp4`, `.ec3`, `.eac3`), **AC-3**, **ADM BWF WAV**.
  - Alta resolución y estándar: **FLAC**, **ALAC**, **WAV**, **MP3**, **AAC-LC** (`.aac`, `.m4a`), **HE-AAC**, **Opus**, **Ogg Vorbis**.
- **Decodificador de metadatos y portadas** (`AudioMetadataDecoder`): título, artista, artista del álbum, álbum, género, año, número de pista/disco, compositor, profundidad de bits, frecuencia de muestreo, bitrate y carátula incrustada (ID3v2 `APIC`, etc.).
- **5 pestañas en Biblioteca**: **Artistas**, **Álbumes**, **Playlists** (creación, edición, borrado y persistencia con DataStore), **Géneros** y **Canciones**, además de filtros, búsqueda y favoritos.
- **Controles en notificaciones y ajustes rápidos (Android 10+)**: servicio en primer plano `mediaPlayback` con `MediaSession` nativa, portada, barra de progreso interactiva y botones de anterior, reproducir/pausar, siguiente y detener.
- **Búsqueda (seek) precisa**: soporte para salto directo y exacto tanto en contenedores `.m4a` con `ec-3` como en flujos crudos `.ec3`/`.mp3`/`.aac`, enviando el salto al soltar o tocar la barra sin cortes ni reinicios a `0:00`.

### Optimizado para dispositivos de bajos recursos (ref. Moto e7 Plus)
- `WAKE_LOCK` (`C.WAKE_MODE_LOCAL`) para evitar cortes por suspensión de CPU en segundo plano.
- Búfer ampliado de `AudioTrack` (`400–1000 ms`) y prioridad `THREAD_PRIORITY_AUDIO` en reproducción demo.
- Lector EMDF/OAMD ejecutándose con `THREAD_PRIORITY_BACKGROUND` y cola `ArrayDeque` acotada sin copias.
- Convolución FIR con retardos fraccionarios precalculados (sin `floor()` en el bucle interno), caché HRTF cuantizada (`5° az × 10° el`), tablas trigonométricas precalculadas, histéresis angular (`4.5° / 7°`) y bloques DSP de `1024` muestras.
- Modo automático de bajo consumo en segundo plano: detiene la telemetría y el sondeo de posición, cambia a reflexiones ligeras de 3 taps y evita reconstruir la notificación/portada en actualizaciones periódicas de tiempo.

> **Consejo para Android 10 (Moto e7 Plus):** en los ajustes de batería del sistema, configura *SpatialJOC* en **«Sin restricciones»** para evitar que el gestor energético pause el audio con la pantalla apagada.

---

## Requisitos

- **Android**: `minSdk 24` (Android 7.0+) — recomendado **Android 10+ (API 29)** para controles rápidos multimedia.
- **Compile / Target SDK**: `37`
- **JDK**: `11`
- **Kotlin**: `2.4.21` | **AGP**: `9.1.1` | **Jetpack Compose BOM**: `2026.06.01`
- **Versión actual**: `5.0` (`versionCode = 5`)

---

## Permisos

| Permiso | Uso |
| :--- | :--- |
| `READ_MEDIA_AUDIO` (API 33+) / `READ_EXTERNAL_STORAGE` (≤ API 32) | Escaneo de música local en el dispositivo |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Reproducción continua y controles en segundo plano |
| `WAKE_LOCK` | Evita suspensión de CPU y cortes de audio con pantalla apagada |
| `POST_NOTIFICATIONS` (API 33+) | Mostrar controles multimedia en la barra de notificaciones |

---

## Compilación y pruebas

```bash
# Compilar APK de depuración
./gradlew :app:assembleDebug

# Ejecutar pruebas unitarias (parser E-AC-3 JOC, HRTF, reconstrucción y formatos)
./gradlew :app:testDebugUnitTest --tests "com.example.OpenJocBinauralTest"
```

---

## Estructura del proyecto

```text
app/src/main/java/com/example/
├── MainActivity.kt                         # Navegación, permisos y ciclo de vida primer/segundo plano
├── audio/
│   ├── BinauralAudioPlayer.kt              # ExoPlayer + FFmpeg, wake lock, búfer ampliado y modo demo
│   ├── BinauralAudioProcessor.kt           # AudioProcessor de 1024 muestras con sincronía PTS/OAMD
│   └── PlaybackNotificationService.kt      # MediaSession + Notification.MediaStyle (Android 10+)
├── binaural/
│   ├── BinauralRenderer.kt                 # Motor FIR HRTF, reflexiones tempranas, crossfeed y limitador
│   ├── HeadTrackerSensorManager.kt         # Seguimiento 3DoF por giroscopio
│   ├── HrtfDatabase.kt                     # Modelo Woodworth/pinna, tablas precalculadas y caché O(1)
│   ├── JocObjectReconstructor.kt           # Reconstrucción 7.1.4 + hasta 16 objetos dinámicos
│   └── SofaHrtfParser.kt                   # Importador de perfiles HRIR/SOFA en CSV
├── data/
│   ├── AudioMetadataDecoder.kt             # Decodificación de etiquetas y portadas incrustadas
│   ├── DeviceMusicScanner.kt               # Escáner MediaStore del dispositivo
│   └── SpatialPreferencesRepository.kt     # Persistencia con Jetpack DataStore
├── openjoc/
│   ├── DemoAtmosStreamGenerator.kt         # Pistas demo 7.1.4 sintetizadas a 48 kHz
│   ├── Eac3JocBitstreamParser.kt           # Análisis binario E-AC-3 / dec3 / ADM WAV
│   ├── EmdfOamdParser.kt                   # Parser EMDF/OAMD/JOC + Eac3JocObjectExtractor en vivo
│   ├── OpenJocModels.kt                    # Modelos de pistas, objetos, poses y presets
│   ├── OpenJocNativeBridge.kt              # Detección de backend
│   └── UniversalFormatParser.kt            # FLAC, ALAC, WAV, MP3, AAC-LC, HE-AAC, Opus, Vorbis
└── ui/
    ├── SpatialPlayerViewModel.kt           # Estado global, cola, playlists y puente de notificación
    ├── components/                         # Portadas, domo espacial 3D y medidores binaurales
    ├── screens/                            # Biblioteca, Reproductor y Ajustes de Audio
    └── theme/                              # Paleta oscura y tipografía Material 3
```
