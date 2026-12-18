# Vortex ERP

App Android para pequeños negocios: punto de venta, inventario, finanzas, cortes de caja y asistente de IA. Funciona sin internet (offline-first); Firebase y el servidor de IA son opcionales.

- **Paquete:** `com.vortex.erp`
- **Versión:** 1.1.1 (versionCode 3) · Android 7.0+ (minSdk 24, targetSdk 34)
- **Tecnologías:** Kotlin, WebView con HTML5/CSS3/JavaScript, Room, Retrofit, Firebase (Firestore y Auth), Python/Flask
- **APK lista para instalar:** [`apk/VortexERP-v1.1.1.apk`](apk/VortexERP-v1.1.1.apk)

## Cómo ejecutarla

1. Clona el repositorio y abre la carpeta en Android Studio (JDK 17).
2. Copia `local.properties.example` como `local.properties` y escribe la ruta de tu Android SDK.
3. Ejecuta `./gradlew assembleDebug` o pulsa **Run** sobre un emulador o teléfono.
4. En el primer arranque crea el negocio y la cuenta de administrador; guarda el código de recuperación.
5. Opcional (IA remota): en `ai-server` ejecuta `pip install -r requirements.txt` y `python app.py`, y escribe `http://IP_DE_TU_PC:5000` en Configuración > URL del servidor IA.

## Pruebas

```
./gradlew testDebugUnitTest
```

## Estructura

| Carpeta | Contenido |
| --- | --- |
| `app/src/main/assets/www` | Interfaz HTML5 (index.html, js, css) |
| `app/src/main/java/com/vortex/erp/web` | WebView y puente JavaScript ↔ Kotlin (`BridgeRouter`) |
| `app/src/main/java/com/vortex/erp/data` | Room: entidades, DAOs, repositorio |
| `app/src/main/java/com/vortex/erp/security` | Cuentas, PBKDF2, cifrado con Android Keystore |
| `app/src/main/java/com/vortex/erp/ai` | Asistente IA local y cliente Retrofit |
| `app/src/main/java/com/vortex/erp/firebase` | Respaldo en Cloud Firestore |
| `ai-server` | API REST de IA en Python/Flask |
| `app/src/test` | Pruebas con JUnit y Robolectric |

## Configuración y secretos

No se suben al repositorio (ver `.gitignore`): `local.properties`, llaves de firma `*.jks`/`*.keystore`, `google-services.json` y `.env`.

Para firmar la versión release, define en `local.properties` o como variables de entorno: `VORTEX_STORE_FILE`, `VORTEX_STORE_PASSWORD`, `VORTEX_KEY_ALIAS`, `VORTEX_KEY_PASSWORD`. Sin ellas se genera solo la versión debug.
