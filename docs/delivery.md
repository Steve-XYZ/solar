# Solar Master 3.0 · informe de entrega

> **APK 3.0.0 retirado.** Faltan métodos JNI de inicio en el paquete ARM64. Instala [3.0.1 sobre la versión anterior](updates.md) sin desinstalar. El informe que sigue documenta la entrega original.
Base a2581ca de master. Paquete com.stevexyz.solarbmsmonitor, versión 3.0.0 (5), mínimo Android 8.0, objetivo API 36. La validación física sigue abierta. No utilizar para decisiones de protección eléctrica.

## Cambios

- Cuatro vistas en español, temas claro y oscuro, lectura guardada sin conexión, estado del enlace, curva instantánea, barra por celda, temperaturas con huecos, sesiones y calendario. Se conserva el acceso al escáner, perfil GATT y diagnóstico.
- El bucle de 5 s se reemplazó por planificación monotónica. Hay publicación de sistema independiente, señales de actualización manual agrupadas, reintentos limitados y servicio opcional de dispositivo conectado. El transporte sigue verificando el perfil BLE y solo solicita 0A00 y 0A02.
- SQLite local con cola acotada, escritura transaccional, archivo multinivel, conservación de datos anteriores, copia y restauración con confirmación, exportación CSV y JSON. Se contabiliza cada par válido de potencia y se separan cruces por cero y cambios de sesión.
- Cálculo de horas con reserva y carga reciente, referencia histórica, estimación de carga, escenarios CC/CA, tasas de cobertura, diferencias entre celdas y avisos explicables. El archivo de energía describe solo el lado de batería.
- La [arquitectura](architecture.md) explica la elección de Canvas local en MAUI para tiempo, inspección, escalas, extremos y huecos. La [matriz de protocolo](protocol-discovery.md) indica la procedencia, conversión y estado de cada campo.

| Resumen | Energía | Celdas | Sistema |
|---|---|---|---|
| ![Resumen](qa/solar3/resumen.png) | ![Energía](qa/solar3/energia-dark.png) | ![Celdas](qa/solar3/celdas.png) | ![Sistema](qa/solar3/sistema-dark.png) |

Reproducción de interfaz en Chromium, datos sintéticos. [Ambos temas y estado desconectado](../design-qa.md).

## Evidencia cuantitativa

Linux x64, SDK .NET 10.0.405, MAUI Android 10, JDK 21. Ejecución Release de ReplayTests con SOLAR_BENCH=1. La base de ensayo contiene 129.600 filas separadas por un minuto durante 90 días, ocho celdas, dos temperaturas y potencia variable. La migración inicial tardó 8.156 ms. Las consultas siguientes usan la mediana de siete repeticiones y miden lectura y materialización en el host. Los valores varían con la carga del equipo.

| Medición | Resultado |
|---|---:|
| Consulta con límite anterior de 1.000 originales en la misma base | 16,48 ms por 1.000 filas, solo 16 h 39 min |
| 1 h / 6 h | 0,97 / 4,38 ms |
| 24 h / 7 d | 8,99 / 27,69 ms |
| 30 d / 90 d | 8,99 / 21,10 ms |
| Todo el histórico | 8,43 ms, representadas las 129.600 filas |

La referencia anterior reproduce la consulta limitada en el repositorio migrado. No es una comparación entre APK en teléfono. La primera prueba con minutos para 30 días dio 227,41 ms. Pasar a cuartos de hora redujo la mediana a 14,46 ms en la repetición inmediata. No se ha medido el tiempo total desde un toque hasta el repintado en Android.

En el ensayo determinista, las respuestas de sistema y celdas duran 120 y 180 ms simulados. El esquema anterior necesitaría 300 ms para la primera publicación y 5,3 s entre publicaciones, unas 16.301 al día. La implementación nueva ejecutó 86.400 lecturas de sistema y 28.800 de celdas en un día virtual. Publicaría el primer sistema al completar los primeros 120 ms, sin esperar las celdas. Es un modelo temporal. No acredita rendimiento de radio, latencia física ni estabilidad durante 24 horas reales.

## Verificación

- El punto de partida superó 59 pruebas. La suite ampliada superó 73, incluidas tramas de referencia, CRC, fragmentos, sensores ausentes, latencia variable, cancelación de inicialización, sesiones, huecos, cruces, copia, restauración, migración repetible, conservación y previsión.
- Restore y revisión de dependencias transitivas. Debug x86_64 y Release arm64. Análisis integrado y comprobación de formato. Se incluyen comandos en [README](../README.md).
- El APK de prueba Release utiliza firma local Android Debug. No se aportó una clave de distribución. No se probó una actualización sobre una instalación firmada por el propietario. El APK se compiló sin AOT ni recorte para evitar eliminar miembros usados por reflexión en SQLite y JSON.
- SHA-256 del APK arm64-v8a firmado con la clave de prueba y verificado con apksigner v2/v3 `dc6e5c9e4a6993b641975b7788e298737145d0fec06daeabf2e32e45c5d30624`.
- El ensayo de Chromium comprobó las cuatro vistas, navegación y desplazamiento, dos temas, controles de escala, inspección, calculadora y estados parciales. La revisión independiente detectó y ayudó a corregir el mapeo de sensores, la reutilización de lecturas, la espera de escrituras antes de hacer copias y problemas de presentación.

## Android 9 · aplicación instalada

Depuración x86_64 en emulador API 28 de 480 × 856 con WebView 66 y CPU emulada. Sin BMS ni datos de simulación. Se verificaron el arranque tras detener el proceso, la recuperación del tema guardado, las cuatro pestañas por toque, [el desplazamiento hasta los ajustes](qa/solar3/android-ajustes-dark.png) y el cambio de tema. La captura de [inicio](qa/solar3/android-inicio.png) corresponde al ensayo del splash.

| Tema | Resumen | Energía | Celdas | Sistema |
|---|---|---|---|---|
| Claro | ![Resumen](qa/solar3/android-resumen.png) | ![Energía](qa/solar3/android-energia.png) | ![Celdas](qa/solar3/android-celdas.png) | ![Sistema](qa/solar3/android-sistema.png) |
| Oscuro | ![Resumen](qa/solar3/android-resumen-dark.png) | ![Energía](qa/solar3/android-energia-dark.png) | ![Celdas](qa/solar3/android-celdas-dark.png) | ![Sistema](qa/solar3/android-sistema-dark.png) |

Al enviar la aplicación a Inicio y volver, Android recuperó Resumen en el mismo proceso. ActivityManager registró un timeout de pausa bajo emulación. Repetir en dispositivo con BLE activo.

La prueba encontró un cierre por bitmap de 256 MiB, zoom inicial incorrecto y bloqueo del estado de inicio. Tras corregir la geometría y la carga del panel, dumpsys confirmó el área útil de (0, 30) a (480, 796). El sistema registró 35,223 s hasta mostrar la actividad en el último arranque en frío. El contenido tardó más en aparecer. No extrapolar este dato a un móvil ni al APK ARM64.

## Límites de aceptación

La máquina no dispone de KVM. En Android 11 con emulación de CPU, System UI dejó de responder, el gestor de paquetes se reinició y la instalación falló.

Quedan sin medir los objetivos de apertura en menos de 500 ms, primera lectura física en menos de 1 s, actualización de interfaz en menos de 100 ms, cambio completo de rango en menos de 200 ms y 60 FPS. Sistema muestra tiempos de operación, entrega a la vista y frecuencias. El tiempo de entrega no incluye la composición final de Android. Las pruebas unitarias de políticas no ejercitan callbacks GATT reales, permisos de fabricante o supervivencia en Doze.

Sin batería autorizada no se comprobaron signo real, MTU, cadencia, posiciones térmicas del 8S ni compatibilidad de consultas adicionales. Serie, versiones, balanceo y consulta de pack permanecen pasivos. Las alarmas y protecciones son desconocidas. La capacidad completa se basa en documentación del protocolo. Las previsiones no modelan la curva final de carga. El último lote en memoria puede perderse tras terminación abrupta. Los históricos antiguos no generan energía retrospectiva. Seguir la [guía de aceptación](hardware-validation.md) antes de considerar el producto validado.
