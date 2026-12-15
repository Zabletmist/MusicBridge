# MusicBridge — beta 0.1 (Etapa 1 + sondas de la Etapa 0)

Dos apps Android: el **Galaxy S III SGH-T999N** (Android 4.3, API 18) guarda y reproduce la música;
el **Moto G7 Play** (Android 10, API 29) es el mando. Se comunican por **Bluetooth Classic RFCOMM**.
No se transmite audio ni se usa Wi-Fi/Internet. Especificación: `MusicBridge-especificacion-beta-v2.md`.

## Estado real (léelo primero)

| Elemento | Estado |
|---|---|
| Código de `:protocol` y sus pruebas | Escrito. **No compilado ni ejecutado** (el entorno donde se escribió no tiene `javac`, Gradle ni red). |
| Esqueletos `:receiver` y `:controller`, y sondas `:probe-server` y `:probe-client` | Escritos. **No compilados.** |
| Workflow de GitHub Actions | Escrito. **Nunca ejecutado.** |
| Pruebas en emulador / Moto / Galaxy | **Ninguna.** |

El primer resultado fiable será la primera ejecución del workflow. Si falla, pega aquí el log y se corrige.

## Estructura

```
MusicBridge/
├── settings.gradle, build.gradle, gradle.properties
├── .github/workflows/build.yml
├── protocol/    Java puro (Java 7). Mensajes, JSON, framing, validación. Con pruebas JUnit.
├── probe-server/ y probe-client/   Sondas desechables de la Etapa 0.
├── receiver/    App B (Galaxy). Java, minSdk 18. Por ahora solo una Activity de esqueleto.
└── controller/  App A (Moto). Kotlin, minSdk 29. Por ahora solo una Activity de esqueleto.
```

IDs de aplicación (no cambiar sin consultar): `com.zabletmist.musicreceiver` y `com.zabletmist.musiccontroller`.
Versión: `versionCode 1`, `versionName 0.1.0-beta1` en ambos módulos.

## Protocolo (versión 1)

Trama: `[4 bytes longitud N, big-endian][N bytes JSON UTF-8]`. Máximo `N = 65536` (provisional).

```json
{"protocol_version":1,"request_id":"abc","type":"GET_STATUS","payload":{}}
```

- Una petición recibe una respuesta con **el mismo `request_id`**.
- Respuesta correcta: mismo `type` que la petición, salvo `PING`→`PONG` y `AUTH`→`AUTH_RESULT`.
- Fallo: `type` = `ERROR`, payload `{"code": "...", "message": "..."}` (códigos en `ErrorCodes`).
- Si no se pudo leer el `request_id`, el error usa `"-"`.
- Tipos conocidos: HELLO, AUTH, AUTH_RESULT, PING, PONG, ERROR, DISCONNECT, GET_DEVICE_INFO, GET_STATUS,
  GET_LIBRARY, PLAY, PAUSE, TOGGLE_PLAYBACK, NEXT, PREVIOUS, SEEK, SET_VOLUME.
- Un tipo desconocido se decodifica bien; la app responde `ERROR/UNKNOWN_TYPE`. Así se pueden añadir órdenes sin romper compatibilidad.
- Campos extra en el JSON se ignoran.
- Errores de framing (TRUNCATED, INVALID_LENGTH, MESSAGE_TOO_LARGE, INVALID_UTF8, END_OF_STREAM): la sesión se **cierra**, porque el flujo queda desincronizado.
- `GET_LIBRARY`: payload `{"cursor": null|string, "limit": 1..50}` (cursor opaco; límite mayor se recorta a 50).
- Los payloads de las demás órdenes (SEEK, SET_VOLUME, estado…) se definirán en las Etapas 2 y 3.
- UUID del servicio: ver `ProtocolConstants.SERVICE_UUID`.

### Restricciones de código en `:protocol` (compatibilidad API 18)
Sin `Optional`, streams, lambdas, `StandardCharsets` (API 19), `java.util.Objects` (API 19) ni try-with-resources.

## Herramientas

AGP 8.2.2 + Gradle 8.5 + JDK 17 + Kotlin 1.9.22 + Gson 2.8.9 + JUnit 4.13.2. `compileSdk 34`.
No hay *wrapper* de Gradle: el workflow instala Gradle 8.5 con `gradle/actions/setup-gradle`.
`:protocol` compila a Java 7 (JDK 17 lo permite con aviso; JDK 20+ no). Si el CI falla por esto, cambiar a
`VERSION_1_8` en `protocol/build.gradle` (una línea); las prohibiciones de API se mantienen.

## Compilar sin Android Studio

Con GitHub Actions, desde Termux:

```bash
cd MusicBridge
git init && git add . && git commit -m "MusicBridge etapa 1"
git branch -M main
git remote add origin https://github.com/TU_USUARIO/MusicBridge.git
git push -u origin main
```

Después, en GitHub → pestaña *Actions* → ejecución más reciente → *Artifacts*:
`musicbridge-receiver-debug`, `musicbridge-controller-debug`, `protocol-test-report`.
Los APK son de depuración (sin keystore de producción).

## Decisiones tomadas

1. **Convención de respuestas:** aprobada (delegada en Claude). Mismo `type` en éxito, `ERROR` en fallo, sin campos extra.
2. **Java 7 en `:protocol`:** se mantiene (ver Herramientas).
3. **Gson 2.8.9** como biblioteca JSON.
4. **Etapa 0 con APK de sonda:** aprobada. Módulos `:probe-server` y `:probe-client` (ver abajo).
5. **Autorización de A en B (propuesta, se confirmará en la Etapa 2):** como el Moto y el Galaxy ya estuvieron emparejados,
   no hace falta tocar la pantalla del Galaxy para emparejar. Para autorizar sin pantalla: la **primera vez**
   que se abre B (lista de autorizados vacía), B acepta durante una ventana corta (p. ej. 5 minutos) al primer
   dispositivo **ya emparejado** que se conecte y presente un secreto aleatorio generado por A; B guarda su MAC y el
   secreto. Después, solo ese dispositivo y ese secreto. Cambia la seguridad respecto a la spec ("autorizar
   explícitamente dentro de B"), por eso queda pendiente de tu aprobación final.

## Etapa 0 — sondas de hardware

Dos apps desechables que se instalan **junto a** las finales (IDs distintos:
`com.zabletmist.musicbridge.probe.server` y `...probe.client`). Usan el protocolo real, el UUID real y MediaPlayer.
La sonda del servidor **no tiene autorización**: sirve solo para diagnóstico; no la dejes instalada como solución.

### Procedimiento

1. Instala `probe-server-debug` en el Galaxy y `probe-client-debug` en el Moto (artifacts de GitHub Actions).
2. Galaxy: abre "MB Sonda Servidor". Arranca el servicio solo. Si Bluetooth está apagado, Android pedirá confirmarlo.
3. Moto: abre "MB Sonda Mando", toca el Galaxy en la lista y observa:
   - ¿Aparece un diálogo de emparejamiento? (si ya estaban emparejados, no debería);
   - tiempo de conexión y tiempo de respuesta del PING.
4. Envía GET_DEVICE_INFO y GET_STATUS: confirma modelo, Android y ABI reales.
5. Envía PLAY: ¿suena música del almacenamiento interno del Galaxy? ¿Por qué salida (altavoz, auriculares, A2DP)? Mira `a2dp_on` y `wired_headset_on` en el estado.
6. Pulsa "Desconectar" en el Moto: ¿la música sigue? ¿El Galaxy vuelve a escuchar? Reconecta y pide GET_STATUS.
7. **Pantalla apagada** (la prueba más importante): con la música en pausa, apaga la pantalla del Galaxy, espera 5–10 minutos,
   conecta desde el Moto y envía PLAY. Anota cuánto tarda en responder y si conecta.
8. Repite el paso 7 con "Wake lock del servicio" activado, y luego con "MediaPlayer wake mode" activado
   (se aplica a la siguiente pista que se cree). Anota la diferencia y el consumo de batería.
9. Apaga y enciende Bluetooth en el Galaxy: ¿el servidor vuelve a escuchar solo?
10. Aleja el Moto hasta perder el enlace y vuelve: ¿se recupera?

Anota por cada paso: ✔/✘, tiempos y cualquier mensaje del registro.

**Criterio de salida de la Etapa 0:** el Moto conecta al Galaxy ya emparejado, el audio sale por donde esperas y
el servidor responde con la pantalla apagada (con o sin wake lock). Si no, no se construye la app completa.

### Pruebas previas del propio usuario (sin las sondas)

- ABI real del Moto (por ejemplo con la app "Droid Hardware Info").
- ¿Hay depuración USB/ADB habilitada en el Galaxy? (no se asume).

## Limitaciones conocidas de esta entrega

- Todo está sin compilar ni probar (ver "Estado real").
- Aún no hay Bluetooth, servicio, reproductor, gestos, accesibilidad ni autenticación.
- Los timeouts de lectura Bluetooth no están en `:protocol`: `BluetoothSocket` no admite `setSoTimeout`; la capa de conexión usará un vigilante que cierre el socket.
