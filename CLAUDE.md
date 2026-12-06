# Monedas (APK) — la Billetera de Monedas_bot en el teléfono

Reglas generales de Mucho en `~/CLAUDE.md`; las de la Billetera en `~/bot-monedas/CLAUDE.md`. Plan de la APK: `~/ideas-bot-monedas/publico-temporal/plan-apk.html` y la agenda en `~/bot-monedas/PENDIENTES.md` (apartado B).

## Qué es
- Abre la Billetera de la Dell a pantalla completa desde la dirección fija `https://ariel-latitude-e6410.tail177c94.ts.net` (Tailscale Funnel → 127.0.0.1:18095). Nada de datos ni llaves vive en el teléfono; solo la clave cerrada con la huella (si se activa).
- Hecha sin Gradle, como la Calculadora y Puente: `./construir.sh` (aapt2, javac, d8, zipalign, apksigner) → `build/monedas.apk`. `VERSION_CODE=n VERSION_NAME=x ./construir.sh` para versiones nuevas.
- **Llave de firma:** `~/Android/monedas-release.keystore` + `~/Android/monedas-release.pass`. Sin ella no se puede actualizar la app instalada: GUARDAR COPIA.

## Archivos
- `src/dev/monedas/billetera/MainActivity.java`: WebView + barras del teléfono (la página empieza debajo de la hora/batería) + puente `window.MonedasApp` (huella, avisos, sonidos) + «atrás» = `window.monedasAtras()` de la página.
- `Huella.java`: clave cerrada con una llave AES del Keystore que solo se usa con la huella (BiometricPrompt).
- `Avisos.java`: servicio con notificación fija «Monedas · avisos activos»; cada minuto pide `POST /api/disp/avisos {disp, desde}` y muestra cada aviso nuevo (los mismos de Telegram). Suena con `res/raw/*.wav` (USAGE_ALARM si «sonar aunque esté en silencio»).
- `Arranque.java`: al prender el teléfono o actualizar la app, los avisos vuelven solos.
- `sonidos.py`: graba los 4 sonidos (Cristal, Pulso, Alarma, Campana) igual que la página. Ícono: `~/monedas-android-icono/` (el que eligió Mucho, sin esquinas).

## «Atrás» del teléfono (v1.9, 6-dic-2026)
El Redmi tiene Android 16 y la APK apunta a SDK 36: ahí `onBackPressed` ya NO se llama. Desde la 1.9: `enableOnBackInvokedCallback="true"` + `registrarAtras()` (SDK 33+, `OnBackInvokedDispatcher`) y `onBackPressed()` para Android 10-12; los dos llaman a `atras()` (= `window.monedasAtras()`; si la página dice que no, la app va al fondo). Probado en el teléfono: 30 de 30. Android 13-15: sin aparato para probar.

## Instalar en el Redmi (por cable)
`adb install -r build/monedas.apk`; luego `pm grant dev.monedas.billetera android.permission.POST_NOTIFICATIONS` y, como la Calculadora, inicio automático (appops 10008), RUN_IN_BACKGROUND, RUN_ANY_IN_BACKGROUND y lista de batería (deviceidle). Xiaomi a veces los borra: repetir. Toda acción por ADB queda en `~/respaldo-dispositivos/<serie>/registro.md` (hook).

## Pruebas
La parte de la página se prueba en `~/bot-monedas/pruebas/e2e_todo.js` con un `window.MonedasApp` falso (huella, avisos, «atrás»). Lo nativo se prueba en el teléfono con Mucho.

## Revisar versiones de Android
`python3 revisar_versiones.py` antes de cada APK. Sin teléfono ni emulador: compila `src/` aparte, lee el bytecode con `javap` y lo cruza con `~/Android/sdk/platforms/android-36/data/api-versions.xml` (desde qué API existe cada clase/método/campo). Marca todo lo que pida más que Android 10 (API 29) y no esté dentro de `if (Build.VERSION.SDK_INT >= N)` (o en un método que solo se llama desde ahí). Termina con «VERSIONES: N usos sin proteger» y sale con error si N>0. `--todo` lista también lo protegido; las constantes nuevas salen como AVISO (no cuentan) y el manifiesto como «ojo». No ve llamadas por reflexión ni cambios de comportamiento entre versiones: eso sigue necesitando un teléfono.
