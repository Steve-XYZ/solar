# Descubrimiento PaceEX / PeiCheng

## Nivel de evidencia

La implementación es candidata, no soporte completo confirmado para la MUST LP16-24300. El 12 de diciembre de 2026 se revisó `patman15/aiobmsble` en el commit `76da1674a496600f388567d8779ea3ae949bef79` y `patman15/BMS_BLE-HA` en `ec3f6132a5468ee0ad42c740d332cafbca33b364`.

Fuentes primarias:

- [Android BLE overview](https://developer.android.com/develop/connectivity/bluetooth/ble/ble-overview), [permisos](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions), [escaneo](https://developer.android.com/develop/connectivity/bluetooth/ble/find-ble-devices), [conexión GATT](https://developer.android.com/develop/connectivity/bluetooth/ble/connect-gatt-server) y [transferencia](https://developer.android.com/develop/connectivity/bluetooth/ble/transfer-ble-data).
- [.NET MAUI 10: código específico de plataforma](https://learn.microsoft.com/dotnet/maui/platform-integration/invoke-platform-code?view=net-maui-10.0) y [SQLite local](https://learn.microsoft.com/dotnet/maui/data-cloud/database-sqlite?view=net-maui-10.0).
- [`aiobmsble/pace_bms.py`](https://github.com/patman15/aiobmsble/blob/main/aiobmsble/bms/pace_bms.py), [pruebas PaceEX](https://github.com/patman15/aiobmsble/blob/main/tests/bms/test_pace_bms.py), [PR 59](https://github.com/patman15/aiobmsble/pull/59) e [issue 17](https://github.com/patman15/aiobmsble/issues/17).
- [MUST LP16-48100 observada como PC-9662](https://github.com/patman15/BMS_BLE-HA/issues/521). Es evidencia de familia MUST/PaceEX, no prueba del modelo LP16-24300.
- [Hard timeout de conexión en aiobmsble, PR 146](https://github.com/patman15/aiobmsble/pull/146). No se encontraron issues PaceEX recientes y específicos de Android; las medidas de estabilidad del transporte se basan además en las restricciones del encargo y el comportamiento general documentado por BMS_BLE-HA.

## Perfil candidato

| Elemento | UUID | Evidencia | Estado local |
|---|---|---|---|
| Servicio | `0000FFF0-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Debe descubrirse |
| Notificación | `0000FFF1-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Debe tener Notify/Indicate y CCCD |
| Escritura | `0000FFF2-0000-1000-8000-00805F9B34FB` | `pace_bms.py` | Debe tener Write/WriteWithoutResponse |
| CCCD | `00002902-0000-1000-8000-00805F9B34FB` | estándar GATT | Debe estar en FFF1 |

No se envía nada si el perfil real no satisface esas condiciones.

## Frame

`9A | tipo/comando (6 bytes) | longitud (1 byte) | payload (N) | CRC16 Modbus (2 bytes big-endian) | 9D`

Longitud total: `11 + N`. El CRC se calcula desde `9A` hasta el último byte del payload, sin incluir CRC ni `9D`. El ensamblador tolera fragmentos y múltiples frames por notificación, descarta basura previa a `9A`, aplica timeout y rechaza CRC inválido.

## Lista blanca de lectura

| Consulta | Frame TX de referencia |
|---|---|
| Sistema | `9A00000A0000000019519D` |
| Celdas/temperaturas | `9A00000A020000020101289C9D` |
| Número de serie | `9A00000002000000A0C89D` |
| Versiones | `9A00000001000000E4C89D` |

Solo se solicitan sistema y celdas. Se conserva la lista de cuatro lecturas preexistente. No se envían consultas de metadatos, pack o balanceo. Los decodificadores pasivos permiten verificar capturas en las pruebas sin habilitar nuevos comandos.

## Matriz de evidencia

La [tabla de PaceEX](https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/docs/pace_bms.md), el [decodificador](https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/aiobmsble/bms/pace_bms.py) y las [pruebas](https://github.com/patman15/aiobmsble/blob/76da1674a496600f388567d8779ea3ae949bef79/tests/bms/test_pace_bms.py) son evidencia de protocolo. El [manifiesto HA](https://github.com/patman15/BMS_BLE-HA/blob/ec3f6132a5468ee0ad42c740d332cafbca33b364/custom_components/bms_ble/manifest.json) depende de aiobmsble 1.0.0-beta.6 y no aporta una confirmación física independiente. La [ficha LP1600 de MUST](https://www.mustpower.com/product/lp1600-series-2-5630-72kwh/) incluye la familia de 25,6 V hasta 24300, Bluetooth, 300 Ah y protecciones. No publica en esa página el mapa de bytes BLE. Ningún campo tiene verificación física local.

Offsets relativos al payload salvo indicación. Enteros multibyte BE salvo máscara.

| Respuesta | Campos | Evidencia y decisión |
|---|---|---|
| 0A00 | número de packs 0, corriente i32 1 /100 A, tensión u32 5 /100 V | Alta, código y prueba con −4,23 A y 53,01 V. Signo positivo de carga provisional. Cero packs puede identificar secundario con sistema vacío, se descarta como sistema inválido |
| 0A00 | restante 9, completa 13, diseño 17, u32 /100 Ah | Restante y diseño altos. Completa media, figura en la tabla aunque el código upstream no la expone. Los dos campos son 100 Ah en el fixture. Se varía solo 13 con CRC recalculado para verificar que el diseño no cambie. Se conservan centésimas frente al truncado de diseño upstream |
| 0A00 | SOC 21 y SOH 22 en %, ciclos u32 23 | Alta, prueba 74 %, 100 %, 239 ciclos |
| 0A00 | máxima y mínima térmica de celda 45 y 49 | Alta, 22,7 y 22,2 °C en la prueba. Faltan en respuestas cortas |
| 0A01 | corriente i16 1, tensión 3, restante 5, diseño 9, SOC 11, SOH 12, ciclos 13 | Alta, magnitudes de 16 bits /100 salvo porcentajes de un byte y ciclos enteros. Solo pasivo. La prueba da −3,84 A y 53,02 V. No mezclar con sistema. A diferencia de upstream no se sustituye el sistema vacío por un pack sin validar su consulta |
| 0A02 | conteo 3, celda i en 4+4i, u16 mV | Alta para 16S. 8S sintético. Se muestran celdas del primer pack, no de todo un conjunto |
| 0A02 | sensor i en 6+4i, i de 0 a 5 | Alta para posición, tipo por confirmar en MUST. Cuatro de celda, MOSFET, ambiente. Conversión térmica común (u16−2731)/10 °C. Fuera de −50 a 150 °C o ausente queda nulo en su índice |
| 0A03 | u16 LE en 6, bit 0 para celda 1 | Pasivo, máscara 0x1FB7. No inferir balanceo a partir de extremos de voltaje |
| 0002 y 0001 | serie con longitud en 0, firmware y hardware con longitudes en 1 y 56 | Pasivo, ASCII limitado por longitud. La petición de versiones está marcada como ausente de las trazas de upstream |
| Alarmas y protecciones | sin offsets verificados | Desconocidas. El indicador problem calculado de HA no es una lectura del estado de protecciones |
| Potencia, energía, autonomía, dispersión, ciclos equivalentes | calculados | Véanse fórmulas y limitaciones en [arquitectura](architecture.md) |

Se necesitan capturas autorizadas separadas por estado de operación y comparación temporal con BMS-TOOL. Para comprobar consultas adicionales se requiere primero documentación de lectura y compatibilidad con el modelo. No probar por ensayo y error.
