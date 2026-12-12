# Actualizaciones locales · Solar Master

## Instalar 3.0.1 sobre 3.0.0

1. Conserva la aplicación instalada. Si puedes abrirla, entra en Sistema → Datos locales y guarda una copia en otra carpeta del teléfono.
2. Abre el APK arm64 en Archivos. Comprueba que Android ofrece **Actualizar**. Esto conserva el espacio privado de la aplicación, incluidas la base y las preferencias. No borres los datos ni desinstales para solucionar un rechazo.
3. Comprueba en Sistema → Actualizaciones que figura 3.0.1 (6). Android exige el mismo identificador y una firma compatible. Si rechaza la actualización, conserva el mensaje exacto y pide al responsable de la instalación anterior un APK firmado con esa clave. Una versión con firma distinta no se puede corregir cambiando el número de versión.

El APK de prueba 3.0.0 (5) de este espacio usa el certificado SHA-256 `8d06480fa589de70f737cbec07ecb74b72f223cc648cf438d5a96c9551764bce`. No se ha verificado la firma de los APK 2.x instalados por otros medios. El certificado de prueba no es una clave de producción.

## Si se cierra

Al abrir de nuevo tras un inicio interrumpido o una excepción administrada registrada puede aparecer **Recuperación**. Guarda una copia si es posible. Copia el diagnóstico y prueba **Abrir sin reconexión automática**. Se conserva el dispositivo y se desactiva la reconexión hasta que vuelvas a habilitarla. Los datos se quedan en el teléfono. El informe excluye mensajes de excepción, direcciones y lecturas. La marca de inicio se elimina cuando el panel confirma su primera actualización. Una interrupción externa del proceso antes de ese momento también puede activar la recuperación.

Si Android interrumpe la aplicación antes de ejecutar el código de inicio, la pantalla de recuperación podría no aparecer. Anota modelo, versión de Android, última acción y mensaje de Android. En un teléfono de prueba conectado por ADB se puede consultar `adb logcat -b crash -d` después del cierre. Comparte únicamente la excepción de Solar, después de revisar que no incluya información personal.

## Generar actualizaciones posteriores

Conserva el APK distribuido fuera de bin/ y artifacts/ y custodia por separado su clave original. Incrementa ApplicationVersion y ApplicationDisplayVersion en SolarBmsMonitor.App.csproj. Configura la misma firma de .NET Android en la máquina de compilación. El almacén de depuración se genera por máquina y su nombre no prueba que sea el mismo certificado. No subas almacenes ni contraseñas al repositorio.

```bash
python3 tests/test_update.py
scripts/build-update.sh /ruta/al/ultimo-apk-distribuido.apk
```

El script compila en un directorio temporal independiente. Usa nm de GNU binutils sobre libxamarin-app.so de cada arquitectura del APK para exigir las entradas JNI de MauiApplication y MauiAppCompatActivity. El script solo copia el APK verificado a artifacts/. Compara la firma real con apksigner y los metadatos con aapt. Rechaza una versión igual o inferior, otra firma, otro identificador o una reducción de compatibilidad de CPU o Android. Requiere las Build Tools 36.0.0. Para probar una actualización con ADB en un dispositivo de ensayo usa `adb install -r archivo.apk` y verifica historial, ajustes, versión, firstInstallTime y userId antes y después. No hay descarga automática ni permisos para instalar aplicaciones.

## Cierre durante el arranque

En el APK arm64 distribuido como 3.0.0 solo había un símbolo Java exportado en libxamarin-app.so, el de TypeManager. El lanzador de MAUI esperaba el método estático JNI de inicio. Se reprodujo el mismo defecto con una compilación incremental x86_64. Android registró `java.lang.UnsatisfiedLinkError: No implementation found for void crc6488302ad6e9e4df1a.MauiApplication.n_onCreate()` antes de abrir la primera actividad. Esto ocurre antes de que pueda intervenir la recuperación administrada. La compilación limpia de control incluía la función. Ni el éxito de compilación ni la firma detectaron esta diferencia.

## Verificación de 3.0.1

- Android 9, API 28, x86_64, WebView 66. Compilación Release del código de 3.0.0 y actualización con `pm install -r` a 3.0.1. El instalador devolvió Success. El código pasó de 5 a 6. Antes y después, userId 10067 y firstInstallTime 2026-12-12 05:38:35. El emulador no contenía lecturas reales.
- Se verifican por separado los APK arm64-v8a con apksigner y aapt. No se ha instalado el binario ARM64 en un dispositivo físico.
- El panel de conexión de 3.0.0 quedaba vacío en el emulador. La jerarquía de Android mostró un contenedor de 16.777.215 × 16.777.215 dentro de un fragmento de 480 × 756. Un cierre en el teléfono podría tener una causa distinta. No se dispone de una traza de ese dispositivo.
- Un primer candidato incremental de 3.0.1 reprodujo el cierre después de instalarse. La compilación limpia de 3.0.1 se instaló sobre ese candidato, conservó el tema oscuro de 3.0.0 y abrió Resumen y Conexión. En la versión final se midió un contenedor de 480 × 756 en Conexión y una cabecera de 68 píxeles de alto. El entorno carece de BLE físico. No se ensayó la recuperación con una base dañada.
- Ambas compilaciones limpias Release terminaron sin advertencias ni errores. Se verificaron firma v2/v3, alineación ZIP a 16 KiB, 1.306 símbolos Java exportados y las dos entradas JNI de arranque del APK ARM64. SHA-256 del archivo `1964f54b0d49f710b57156b0dcaf0fd5e532805ba0c4bfa75e06af529bf913d6`.
- Pasaron 73 pruebas .NET, 3 pruebas de distribución, formato y reproducción de interfaz. El control de símbolos también rechazó el APK ARM64 original y la compilación incremental x86_64 que produjo el cierre.

| Conexión 3.0.0 | Resumen 3.0.1 | Conexión 3.0.1 |
|---|---|---|
| ![Contenido fuera del marco](qa/301/before.png) | ![Tema conservado](qa/301/dashboard.png) | ![Vista recuperada sin BLE](qa/301/connection.png) |
