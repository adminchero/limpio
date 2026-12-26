# Limpio

App para Android que muestra en qué se usa el espacio del celular y ayuda a liberarlo: caché, duplicados, fotos parecidas, archivos de WhatsApp, restos de apps y apps sin usar.

- **Descargar:** [última versión](https://github.com/adminchero/limpio/releases/latest/download/limpio.apk). Necesita Android 11 o superior.
- **Actualizaciones:** la app busca su versión nueva una vez al día, con Wi-Fi, y se instala sola.
- **Privacidad:** no envía ningún dato. Solo usa internet para buscar y descargar sus versiones.
- Para borrar la caché de todas las apps hace falta [Shizuku](https://shizuku.rikka.app/).

## Publicar una versión

1. Subir `versionCode` y `versionName` en `app/build.gradle.kts`.
2. Compilar con `gradle testReleaseUnitTest assembleRelease` en la PC que guarda la firma: Android rechaza una versión con otra firma.
3. Guardar los cambios en `main` y subirlos.
4. `node publicar.mjs "Qué cambió" [carpeta del APK]`
