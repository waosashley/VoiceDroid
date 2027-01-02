# Cómo funciona VoiceDroid

```
 VoiceDroid (app)                          WhatsApp, Discord… (solo las elegidas)
 ┌──────────────────────┐  archivo que     ┌────────────────────────────────────┐
 │ Voces, estudio, apps │  sirve Vector    │ HookEntry.kt   → AudioRecord       │
 │ Store.publish()      ├─────────────────►│ hooks.cpp      → AAudio, OpenSL ES │
 │                      │  aviso «SYNC»    │        ↓                           │
 │ StatusReceiver       │◄─────────────────┤ voice_engine.cpp cambia el audio   │
 └──────────────────────┘  «funcionando»   └────────────────────────────────────┘
```

## Motor de voz (`cpp/dsp`)
C++ sin dependencias. PSOLA separa el **tono** de los **formantes** (el tamaño aparente de la cabeza): por eso «Mujer» no suena a ardilla. Después van ecualizador, distorsión, eco, etc. No reserva memoria mientras procesa.

## Hooks
| API que usa la app | Cómo se intercepta |
|---|---|
| `AudioRecord` (Java) | Las cuatro variantes finales de `read()`. |
| AAudio / Oboe | Hook nativo de `setDataCallback` y `read`. Se trabaja sobre una copia, porque esa memoria puede ser de solo lectura. |
| OpenSL ES | Hook de `slCreateEngine`; a partir de ahí se sustituyen funciones solo en los objetos que graban. |

Los hooks nativos usan la interfaz `native_init` de Vector. Si alguno no se puede poner, la app sigue con su micrófono normal.

## Comunicación
- **Ajustes**: `BridgeConfig` en `XSharedPreferences`. Viajan números, no nombres de voces.
- **Aviso de cambio**: un broadcast sin datos, protegido por un permiso de firma, para que ninguna otra app pueda controlar los hooks.
- **Respuesta**: un `PendingIntent` con el que cada app dice qué hooks tiene y cuánto audio ha procesado. Es solo informativo.

- **Sonidos**: la app los guarda ya descodificados y los copia a la carpeta que Vector comparte con las apps elegidas. Un broadcast con el mismo permiso de firma dice cuál tocar, y `live.cpp` lo mezcla con el micrófono. Si nadie está grabando, se descarta.
- **Botón flotante**: `FloatingButton.kt` solo dibuja su propia ventana. No usa accesibilidad ni puede leer la pantalla.
- **Ajustes propios**: en `files/settings.json` y no en `SharedPreferences`, porque Vector traslada esa carpeta a un sitio compartido al activar el módulo.

## Añadir cosas
- **Una voz**: una línea en `Presets.kt` y su nombre en los dos `strings.xml`.
- **Un control**: al final de `Param` en `voice_engine.h` y `VoiceParams.kt`, su rango en `kRanges` y su sitio en `StudioScreen.kt`. Una prueba comprueba que ambas listas coinciden.
