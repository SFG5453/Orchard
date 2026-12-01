# Orchard Enhanced para Android / Orchard Enhanced for Android

## Español

Este registro compara Orchard Enhanced con Orchard Mobile 2.0.0-beta.12, commit `484be80`. [Versión original](https://github.com/SFG5453/Orchard/tree/v2.0.0-beta.12-mobile)

### Cambios de usuario

- **Estadísticas de escucha.** En **Ajustes → Listening stats** se muestran el tiempo escuchado, las canciones distintas, el número de escuchas, el porcentaje de finalización, las canciones y artistas principales y el historial por días. Puedes elegir semana, mes, año o todo el historial y saltar a una fecha. Las semanas empiezan el lunes y los rangos respetan la zona horaria. El historial antiguo sin duraciones queda fuera del cálculo.
- **Colas y mezclas.** La cola muestra todo su historial y separa la canción actual de las próximas. Puedes volver a mezclar las próximas canciones, añadir un álbum o una lista entera a la cola del teléfono, combinar varias listas y quitar duplicados al combinarlas. **For you** combina tus escuchas y favoritos con recomendaciones del proveedor cuando hay conexión. Autoplay y los mixes de una canción usan el historial local para ordenar candidatos. Orchard cancela recargas obsoletas de Autoplay y conserva la selección al reordenar una cola con canciones repetidas.
- **Notificación y widgets.** **Add to playlist** abre un selector de destino. Cuando Android 13 o posterior restringe la apertura desde segundo plano, aparece el aviso **Choose playlist**. Las portadas de widgets usan una caché de memoria limitada y la aplicación reutiliza la detección de widgets activos.
- **Listening Party.** La aplicación incorpora la implementación de Orchard Mobile beta.12 en **Connect & Devices**, con invitación por código de seis caracteres. Se retiraron los modos añadidos por Orchard Enhanced de dispositivos cercanos y sala Wi-Fi, sus permisos y su acceso desde **Biblioteca → Create**. Las invitaciones de esos modos quedan fuera del flujo original.

### Importar y exportar datos en local

Abre **Ajustes → Import, export & share**. **Export** guarda el JSON mediante el selector de archivos de Android. **Share** abre el menú de compartir. Con **Import Orchard file**, selecciona uno de los tres tipos de archivo Orchard.

| Archivo | Qué se importa |
| --- | --- |
| Lista | Una nueva lista local editable. Puedes exportar una lista local o una lista del proveedor con sus canciones disponibles. |
| Estadísticas | Las sesiones de escucha se incorporan al historial del dispositivo y se identifican por su ID para evitar duplicados. |
| Copia completa | Restaura las preferencias portátiles incluidas y combina los metadatos de biblioteca, las listas locales y las sesiones con los datos del dispositivo. Una lista local con el mismo ID se conserva. |

Los JSON contienen metadatos y referencias. El audio, las descargas, las credenciales, los permisos de archivos, las cachés y los archivos de portada o letras quedan fuera de la copia. Para recuperar canciones locales de una lista, sus archivos deben estar registrados con los mismos identificadores en el dispositivo de destino. Cada proveedor gestiona sus cuentas y su biblioteca en línea.

### Rendimiento y compilación

- La base local de escuchas conserva las sesiones al migrar y añade un índice por fecha. Las consultas filtran el período visible y paginan el historial.
- La proyección de portadas de la cola se reutiliza entre actualizaciones de posición. Los puntos de guardado de posición reutilizan la cola serializada y un único escritor coordina las escrituras. El índice de descargas intenta sustituirse de forma atómica.
- La compilación release usa el paquete `dev.sfg.orchard.mobile.canary`, el sufijo `-enhanced` y la firma configurada para la compilación. Desactiva las actualizaciones oficiales y conserva la optimización R8 y la reducción de recursos del original.
- Los scripts de Windows resuelven CMake, Node, Cargo y las cabeceras del NDK para bindgen. El workflow manual de GitHub Actions ejecuta las pruebas y genera el APK firmado cuando se configuran los secretos de firma.

## English

This changelog compares Orchard Enhanced with Orchard Mobile 2.0.0-beta.12, commit `484be80`. [Original release](https://github.com/SFG5453/Orchard/tree/v2.0.0-beta.12-mobile)

### User-facing changes

- **Listening stats.** Open **Settings → Listening stats** for listening time, unique songs, play counts, completion rate, top songs and artists, and daily history. Choose a week, month, year, or all time, and jump to a date. Weeks start on Monday and date ranges follow your time zone. Older history entries without durations are excluded.
- **Queues and mixes.** The queue shows its full history and separates the current song from upcoming tracks. You can reshuffle upcoming tracks, append an entire album or playlist to the phone queue, blend multiple playlists, and remove duplicates when blending. **For you** combines listening history and liked tracks with provider recommendations when online. Autoplay and track mixes rank candidates using local history. Orchard cancels stale Autoplay refills and preserves the selected occurrence when reordering a queue with repeated tracks.
- **Notification and widgets.** **Add to playlist** prompts you to choose a destination. When Android 13 or later restricts opening the picker from the background, Orchard shows a **Choose playlist** notification. Widget artwork uses a bounded memory cache, and the app caches whether any widgets are active.
- **Listening Party.** The app uses the Orchard Mobile beta.12 implementation under **Connect & Devices**, with six-character invitation codes. Orchard Enhanced's Nearby and Wi-Fi room modes, permissions, and **Library → Create** entry were removed. Invitations from those modes fall outside the original flow.

### Local data import and export

Open **Settings → Import, export & share**. **Export** saves JSON through Android's file picker. **Share** opens the share sheet. Use **Import Orchard file** to select one of the three Orchard file types.

| File | What gets imported |
| --- | --- |
| Playlist | A new editable local playlist. You can export a local playlist or a provider playlist whose tracks are available. |
| Listening stats | Listening sessions are added to the device's history and deduplicated by session ID. |
| Full backup | Restores the included portable preferences and merges library metadata, local playlists, and sessions with on-device data. An existing local playlist with the same ID is kept. |

JSON files contain metadata and references. Audio, downloads, credentials, file permissions, caches, and artwork or lyric files are excluded. To restore local songs in a playlist, the destination device must already know the files under the same track IDs. Each provider manages its own accounts and online library.

### Performance and builds

- The local listening database preserves sessions during migration and adds a date index. Queries filter by the visible period and paginate history.
- Queue artwork projection is reused across position updates. Position checkpoints reuse the serialized queue, and one writer coordinates writes. The downloads index uses atomic replacement when supported.
- The release build uses the `dev.sfg.orchard.mobile.canary` package, the `-enhanced` suffix, and the configured signing key. It disables official updates and retains upstream R8 optimization and resource shrinking.
- The Windows scripts resolve CMake, Node, Cargo, and Android NDK headers for bindgen. The manual GitHub Actions workflow runs tests and produces a signed APK when signing secrets are configured.

## Compilar / Build

En Windows, configura el SDK de Android e instala las dependencias del proveedor. El script puede generar una clave de firma local.

On Windows, configure the Android SDK and install the provider dependencies. The script can generate a local signing key.

```powershell
npm ci --prefix providers/youtube
powershell -ExecutionPolicy Bypass -File .\tools\Build-Release.ps1
```

Si tienes la distribución con el parche, `tools/Clone-And-Build.ps1` prepara otro checkout con los submódulos y aplica el parche.

If you have the patch distribution, `tools/Clone-And-Build.ps1` prepares another checkout with the submodules and applies the patch.

APK en el checkout de compilación / APK in the build checkout

`mobile/android/app/build/outputs/apk/release/app-release.apk`
