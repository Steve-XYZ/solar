# Verificación visual de Solar Master 3

## Criterios

La revisión de [VictronConnect](https://www.victronenergy.com/panel-systems-remote-monitoring/victronconnect) motivó separar medidas rápidas de diagnóstico. [Tesla Energy Data](https://www.tesla.com/support/energy/powerwall/mobile-app/energy-data) muestra cómo distinguir flujos y escalas de tiempo. [Apple Fitness](https://www.apple.com/watch/close-your-rings/) sirve de referencia para leer el progreso de un vistazo. El [ensayo de Emil Kowalski](https://emilkowal.ski/ui/you-dont-need-animations) orientó la decisión de animar solo cambios de nivel y pulsación dentro del panel, sin transiciones constantes al actualizar cifras.

El arco representa SOC de 0 a 100 %. Azul y verde se acompañan de dirección y signo. Las barras muestran desviaciones frente a la media, con escala común acotada. Las cifras exactas y los extremos siguen visibles. Los controles de escala y navegación permiten consultar el gráfico sin gestos precisos. La vista respeta prefers-reduced-motion y usa números tabulares.

## Evidencia reproducible

`python tests/replay.py` ejecuta los mismos recursos locales de MAUI en Chromium con Playwright, reloj fijo y datos sintéticos. No invoca servicios Android ni escribe en la base. Las capturas de 390 × 844 muestran el contenido inicial desplazable. Las cifras de diagnóstico del replay son datos de presentación.

| Vista | Clara | Oscura |
|---|---|---|
| Resumen | [ver](docs/qa/solar3/resumen.png) | [ver](docs/qa/solar3/resumen-dark.png) |
| Energía | [ver](docs/qa/solar3/energia.png) | [ver](docs/qa/solar3/energia-dark.png) |
| Celdas | [ver](docs/qa/solar3/celdas.png) | [ver](docs/qa/solar3/celdas-dark.png) |
| Sistema | [ver](docs/qa/solar3/sistema.png) | [ver](docs/qa/solar3/sistema-dark.png) |

[Sin conexión ni lecturas](docs/qa/solar3/offline.png). La prueba recorre las pestañas, desplaza el contenido, cambia la carga de la calculadora, amplía y desplaza el gráfico e inspecciona potencia. Incluye reposo, carga, descarga variable, sensor ausente, calor, dispersión elevada, respuesta parcial y pérdida del enlace. También comprueba desbordamiento de página a 320 × 640 con fuente raíz de 20 px.

La revisión independiente encontró glifos sin soporte, barras desplazadas por las etiquetas de extremos, cifras de demostración incoherentes, una etiqueta de potencia neta ambigua y horas sin cobertura mostradas como cero. Se ajustaron la tipografía, anchuras, leyendas, datos y tratamiento de valores desconocidos. Se regeneraron las imágenes.

## Aceptación móvil

Repetir en WebView actualizado. Comprobar áreas seguras, rotación, teclado numérico, ajustes de escala 100/130/200 %, contraste, TalkBack, retorno desde el selector de archivos y diálogos de permisos. Validar la selección desde el radar, notificación, captura GATT, pantalla bloqueada, pérdida de conexión y actualización de datos guardados. No usar capturas de 2.0 como evidencia de 3.0. El estado de instalación y render está en el [informe](docs/delivery.md).
