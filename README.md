# 🎙️ VoiceDroid

Cambiador de voz en tiempo real para Android, como módulo de **Vector (LSPosed)**. Gratis, de código abierto y **sin permiso de Internet**.

*[English below](#english)*

<p>
  <img src="docs/img/1-voces.png" width="24%" alt="Voces">
  <img src="docs/img/2-estudio.png" width="24%" alt="Estudio">
  <img src="docs/img/5-sonidos.png" width="24%" alt="Sonidos">
  <img src="docs/img/3-apps.png" width="24%" alt="Apps">
  <img src="docs/img/4-ayuda.png" width="24%" alt="Ayuda">
</p>

> ⚠️ **Versión inicial.** El motor de voz y los hooks tienen pruebas automáticas, pero todavía falta probarla en muchos teléfonos y apps. Si algo falla, usa *Ayuda → Compartir informe* y abre un issue.

## Qué hace

- **26 voces**: hombre, mujer, niño, niña, bebé, robot, hacker, cíborg, monstruo, alien, fantasma, radio, megáfono, cueva…
- **Se adapta a ti**: mide tu tono y ajusta las voces de personas para que suenen bien seas quien seas.
- **Estudio de voces**: 30 controles que oyes al instante, botón «Sorpréndeme» y voces que se comparten con un código de texto.
- **Panel de sonidos**: añade tus audios desde Descargas, varios a la vez, y suenan por el micrófono mientras hablas. Incluye 9 sonidos hechos desde cero.
- **Botón flotante** (opcional): voces y sonidos sin salir de la llamada o del juego. [Así se ve](docs/img/6-flotante.png).
- **Un interruptor por app**: con KernelSU, activa WhatsApp, Discord o Telegram sin salir de VoiceDroid.
- **Una voz distinta en cada app**, o tu voz real donde quieras.
- **Cambia en mitad de una llamada**, también desde los ajustes rápidos.
- **Sin root** también sirve para grabarte con cualquier voz y compartir el audio.

## Instalación

1. Teléfono con [KernelSU](https://kernelsu.org) (Magisk también vale).
2. Un Zygisk para KernelSU: [NeoZygisk](https://github.com/JingMatrix/NeoZygisk) o ReZygisk.
3. [Vector](https://github.com/JingMatrix/Vector), el sucesor de LSPosed.
4. Instala el APK de VoiceDroid y, en KernelSU → Superusuario, permítele el acceso root.
5. En VoiceDroid: **Apps → Conectar con KernelSU**, enciende tus apps y pulsa **Reiniciar VoiceDroid**.

**Compatibilidad:** la app funciona desde Android 8.0. Vector necesita Android 8.1 o superior. ARM y x86, de 32 y 64 bits.

## Lo que no puede hacer

- **Llamadas telefónicas normales**: el audio va del micrófono al módem sin pasar por ninguna app.
- **Apps que graban con `MediaRecorder`** (algunas grabadoras y cámaras): Android graba por ellas en otro proceso.
- **Juegos con antitrampas**: pueden sancionar cualquier modificación. Bajo tu responsabilidad.

La voz se retrasa unos 40 ms cuando cambia el tono.

## ¿Es segura? Compruébalo

| | |
|---|---|
| **No puede enviar nada** | No pide el permiso `INTERNET`. Míralo en [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) o en los permisos de la app instalada. |
| **Todo lo que hace con root** | Está en un solo archivo: [`Root.kt`](app/src/main/java/io/github/waosashley/voicedroid/system/Root.kt). Mira qué módulos hay, cambia la lista de apps de Vector, reinicia apps y, si pulsas «Añadir de Descargas», lee los audios de esa carpeta (sin modificarla). También permite el botón flotante si lo activas. |
| **Todo lo que hace dentro de otras apps** | [`HookEntry.kt`](app/src/main/java/io/github/waosashley/voicedroid/hook/HookEntry.kt) y [`hooks.cpp`](app/src/main/cpp/hooks.cpp): solo modifica el audio del micrófono, en memoria, y solo en las apps que tú elijas. |
| **El APK sale de este código** | GitHub lo compila a la vista de todos en la pestaña *Actions* y publica su SHA-256. |

Sin anuncios, sin rastreadores, sin cuentas. Tu voz nunca se guarda, y los sonidos que añades se quedan en tu teléfono.

Por favor, no la uses para engañar, suplantar o acosar a nadie.

## Compilar

Con JDK 17 o superior y el SDK de Android:

```sh
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/
./gradlew :app:testDebugUnitTest    # pruebas de la app
ANDROID_NDK_HOME=... tests/run.sh   # pruebas del motor de voz y de los hooks, en un PC
```

Cómo funciona por dentro: [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md).

Para publicar una versión, guarda tu clave en los secretos del repositorio (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) y sube una etiqueta `v1.0.0`. Sin clave se firma con una de pruebas, distinta en cada compilación, y habría que desinstalar para actualizar.

---

## English

Real-time voice changer for Android, as a **Vector (LSPosed)** module. Free, open source and **without Internet permission**. The app is available in English and Spanish.

- 26 voices that adapt to your own pitch, plus a studio to create and share yours.
- A soundboard: import your own clips and play them over the microphone.
- Optional floating button with voices and sounds.
- Turn apps on and off from VoiceDroid itself (needs root, e.g. KernelSU). A different voice per app, switchable mid-call.
- Works with apps that record through `AudioRecord`, AAudio/Oboe or OpenSL ES. It cannot change regular phone calls or apps that use `MediaRecorder`.
- Without root you can still record yourself with any voice and share the audio.

**Install:** KernelSU + NeoZygisk or ReZygisk + [Vector](https://github.com/JingMatrix/Vector) → install the APK and allow it in KernelSU → *Apps → Connect with KernelSU*, turn your apps on, *Restart VoiceDroid*. App: Android 8.0+; Vector: 8.1+.

This is a first version: the voice engine and hooks have automated tests, but it still needs testing on real phones. Please do not use it to deceive or harass anyone.

## Licencia / License

[MIT](LICENSE)
