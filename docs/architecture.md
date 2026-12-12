# Arquitectura de Solar Master 3

## Límites

Core contiene modelos, reglas de conexión, calendario de muestreo, previsión e integración. Protocol.PaceEx valida tramas y decodifica sin conocer Android. App conserva .NET MAUI, Android.Bluetooth y sqlite-net-pcl. Los tests enlazan los archivos reales del repositorio y usan bases temporales.

La página principal MAUI carga HTML, CSS y JavaScript empaquetados en Resources/Raw. La política de contenido bloquea recursos externos. Las acciones locales solar:// se cancelan en Navigating y se despachan por una lista cerrada. Las lecturas entran como JSON, sin acceso web a GATT o SQLite. Se conservan páginas XAML de búsqueda, información, lecturas recientes y diagnóstico. El conjunto anterior de Microcharts usaba categorías, con tope de 1.000 filas y sin inspección temporal ni envolvente. Canvas permite un eje proporcional a milisegundos, selección táctil, navegación, huecos y valores extremos sin añadir un paquete de gráficos.

## BLE

Escaneo acotado, conexión directa por identificador si hay consentimiento, prioridad alta durante el establecimiento, MTU 247 solicitado y retorno a prioridad equilibrada. Android decide el resultado. Perfil FFF0 y propiedades de FFF1, FFF2 y CCCD obligatorios. Hay exclusión para sesión, operaciones GATT y consulta. Los callbacks comprueban el GATT. Tras un timeout de consulta se termina el enlace porque una respuesta tardía del mismo tipo no incluye identificador de petición.

La tarea de adquisición usa TickCount64. El calendario calcula el próximo inicio desde el anterior, con margen tras una respuesta lenta y sin cola de consultas. Emplea una media exponencial de latencia y penalización por fallos. Objetivos iniciales de 1 s y 3 s para sistema y celdas con temperaturas. Se publica sistema antes de solicitar celdas. El refresco manual usa una sola señal pendiente. El ensamblador caduca fragmentos a los 2 s. Las cadenas hexadecimales se crean solo durante captura.

La vista conserva Timestamp y CellsAt por separado. La respuesta de celdas actualiza la presentación sin integrar dos veces la lectura de sistema. Se adjunta al siguiente registro de sistema. Los promedios ignoran celdas ya contabilizadas. Puede perderse la última respuesta de celdas si se desconecta antes del siguiente sistema. La presentación marca el sistema sin actualizar a los 6 s y las celdas después de 10 s.

Android reintenta una conexión hasta tres veces. La reconexión tras pérdidas usa esperas de 3, 6 y 12 s, con reinicio del presupuesto tras un minuto de datos. La desconexión explícita cancela el intento. Sin servicio activo se desconecta al detener la ventana. El servicio connectedDevice es opcional, no exportado, no persistente tras muerte del proceso. La notificación se actualiza cada 5 s. No hay bloqueo de CPU ni promesa de continuidad en Doze.

## Archivo

SQLite en WAL, esquema user_version 3, índices por dispositivo y tiempo y por sesión y tiempo. Las tablas anteriores se amplían. La migración calcula resúmenes una vez sin inventar energía en lecturas heredadas. No purga las filas antiguas de la versión 2. El valor histórico de diseño anterior a 3 puede corresponder al offset 13. Una sesión abierta al reiniciar se marca interrumpida.

Una cola de hasta 128 entradas agrupa escrituras durante 1,05 s. Cada transacción incluye filas, energía de sesión, tramos de carga y descarga y tres resoluciones del archivo. Un cierre abrupto puede perder el lote pendiente. La limpieza se ejecuta al escribir, como máximo una vez por hora. Conserva 2, 7 o 30 días originales y el último registro por dispositivo, minutos durante 90 días, cuartos de hora durante 365 días y horas sin límite. Diagnósticos durante siete días.

Por campo se guardan suma, número de valores, mínimo y máximo. Los promedios se ponderan por número de muestras. Se conservan primer y último instante, energía en ambas direcciones y milisegundos cubiertos. Las consultas de 1 y 6 h usan originales, 24 h y 7 d minutos, 30 y 90 d cuartos de hora y el total horas. La reducción adicional agrupa por tiempo. Los extremos visibles y la cobertura ayudan a distinguir promedios y lagunas. La frontera inicial se redondea al comienzo del intervalo de archivo. Un hueco dentro de un intervalo reducido puede aparecer como cobertura parcial.

## Magnitudes derivadas

- Potencia en W = V × A. En cada sesión se integran trapecios con separación positiva de hasta 10 s. Al cambiar de signo se parte en dos triángulos en el cruce lineal por cero. Duplicados y muestras anteriores no avanzan el acumulador. Cada intervalo se atribuye al instante final, con hasta 10 s de incertidumbre en los límites diarios. El calendario agrupa horas UTC según la hora local de inicio.
- Ciclos equivalentes = descarga observada / 7,68 kWh. Los tramos se dividen por signo, hueco y conexión. No indican disponibilidad de red.
- Energía útil = (SOC menos reserva, mínimo cero) × capacidad completa en Ah × 25,6 V, con conversión de porcentaje y kWh. Si falta capacidad completa se asumen 300 Ah. Para autonomía se mezclan 80 % de la potencia media reciente y 20 % de la descarga histórica en esa hora, si existe. Se usan hasta 30 lecturas de la misma dirección. En carga se estima hasta el 100 %. Por debajo de 10 W no se estima duración. La banda usa desviación relativa acotada, con mínimo 35 % si hay menos de diez lecturas. No expresa una probabilidad calibrada.
- Umbrales de atención descriptivos, sin valor de protección. Se señalan 45 °C, 30 mV, cambios de potencia superiores a 250 W entre las últimas tres lecturas y las siete previas, y desviaciones negativas de más de 15 mV en cinco intervalos o más y más del 25 % del rango. El último criterio depende de la resolución elegida.

## Contenedor Android

Una NavigationPage mantiene el panel como raíz y apila las vistas XAML auxiliares. Las cuatro pestañas comparten el mismo WebView dentro de los límites del contenido Android, descontando barras del sistema, recortes y teclado. En el emulador API 28, tanto Shell como NavigationPage llegaron a distribuir 16.777.215 píxeles por eje dentro de un marco de 480 × 856. El WebView 66 intentó dibujar un bitmap de 256 MiB. La verificación de cambios en navegación debe incluir las dimensiones de la jerarquía nativa y la visibilidad de la barra inferior.

La página ejecuta los mensajes JSON directamente con EvaluateJavascript de Android y espera el callback con plazo limitado. La política del documento solo admite scripts y estilos incorporados. No requiere eval ni carga recursos externos.
