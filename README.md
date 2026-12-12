# Solar Master 3.0.1

[Actualizar sin desinstalar y recuperar tras un cierre](docs/updates.md)

Monitor local de solo lectura para la MUST LP16-24300, LiFePO₄ de 8 celdas, 25,6 V y 300 Ah. Los 7,68 kWh son nominales. El perfil PaceEX procede de pruebas públicas y todavía requiere validación en esta batería.

| Resumen | Energía | Celdas | Sistema |
|---|---|---|---|
| ![Resumen](docs/qa/solar3/resumen.png) | ![Energía](docs/qa/solar3/energia.png) | ![Celdas](docs/qa/solar3/celdas-dark.png) | ![Sistema](docs/qa/solar3/sistema-dark.png) |

Capturas de la vista local con datos de prueba. Consulte el [informe de entrega](docs/delivery.md) y la [verificación visual](design-qa.md).

## Uso

1. Abra **Conectar** y elija el dispositivo PC-* autorizado. Conceda Bluetooth y, en Android 11 o anterior, ubicación durante el uso. Cierre otras aplicaciones BLE conectadas a la misma batería.
2. En **Resumen** compruebe la antigüedad antes de interpretar los valores. La convención provisional es carga positiva y descarga negativa. Al perder el enlace se conserva la última lectura marcada. Las alarmas son desconocidas.
3. En **Energía** cambie de intervalo, toque el gráfico para inspeccionar, amplíe con + y desplace la ventana. Consumo significa descarga en el lado de batería. La reserva de la calculadora se aplica a la previsión y nunca cambia el BMS.
4. En **Celdas** compare extremos, desviaciones y temperaturas. Las posiciones vacías no desplazan los demás sensores. Revise las tendencias antes de sacar conclusiones.
5. En **Sistema** puede activar la reconexión o, con una conexión activa, la notificación de segundo plano para esa sesión. Android puede interrumpir el proceso. El histórico funciona sin BLE ni Internet.

**Copias.** Guarde una copia SQLite en un destino local de confianza. CSV y JSON contienen las lecturas originales retenidas del equipo actual. La copia incluye toda la base, también los agregados. Restaurar una copia de Solar 3 reemplaza la base tras confirmación, guarda la anterior en almacenamiento privado y desactiva la reconexión. No desinstale una versión anterior con datos para instalar un APK firmado con otra clave.

## Desarrollo

Requiere .NET 10 (SDK 10.0.301 o banda posterior de 10.0), MAUI Android, JDK 21, Android SDK 36 y Build Tools 36.0.0. Android mínimo 8, API 26. Configure JAVA_HOME y ANDROID_HOME.

```bash
dotnet workload install maui-android
dotnet restore
dotnet build src/SolarBmsMonitor.App -r android-x64 -p:EmbedAssembliesIntoApk=true
python3 tests/test_update.py
scripts/build-update.sh /ruta/al/ultimo-apk-distribuido.apk
dotnet test tests/SolarBmsMonitor.Tests
dotnet format --verify-no-changes
SOLAR_BENCH=1 dotnet test tests/SolarBmsMonitor.Tests -c Release --logger 'console;verbosity=detailed'
python tests/replay.py
```

La reproducción visual requiere Playwright para Python y /usr/bin/chromium. Se ejecuta fuera de la aplicación. Los APK de prueba usan la firma local del SDK. Para actualizar un dispositivo use la misma clave de firma que en su instalación existente.

- [Arquitectura y cálculos](docs/architecture.md)
- [Evidencia del protocolo](docs/protocol-discovery.md)
- [Validación física](docs/hardware-validation.md)
- [Privacidad y seguridad](docs/privacy-and-safety.md)

El monitor no sustituye las protecciones del BMS ni instrumentación certificada. Una descarga no prueba un apagón, generación solar o consumo doméstico.
